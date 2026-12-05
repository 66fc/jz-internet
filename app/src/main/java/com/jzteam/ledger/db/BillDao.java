package com.jzteam.ledger.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.util.DateUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 账单数据访问对象：所有 SQL 都写在这里，界面层不出现 SQL 字符串。
 */
public class BillDao {

    private final DbHelper helper;

    public BillDao(Context context) {
        this.helper = DbHelper.get(context);
    }

    public long insert(Bill bill) {
        SQLiteDatabase db = helper.getWritableDatabase();
        return db.insert(DbHelper.TABLE_BILL, null, toValues(bill));
    }

    /**
     * 批量插入，单事务：要么全成功，要么一条都不写。
     * <p>
     * 导入几千条账单时逐条 {@link #insert} 既慢又危险——中途失败（进程被杀、磁盘满）
     * 会留下「导入了一半」的中间状态，用户既回滚不了也不知道导了多少条。
     * 这里用事务包起来，异常时整体回滚。
     * <p>
     * 单条插入用 CONFLICT_IGNORE：ext_id 有唯一索引，重复单号直接跳过而不是抛异常
     * 把整个事务带崩（导入前的去重集合只是第一道防线，这里是 DB 层兜底）。
     * <p>
     * 耗时操作，调用方必须放在子线程。
     *
     * @return 实际写入的条数（被唯一索引拦下的重复单不算）
     */
    public int insertAll(List<Bill> bills) {
        if (bills == null || bills.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        int inserted = 0;
        db.beginTransaction();
        try {
            for (Bill bill : bills) {
                long rowId = db.insertWithOnConflict(DbHelper.TABLE_BILL, null,
                        toValues(bill), SQLiteDatabase.CONFLICT_IGNORE);
                if (rowId > 0) {
                    inserted++;
                }
            }
            db.setTransactionSuccessful();
        } finally {
            // 未 setTransactionSuccessful 时 endTransaction 会回滚
            db.endTransaction();
        }
        return inserted;
    }

    private static ContentValues toValues(Bill bill) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_TYPE, bill.type);
        cv.put(DbHelper.COL_CATEGORY, bill.category);
        cv.put(DbHelper.COL_AMOUNT, bill.amount);
        cv.put(DbHelper.COL_DATE, bill.date);
        cv.put(DbHelper.COL_NOTE, bill.note);
        cv.put(DbHelper.COL_CREATED_AT, bill.createdAt);
        if (bill.extId != null) {
            cv.put(DbHelper.COL_EXT_ID, bill.extId);
        }
        return cv;
    }

    public int update(Bill bill) {
        SQLiteDatabase db = helper.getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_TYPE, bill.type);
        cv.put(DbHelper.COL_CATEGORY, bill.category);
        cv.put(DbHelper.COL_AMOUNT, bill.amount);
        cv.put(DbHelper.COL_DATE, bill.date);
        cv.put(DbHelper.COL_NOTE, bill.note);
        if (bill.extId != null) {
            cv.put(DbHelper.COL_EXT_ID, bill.extId);
        }
        return db.update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(bill.id)});
    }

    public int delete(long id) {
        SQLiteDatabase db = helper.getWritableDatabase();
        return db.delete(DbHelper.TABLE_BILL,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public Bill findById(long id) {
        SQLiteDatabase db = helper.getReadableDatabase();
        // try-with-resources：查询中途抛异常时 Cursor 也会被关掉
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)},
                null, null, null)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** 查某月某类型的所有账单，按日期倒序、同一天按创建时间倒序 */
    public List<Bill> queryByMonth(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String[] range = monthRange(ym);
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND " + DbHelper.COL_TYPE + "=?",
                new String[]{range[0], range[1], String.valueOf(type)},
                null, null,
                DbHelper.COL_DATE + " DESC, " + DbHelper.COL_CREATED_AT + " DESC")) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /** 某月某类型总额（分） */
    public long sumByMonth(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String[] range = monthRange(ym);
        try (Cursor c = db.rawQuery(
                "SELECT IFNULL(SUM(" + DbHelper.COL_AMOUNT + "),0) FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?",
                new String[]{range[0], range[1], String.valueOf(type)})) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    /** 全部账单，供导出使用 */
    public List<Bill> queryAll() {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Bill> list = new ArrayList<>();
        // try-with-resources：read() 中途抛异常时 Cursor 也会被关掉，不会泄漏
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null, null, null, null, null,
                DbHelper.COL_DATE + " DESC, " + DbHelper.COL_CREATED_AT + " DESC")) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /** 账单总条数：判断「有没有数据可导出」用，不必为此拉全表 */
    public int count() {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + DbHelper.TABLE_BILL, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** 已存在的外部交易单号集合，导入前用来去重 */
    public Set<String> allExtIds() {
        SQLiteDatabase db = helper.getReadableDatabase();
        Set<String> ids = new HashSet<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, new String[]{DbHelper.COL_EXT_ID},
                DbHelper.COL_EXT_ID + " IS NOT NULL", null, null, null, null)) {
            while (c.moveToNext()) {
                String id = c.getString(0);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    /** 清空全部账单，返回删除条数 */
    public int deleteAll() {
        return helper.getWritableDatabase().delete(DbHelper.TABLE_BILL, null, null);
    }

    /**
     * 把某分类的历史账单整体改名，返回受影响条数。
     * <p>
     * 分类管理页重命名时必须调这个：只改 Prefs 里的自定义分类列表而不迁移账单，
     * 统计页会同时冒出「旧名」和「新名」两个分类，旧账单的图标还会回落成「其他」。
     * 用户预期是「改个名字」，不是「多出一个分类」。
     * <p>
     * 注意：删除分类时**不**调这个——那是刻意保留历史分类名（见 CategoryActivity 的说明）。
     *
     * @param type     账单类型，只迁移同类型的账单
     * @param oldName  原分类名
     * @param newName  新分类名
     */
    public int renameCategory(int type, String oldName, String newName) {
        if (oldName == null || newName == null || oldName.equals(newName)) {
            return 0;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_CATEGORY, newName);
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_CATEGORY + "=? AND " + DbHelper.COL_TYPE + "=?",
                new String[]{oldName, String.valueOf(type)});
    }

    /** 某月某类型按分类汇总，金额大的在前 */
    public List<CategorySum> sumByCategory(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String[] range = monthRange(ym);
        List<CategorySum> list = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT " + DbHelper.COL_CATEGORY + ", SUM(" + DbHelper.COL_AMOUNT + ") AS total" +
                        " FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?" +
                        " GROUP BY " + DbHelper.COL_CATEGORY + " ORDER BY total DESC",
                new String[]{range[0], range[1], String.valueOf(type)})) {
            while (c.moveToNext()) {
                list.add(new CategorySum(c.getString(0), c.getLong(1)));
            }
        }
        return list;
    }

    /** 最近 count 个月的总额，按时间升序返回（图表横轴从左到右） */
    public List<MonthPoint> lastMonths(String endYm, int count, int type) {
        // 原来循环调 count 次 sumByMonth（6 次独立聚合）；改成一条 GROUP BY 查回来再补零
        String startYm = DateUtil.shiftMonth(endYm, -(count - 1));
        String start = startYm + "-01";
        String end = DateUtil.shiftMonth(endYm, 1) + "-01";
        Map<String, Long> sums = new HashMap<>();
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT substr(" + DbHelper.COL_DATE + ",1,7) AS ym, SUM(" + DbHelper.COL_AMOUNT + ")" +
                        " FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?" +
                        " GROUP BY ym ORDER BY ym ASC",
                new String[]{start, end, String.valueOf(type)})) {
            while (c.moveToNext()) {
                sums.put(c.getString(0), c.getLong(1));
            }
        }
        List<MonthPoint> points = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            String ym = DateUtil.shiftMonth(endYm, -i);
            Long amount = sums.get(ym);
            points.add(new MonthPoint(ym, amount == null ? 0L : amount));
        }
        return points;
    }

    /**
     * 某月的日期区间 [start, endExclusive)。
     * 用区间比较替代 LIKE 'yyyy-MM%'：LIKE 前缀通配用不上索引，区间可以走 (date,type) 复合索引。
     */
    private static String[] monthRange(String ym) {
        return new String[]{ym + "-01", DateUtil.shiftMonth(ym, 1) + "-01"};
    }

    private Bill read(Cursor c) {
        Bill bill = new Bill();
        bill.id = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_ID));
        bill.type = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_TYPE));
        bill.category = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_CATEGORY));
        bill.amount = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_AMOUNT));
        bill.date = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_DATE));
        bill.note = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NOTE));
        bill.createdAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_CREATED_AT));
        int extIndex = c.getColumnIndex(DbHelper.COL_EXT_ID);
        bill.extId = extIndex >= 0 ? c.getString(extIndex) : null;
        return bill;
    }

    /** 分类汇总结果 */
    public static class CategorySum {
        public final String category;
        public final long amount;

        public CategorySum(String category, long amount) {
            this.category = category;
            this.amount = amount;
        }
    }

    /** 月份汇总结果 */
    public static class MonthPoint {
        public final String ym;
        public final long amount;

        public MonthPoint(String ym, long amount) {
            this.ym = ym;
            this.amount = amount;
        }
    }
}
