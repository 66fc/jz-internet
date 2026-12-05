package com.jzteam.ledger.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.util.DateUtil;

import java.util.ArrayList;
import java.util.List;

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
        return db.insert(DbHelper.TABLE_BILL, null, cv);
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
        Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)},
                null, null, null);
        Bill bill = null;
        if (c != null) {
            if (c.moveToFirst()) {
                bill = read(c);
            }
            c.close();
        }
        return bill;
    }

    /** 查某月某类型的所有账单，按日期倒序、同一天按创建时间倒序 */
    public List<Bill> queryByMonth(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_DATE + " LIKE ? AND " + DbHelper.COL_TYPE + "=?",
                new String[]{ym + "%", String.valueOf(type)},
                null, null,
                DbHelper.COL_DATE + " DESC, " + DbHelper.COL_CREATED_AT + " DESC");
        List<Bill> list = new ArrayList<>();
        if (c != null) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
            c.close();
        }
        return list;
    }

    /** 某月某类型总额（分） */
    public long sumByMonth(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT IFNULL(SUM(" + DbHelper.COL_AMOUNT + "),0) FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + " LIKE ? AND " + DbHelper.COL_TYPE + "=?",
                new String[]{ym + "%", String.valueOf(type)});
        long sum = 0;
        if (c != null) {
            if (c.moveToFirst()) {
                sum = c.getLong(0);
            }
            c.close();
        }
        return sum;
    }

    /** 全部账单，供导出使用 */
    public List<Bill> queryAll() {
        SQLiteDatabase db = helper.getReadableDatabase();
        Cursor c = db.query(DbHelper.TABLE_BILL, null, null, null, null, null,
                DbHelper.COL_DATE + " DESC, " + DbHelper.COL_CREATED_AT + " DESC");
        List<Bill> list = new ArrayList<>();
        if (c != null) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
            c.close();
        }
        return list;
    }

    /** 清空全部账单，返回删除条数 */
    public int deleteAll() {
        return helper.getWritableDatabase().delete(DbHelper.TABLE_BILL, null, null);
    }

    /** 某月某类型按分类汇总，金额大的在前 */
    public List<CategorySum> sumByCategory(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT " + DbHelper.COL_CATEGORY + ", SUM(" + DbHelper.COL_AMOUNT + ") AS total" +
                        " FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + " LIKE ? AND " + DbHelper.COL_TYPE + "=?" +
                        " GROUP BY " + DbHelper.COL_CATEGORY + " ORDER BY total DESC",
                new String[]{ym + "%", String.valueOf(type)});
        List<CategorySum> list = new ArrayList<>();
        if (c != null) {
            while (c.moveToNext()) {
                list.add(new CategorySum(c.getString(0), c.getLong(1)));
            }
            c.close();
        }
        return list;
    }

    /** 最近 count 个月的总额，按时间升序返回（图表横轴从左到右） */
    public List<MonthPoint> lastMonths(String endYm, int count, int type) {
        List<MonthPoint> points = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            String ym = DateUtil.shiftMonth(endYm, -i);
            points.add(new MonthPoint(ym, sumByMonth(ym, type)));
        }
        return points;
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
