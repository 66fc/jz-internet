package com.jzteam.ledger.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.sync.SyncConflictPolicy;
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

    /**
     * 统计口径：只算「已确认」且非资金往来（转账/红包）的交易。
     * <p>
     * 待确认账单金额本身可能识别错，先算进统计会直接污染月度汇总；转账和红包是资金
     * 左右手倒，记进消费会让「本月花了多少」彻底失真，所以这两类单独记账但不计收支。
     */
    private static final String STATS_FILTER = " AND " + DbHelper.COL_STATUS + "=1"
            + " AND " + DbHelper.COL_KIND + " NOT IN (" + Bill.KIND_TRANSFER + ","
            + Bill.KIND_REDPACKET + ")";

    /**
     * 退款按负数计入总额：原交易 100、退款 30，净支出应为 70。
     * 退款单独成一条账单（不修改原交易金额），靠这个符号在做汇总时抵消。
     */
    private static final String AMOUNT_SIGNED = "CASE WHEN " + DbHelper.COL_KIND + "="
            + Bill.KIND_REFUND + " THEN -" + DbHelper.COL_AMOUNT + " ELSE " + DbHelper.COL_AMOUNT + " END";

    public BillDao(Context context) {
        this.helper = DbHelper.get(context);
    }

    public long insert(Bill bill) {
        SQLiteDatabase db = helper.getWritableDatabase();
        // 新增数据一律打脏标：不管调用方有没有传，都要保证下次同步时推上去
        bill.dirty = true;
        if (bill.updatedAt <= 0) {
            bill.updatedAt = System.currentTimeMillis();
        }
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
                // 导入也是新增路径，统一打脏标（与 insert 一致）
                bill.dirty = true;
                if (bill.updatedAt <= 0) {
                    bill.updatedAt = System.currentTimeMillis();
                }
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
        // 云同步字段：导入器等路径用无参构造建对象，这里统一兜底，
        // 否则导入的账单没有 UUID、也不带脏标，同步时推不上去
        if (bill.syncUuid == null || bill.syncUuid.isEmpty()) {
            bill.syncUuid = java.util.UUID.randomUUID().toString();
        }
        if (bill.updatedAt <= 0) {
            bill.updatedAt = System.currentTimeMillis();
        }
        cv.put(DbHelper.COL_SYNC_UUID, bill.syncUuid);
        cv.put(DbHelper.COL_UPDATED_AT, bill.updatedAt);
        cv.put(DbHelper.COL_DIRTY, bill.dirty ? 1 : 0);
        // v9 自动记账字段：手工/导入/通知三条路径共用，缺省值即「手工来源 + 普通交易 + 已确认」
        cv.put(DbHelper.COL_SOURCE, bill.source);
        cv.put(DbHelper.COL_KIND, bill.kind);
        if (bill.merchant != null) {
            cv.put(DbHelper.COL_MERCHANT, bill.merchant);
        }
        cv.put(DbHelper.COL_TXN_TIME, bill.txnTime);
        cv.put(DbHelper.COL_STATUS, bill.status);
        cv.put(DbHelper.COL_RECON, bill.recon);
        if (bill.refundOf != null) {
            cv.put(DbHelper.COL_REFUND_OF, bill.refundOf);
        }
        cv.put(DbHelper.COL_REFUNDED_SUM, bill.refundedSum);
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
        // 云同步：改过的账单必须打脏标 + 刷新 updatedAt，否则同步时不会推、
        // 服务端还会因为 updatedAt 没变而认为本地版本更旧，把这次修改丢掉
        bill.updatedAt = System.currentTimeMillis();
        bill.dirty = true;
        cv.put(DbHelper.COL_UPDATED_AT, bill.updatedAt);
        cv.put(DbHelper.COL_DIRTY, 1);
        return db.update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(bill.id)});
    }

    public int delete(long id) {
        SQLiteDatabase db = helper.getWritableDatabase();
        // 先记墓碑再删：云端还留着这条，不推墓碑的话换设备会把它拉回来（数据复活）
        Bill bill = findById(id);
        if (bill != null && bill.syncUuid != null && !bill.syncUuid.isEmpty()) {
            recordTombstone(bill.syncUuid);
        }
        return db.delete(DbHelper.TABLE_BILL,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** 记录删除墓碑（已存在则更新时间） */
    private void recordTombstone(String uuid) {
        SQLiteDatabase db = helper.getWritableDatabase();
        android.content.ContentValues cv = new android.content.ContentValues();
        cv.put(DbHelper.COL_TOMB_UUID, uuid);
        cv.put(DbHelper.COL_TOMB_DELETED_AT, System.currentTimeMillis());
        db.insertWithOnConflict(DbHelper.TABLE_TOMBSTONE, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** 待推给云端的删除墓碑 UUID */
    public List<String> queryTombstones() {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<String> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_TOMBSTONE, new String[]{DbHelper.COL_TOMB_UUID},
                null, null, null, null, null)) {
            while (c.moveToNext()) {
                list.add(c.getString(0));
            }
        }
        return list;
    }

    /** 墓碑推成功后清掉 */
    public int clearTombstones(List<String> uuids) {
        if (uuids == null || uuids.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        int cleared = 0;
        db.beginTransaction();
        try {
            for (String uuid : uuids) {
                cleared += db.delete(DbHelper.TABLE_TOMBSTONE,
                        DbHelper.COL_TOMB_UUID + "=?", new String[]{uuid});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return cleared;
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

    /** 列表排序：日期倒序（默认，按日分组时也用它） */
    public static final int ORDER_DATE_DESC = 0;
    /** 列表排序：日期正序 */
    public static final int ORDER_DATE_ASC = 1;
    /** 列表排序：金额从高到低（平铺，不再按日分组） */
    public static final int ORDER_AMOUNT_DESC = 2;
    /** 列表排序：金额从低到高（平铺，不再按日分组） */
    public static final int ORDER_AMOUNT_ASC = 3;

    /**
     * 排序对应的 ORDER BY。
     * <p>
     * 金额相同时按日期倒序兜底，保证同一份数据每次查出来的顺序一致
     * （否则列表刷新时相等金额的两笔会来回跳）。
     */
    private static String orderClause(int order) {
        switch (order) {
            case ORDER_DATE_ASC:
                return DbHelper.COL_DATE + " ASC, " + DbHelper.COL_CREATED_AT + " ASC";
            case ORDER_AMOUNT_DESC:
                return DbHelper.COL_AMOUNT + " DESC, " + DbHelper.COL_DATE + " DESC, "
                        + DbHelper.COL_CREATED_AT + " DESC";
            case ORDER_AMOUNT_ASC:
                return DbHelper.COL_AMOUNT + " ASC, " + DbHelper.COL_DATE + " DESC, "
                        + DbHelper.COL_CREATED_AT + " DESC";
            case ORDER_DATE_DESC:
            default:
                return DbHelper.COL_DATE + " DESC, " + DbHelper.COL_CREATED_AT + " DESC";
        }
    }

    /** 查某月某类型的所有账单，默认日期倒序 */
    public List<Bill> queryByMonth(String ym, int type) {
        return queryByMonth(ym, type, ORDER_DATE_DESC);
    }

    /** 查某月某类型的所有账单，按指定排序 */
    public List<Bill> queryByMonth(String ym, int type, int order) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String[] range = monthRange(ym);
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND " + DbHelper.COL_TYPE + "=?"
                        + " AND " + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED,
                new String[]{range[0], range[1], String.valueOf(type)},
                null, null, orderClause(order))) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 某分类的账单：{@code ym} 传 null 表示不限月份。
     * <p>
     * 统计页点分类排行进来时用它。分类名是账单里存的历史名称，
     * 分类后来被删掉也仍能查到那些旧账。
     */
    public List<Bill> queryByCategory(String ym, int type, String category, int order) {
        if (category == null || category.isEmpty()) {
            return new ArrayList<>();
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        StringBuilder where = new StringBuilder(DbHelper.COL_TYPE + "=? AND "
                + DbHelper.COL_CATEGORY + "=? AND " + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED);
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(type));
        args.add(category);
        if (ym != null) {
            String[] range = monthRange(ym);
            where.append(" AND ").append(DbHelper.COL_DATE).append(">=? AND ")
                    .append(DbHelper.COL_DATE).append("<?");
            args.add(range[0]);
            args.add(range[1]);
        }
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null, where.toString(),
                args.toArray(new String[0]), null, null, orderClause(order))) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 关键词搜索：分类与备注都参与匹配，跨全部月份。
     * <p>
     * 找一笔旧账时不该被当前月份困住，所以搜索不受月份范围限制；
     * 返回顺序与其他列表一致（先按日期倒序，同日按创建时间倒序）。
     * 耗时操作，调用方必须放在子线程。
     */
    public List<Bill> search(int type, String keyword) {
        return search(type, keyword, ORDER_DATE_DESC);
    }

    /** 关键词搜索，按指定排序 */
    public List<Bill> search(int type, String keyword, int order) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return new ArrayList<>();
        }
        // LIKE 的通配符要从用户输入里剔除，否则输入 % 会匹配到全部账单
        String safe = keyword.trim().replace("%", "").replace("_", "");
        if (safe.isEmpty()) {
            return new ArrayList<>();
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        String like = "%" + safe + "%";
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_TYPE + "=? AND (" + DbHelper.COL_CATEGORY + " LIKE ? OR "
                        + DbHelper.COL_NOTE + " LIKE ?) AND " + DbHelper.COL_STATUS
                        + "<>" + Bill.STATUS_IGNORED,
                new String[]{String.valueOf(type), like, like},
                null, null, orderClause(order))) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /** 某月某类型总额（分），退款已按负数抵消 */
    public long sumByMonth(String ym, int type) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String[] range = monthRange(ym);
        try (Cursor c = db.rawQuery(
                "SELECT IFNULL(SUM(" + AMOUNT_SIGNED + "),0) FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?" + STATS_FILTER,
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

    // ==================== 自动记账（v9） ====================

    /** 按状态查账单（待确认列表用），按交易时间倒序 */
    public List<Bill> queryByStatus(int status, int limit) {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Bill> list = new ArrayList<>();
        String order = DbHelper.COL_TXN_TIME + " DESC, " + DbHelper.COL_ID + " DESC";
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_STATUS + "=?", new String[]{String.valueOf(status)},
                null, null, order, String.valueOf(limit))) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /** 某状态的账单条数（状态卡上的「待确认 N 笔」） */
    public int countByStatus(int status) {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + DbHelper.TABLE_BILL
                        + " WHERE " + DbHelper.COL_STATUS + "=?",
                new String[]{String.valueOf(status)})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** 通知/截图来源但尚未与官方账单核对的条数；已忽略的不算 */
    public int countUnreconciled() {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + DbHelper.TABLE_BILL
                        + " WHERE " + DbHelper.COL_RECON + "=" + Bill.RECON_NONE
                        + " AND " + DbHelper.COL_SOURCE + " IN ("
                        + Bill.SOURCE_NOTIFY + "," + Bill.SOURCE_SCREENSHOT + ")"
                        + " AND " + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED,
                null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /**
     * 未对账清单：通知记下、但还没和官方账单核对过的账单，按交易时间倒序。
     * <p>
     * 口径与 {@link #countUnreconciled()} 完全一致——页面上写「12 笔」，点进去就必须是这 12 笔，
     * 不能一个按日期截断、一个按创建时间排序，否则用户会数出不一样的结果。
     * 已忽略的不算：用户已经明确说这笔不要了。
     */
    public List<Bill> queryUnreconciled(int limit) {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Bill> list = new ArrayList<>();
        String order = DbHelper.COL_TXN_TIME + " DESC, " + DbHelper.COL_ID + " DESC";
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_RECON + "=" + Bill.RECON_NONE
                        + " AND " + DbHelper.COL_SOURCE + " IN ("
                        + Bill.SOURCE_NOTIFY + "," + Bill.SOURCE_SCREENSHOT + ")"
                        + " AND " + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED,
                null, null, null, order, String.valueOf(limit))) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 批量把「仅通知」的账单标记为已核对（RECON_NOTIFY_ONLY）。
     *
     * @param ids 要标记的账单 id，空集合直接返回 0
     * @return 真正被更新的行数
     */
    public int markReconciled(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                in.append(',');
            }
            in.append(ids.get(i));
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_RECON, Bill.RECON_NOTIFY_ONLY);
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + " IN (" + in + ") AND " + DbHelper.COL_RECON + "=" + Bill.RECON_NONE,
                null);
    }

    /**
     * 找「可能是同一笔交易」的已有账单：金额相同、时间相近、状态不是已忽略。
     * <p>
     * 这是去重的第二道关卡——通知事件用 (notif_key, finger) 去重解决「同一条通知重复推送」，
     * 但「一笔交易被微信和支付宝各推一条」「通知 + 导入各产生一条」是不同事件，
     * 必须回到账单层面按金额/商户/时间做候选匹配。
     * <p>
     * 只返回候选，是否真合并由调用方决定（候选多于一条就是歧义，应进待确认）。
     *
     * @param amountFen 金额（分）
     * @param merchant  商户，可为 null（只按金额+时间匹配）
     * @param txnTime   交易时间（毫秒）；为 0 时不按时间过滤
     * @param windowMs  时间窗（毫秒）
     */
    public List<Bill> findCandidates(long amountFen, String merchant, long txnTime, long windowMs) {
        return findCandidates(amountFen, merchant, txnTime, windowMs, false);
    }

    /**
     * @param allowNullMerchant 为 true 时，商户为空的账单也算候选。
     *                          只用于截图与通知互相找同一笔：截图没识别到商户时，
     *                          仍要能和带商户的通知对上，否则会重复记两笔。
     */
    public List<Bill> findCandidates(long amountFen, String merchant, long txnTime, long windowMs,
                                     boolean allowNullMerchant) {
        SQLiteDatabase db = helper.getReadableDatabase();
        StringBuilder where = new StringBuilder(DbHelper.COL_AMOUNT + "=? AND "
                + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED);
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(amountFen));
        if (merchant != null && !merchant.isEmpty()) {
            if (allowNullMerchant) {
                where.append(" AND (").append(DbHelper.COL_MERCHANT).append("=? OR ")
                        .append(DbHelper.COL_MERCHANT).append(" IS NULL)");
            } else {
                where.append(" AND ").append(DbHelper.COL_MERCHANT).append("=?");
            }
            args.add(merchant);
        }
        if (txnTime > 0) {
            // 老账单 txn_time 为 0（升级前的存量数据），用 created_at 兜底比较
            where.append(" AND ((").append(DbHelper.COL_TXN_TIME).append(" BETWEEN ? AND ?)")
                    .append(" OR (").append(DbHelper.COL_TXN_TIME).append("=0 AND ")
                    .append(DbHelper.COL_CREATED_AT).append(" BETWEEN ? AND ?))");
            args.add(String.valueOf(txnTime - windowMs));
            args.add(String.valueOf(txnTime + windowMs));
            args.add(String.valueOf(txnTime - windowMs));
            args.add(String.valueOf(txnTime + windowMs));
        }
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null, where.toString(),
                args.toArray(new String[0]), null, null,
                DbHelper.COL_TXN_TIME + " DESC, " + DbHelper.COL_ID + " DESC")) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 找退款应该关联的原交易：同商户、普通消费、金额不小于退款额、未超过原金额、
     * 且还在退款有效期（30 天）内。按交易时间倒序，最近的那笔优先。
     * <p>
     * 只返回候选，关联是否唯一由调用方判断（多于一条就是歧义，应进待确认）。
     */
    public List<Bill> findRefundTargets(String merchant, long refundFen, long txnTime, long maxAgeMs) {
        SQLiteDatabase db = helper.getReadableDatabase();
        StringBuilder where = new StringBuilder(DbHelper.COL_TYPE + "=" + Bill.TYPE_EXPENSE)
                .append(" AND ").append(DbHelper.COL_KIND).append("=").append(Bill.KIND_NORMAL)
                .append(" AND ").append(DbHelper.COL_STATUS).append("<>").append(Bill.STATUS_IGNORED)
                .append(" AND ").append(DbHelper.COL_AMOUNT).append(">= CAST(? AS INTEGER)")
                .append(" AND (").append(DbHelper.COL_AMOUNT).append("-")
                .append(DbHelper.COL_REFUNDED_SUM).append(")>= CAST(? AS INTEGER)");
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(refundFen));
        args.add(String.valueOf(refundFen));
        if (merchant != null && !merchant.isEmpty()) {
            where.append(" AND ").append(DbHelper.COL_MERCHANT).append("=?");
            args.add(merchant);
        }
        if (txnTime > 0) {
            where.append(" AND ").append(DbHelper.COL_DATE).append(">=?");
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd",
                    java.util.Locale.CHINA);
            args.add(f.format(new java.util.Date(txnTime - maxAgeMs)));
        }
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null, where.toString(),
                args.toArray(new String[0]), null, null,
                DbHelper.COL_TXN_TIME + " DESC, " + DbHelper.COL_ID + " DESC")) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 待确认账单各自的「为什么进待确认」。
     * <p>
     * 原因记在通知事件表上（bill 表不存放过程信息），按 bill_uuid 关联取回。
     * 列表上把这个原因显示出来，用户才知道该确认还是该忽略，否则只能瞎点。
     *
     * @return bill.sync_uuid → 原因；查不到的不会出现在 map 里
     */
    public java.util.Map<String, String> pendingReasons(java.util.List<Bill> bills) {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        if (bills == null || bills.isEmpty()) {
            return map;
        }
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < bills.size(); i++) {
            if (i > 0) {
                in.append(',');
            }
            in.append('?');
        }
        String[] args = new String[bills.size()];
        for (int i = 0; i < bills.size(); i++) {
            args[i] = bills.get(i).syncUuid;
        }
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT " + DbHelper.COL_NE_BILL_UUID + "," + DbHelper.COL_NE_REASON
                        + " FROM " + DbHelper.TABLE_NOTIFY_EVENT
                        + " WHERE " + DbHelper.COL_NE_BILL_UUID + " IN (" + in + ")"
                        + " AND " + DbHelper.COL_NE_REASON + " IS NOT NULL"
                        + " ORDER BY " + DbHelper.COL_NE_ID + " ASC", args)) {
            while (c.moveToNext()) {
                map.put(c.getString(0), c.getString(1));
            }
        }
        return map;
    }

    /** 改交易状态（确认 / 忽略 / 退回待确认），同时打脏标让云端跟着变 */
    public int updateStatus(long id, int status) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_STATUS, status);
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** 累积原交易的退款额（部分退款可能多次），不改原交易金额本身 */
    public int addRefunded(String originalUuid, long amountFen) {
        if (originalUuid == null || originalUuid.isEmpty() || amountFen <= 0) {
            return 0;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        int updated;
        db.beginTransaction();
        try {
            // 用 SQL 自增，避免「读出来 + 加」的竞态（多条退款通知几乎同时到达）
            db.execSQL("UPDATE " + DbHelper.TABLE_BILL + " SET " + DbHelper.COL_REFUNDED_SUM
                            + "=" + DbHelper.COL_REFUNDED_SUM + "+?, " + DbHelper.COL_UPDATED_AT + "=?, "
                            + DbHelper.COL_DIRTY + "=1 WHERE " + DbHelper.COL_SYNC_UUID + "=?",
                    new Object[]{amountFen, System.currentTimeMillis(), originalUuid});
            try (Cursor c = db.rawQuery("SELECT changes()", null)) {
                updated = c.moveToFirst() ? c.getInt(0) : 0;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return updated;
    }

    /** 标记对账结果（已对账 / 仅通知 / 仅账单） */
    public int updateRecon(long id, int recon) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_RECON, recon);
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /**
     * 对账候选：某日期区间内、由通知记下、还没与官方账单核对过的账单。
     * <p>
     * 只取 {@code source=NOTIFY}：手工记的和上次导入的不参与匹配，
     * 否则「同一个商户同一金额」会把用户手记的账和官方账互相吞掉。
     * </p>
     */
    public List<Bill> queryReconCandidates(String dateFrom, String dateTo) {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_SOURCE + " IN ("
                        + Bill.SOURCE_NOTIFY + "," + Bill.SOURCE_SCREENSHOT + ")"
                        + " AND " + DbHelper.COL_RECON + "=" + Bill.RECON_NONE
                        + " AND " + DbHelper.COL_STATUS + "<>" + Bill.STATUS_IGNORED
                        + " AND " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<=?",
                new String[]{dateFrom, dateTo}, null, null,
                DbHelper.COL_DATE + " ASC, " + DbHelper.COL_ID + " ASC")) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /**
     * 补商户名（对账时官方账单比通知多这一项）。
     * <p>只补空值，不覆盖：用户可能手动改过商户，官方账单里的未必是用户想要的叫法。</p>
     */
    public int fillMerchant(long id, String merchant) {
        if (merchant == null || merchant.trim().isEmpty()) {
            return 0;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_MERCHANT, merchant.trim());
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=? AND (" + DbHelper.COL_MERCHANT + " IS NULL OR "
                        + DbHelper.COL_MERCHANT + "='')",
                new String[]{String.valueOf(id)});
    }

    /**
     * 给已有账单补上官方单号并标记对账结果。
     * <p>
     * 补单号而不是新建一条，是「同一笔消费只留一条」的关键：通知先记了账，官方账单后到，
     * 两者其实是一笔钱。单号一旦写到原账单上，下次重复导入就会被 ext_id 唯一索引挡住。
     * </p>
     * <p>
     * 传 null 表示只改对账状态（例如「通知有、账单无」）。
     * </p>
     */
    public int attachExtId(long id, String extId, int recon) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_RECON, recon);
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        if (extId != null && !extId.isEmpty()) {
            cv.put(DbHelper.COL_EXT_ID, extId);
        }
        return helper.getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** 按外部单号找已有账单（导入对账用） */
    public Bill findByExtId(String extId) {
        if (extId == null || extId.isEmpty()) {
            return null;
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_EXT_ID + "=?", new String[]{extId}, null, null, null)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** 最近一条通知来源账单的交易时间（状态卡「最近一次入账」） */
    public long lastNotifyBillTime() {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT MAX(COALESCE(NULLIF(" + DbHelper.COL_TXN_TIME + ",0),"
                        + DbHelper.COL_CREATED_AT + ")) FROM " + DbHelper.TABLE_BILL
                        + " WHERE " + DbHelper.COL_SOURCE + " IN ("
                        + Bill.SOURCE_NOTIFY + "," + Bill.SOURCE_SCREENSHOT + ")",
                null)) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    // ==================== 云同步专用 ====================

    /** 本地改过、尚未推云端的账单 */
    public List<Bill> queryDirty() {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Bill> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_DIRTY + "=1", null, null, null, null)) {
            while (c.moveToNext()) {
                list.add(read(c));
            }
        }
        return list;
    }

    /** 按 sync_uuid 找本地行（同步落库时判断更新还是插入） */
    public Bill findByUuid(String uuid) {
        if (uuid == null) {
            return null;
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, null,
                DbHelper.COL_SYNC_UUID + "=?", new String[]{uuid}, null, null, null)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /**
     * 云端数据落库（单事务）：按 UUID 存在则按 updatedAt 覆盖，不存在则插入。
     * <p>
     * 清脏标不能在拉取时无条件做——服务端回传的可能是本地刚推上去又原样回来的数据，
     * 只有确实由云端胜出（云端 updatedAt 更大）的行才覆盖本地，避免本地新改动被旧数据冲掉。
     *
     * @return 实际写入（新增或更新）的条数
     */
    /**
     * 云端数据落库（单事务）：按 UUID 存在则按 updatedAt 覆盖，不存在则插入。
     * <p>
     * 两道保护，避免丢用户改动：
     * 1. 云端版本必须比本地新（updatedAt 更大）才覆盖，否则保留本地；
     * 2. 本地仍是脏行（用户改过、还没推成功）时不覆盖——宁可本地留着，下次同步再推，
     *    也不能用服务端的旧值把用户刚做的修改冲掉。
     *
     * @param remote    云端回传的账单
     * @param justPushed 本次刚推上去的 UUID 集合：这些行服务端回传的就是本地上传的内容，
     *                   不需要再写一遍（写也是同样数据，纯属多余开销）
     * @return 实际写入（新增或更新）的条数
     */
    public int applyRemote(List<Bill> remote, java.util.Set<String> justPushed) {
        return applyRemote(remote, justPushed, java.util.Collections.<String>emptySet());
    }

    /** 冲突 UUID 对应服务端明确返回的权威版本，允许覆盖本地 dirty 行。 */
    public int applyRemote(List<Bill> remote, java.util.Set<String> justPushed,
                           java.util.Set<String> forceRemote) {
        return applyRemote(remote, justPushed, forceRemote, Long.MAX_VALUE);
    }

    /**
     * @param beforeSync 本次同步开始时的本地时间。冲突版本只能覆盖这个时间点之前的本地行；
     *                   同步期间又被用户改过的行必须保留 dirty，等下一次同步再推。
     */
    public int applyRemote(List<Bill> remote, java.util.Set<String> justPushed,
                           java.util.Set<String> forceRemote, long beforeSync) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        int applied = 0;
        db.beginTransaction();
        try {
            for (Bill bill : remote) {
                if (justPushed != null && justPushed.contains(bill.syncUuid)) {
                    continue; // 服务端已确认接受自己的版本，不用回写
                }
                boolean authoritativeConflict = forceRemote != null
                        && forceRemote.contains(bill.syncUuid);
                Bill local = findByUuid(bill.syncUuid);
                if (bill.remoteDeleted) {
                    // 墓碑不能无条件抹掉本地较新的未同步修改；同步期间的新编辑同样保留。
                    if (local != null && SyncConflictPolicy.shouldApplyRemoteDelete(
                            local.dirty, local.updatedAt, bill.updatedAt,
                            authoritativeConflict, beforeSync)) {
                        db.delete(DbHelper.TABLE_BILL,
                                DbHelper.COL_ID + "=?", new String[]{String.valueOf(local.id)});
                        applied++;
                    }
                    continue;
                }
                if (local == null) {
                    bill.dirty = false;  // 云端来的数据已经是干净的
                    // CONFLICT_IGNORE：即使有历史重复单号也跳过，不中断整批同步
                    long row = db.insertWithOnConflict(DbHelper.TABLE_BILL, null,
                            toValues(bill), SQLiteDatabase.CONFLICT_IGNORE);
                    if (row > 0) {
                        applied++;
                    }
                } else if (SyncConflictPolicy.shouldApplyRemote(
                        local.dirty, local.updatedAt, bill.updatedAt,
                        authoritativeConflict, beforeSync)) {
                    bill.id = local.id;
                    bill.dirty = false;
                    db.update(DbHelper.TABLE_BILL, toValues(bill),
                            DbHelper.COL_ID + "=?", new String[]{String.valueOf(local.id)});
                    applied++;
                }
                // 否则本地更新或本地有未推改动，忽略云端旧版本
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return applied;
    }

    /**
     * 同步成功后清掉脏标。
     * <p>
     * 只清「推送时刻之前改过」的行：同步是耗时操作，期间用户可能又改了某笔账单
     * （updatedAt 会刷新成更新的时间）。如果只按 UUID 清脏标，这次新改动会被一起清掉，
     * 永远推不上去——所以用 beforeSync 时间戳做保护。
     */
    public int clearDirty(List<String> uuids, long beforeSync) {
        if (uuids == null || uuids.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        int cleared = 0;
        db.beginTransaction();
        try {
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(DbHelper.COL_DIRTY, 0);
            for (String uuid : uuids) {
                cleared += db.update(DbHelper.TABLE_BILL, cv,
                        DbHelper.COL_SYNC_UUID + "=? AND " + DbHelper.COL_DIRTY + "=1"
                                + " AND " + DbHelper.COL_UPDATED_AT + "<=?",
                        new String[]{uuid, String.valueOf(beforeSync)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return cleared;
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
        SQLiteDatabase db = helper.getWritableDatabase();
        // 逐条记墓碑：否则云端数据会在下次同步时全量拉回来，清空等于没清
        List<String> uuids = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_BILL, new String[]{DbHelper.COL_SYNC_UUID},
                DbHelper.COL_SYNC_UUID + " IS NOT NULL", null, null, null, null)) {
            while (c.moveToNext()) {
                uuids.add(c.getString(0));
            }
        }
        db.beginTransaction();
        try {
            for (String uuid : uuids) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(DbHelper.COL_TOMB_UUID, uuid);
                cv.put(DbHelper.COL_TOMB_DELETED_AT, System.currentTimeMillis());
                db.insertWithOnConflict(DbHelper.TABLE_TOMBSTONE, null, cv,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return db.delete(DbHelper.TABLE_BILL, null, null);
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
        // 分类改名同样是一次数据变更，必须让这些账单在下次同步时推上去
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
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
                "SELECT " + DbHelper.COL_CATEGORY + ", SUM(" + AMOUNT_SIGNED + ") AS total" +
                        " FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?" + STATS_FILTER +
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
                "SELECT substr(" + DbHelper.COL_DATE + ",1,7) AS ym, SUM(" + AMOUNT_SIGNED + ")" +
                        " FROM " + DbHelper.TABLE_BILL +
                        " WHERE " + DbHelper.COL_DATE + ">=? AND " + DbHelper.COL_DATE + "<? AND "
                        + DbHelper.COL_TYPE + "=?" + STATS_FILTER +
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
        int uuidIndex = c.getColumnIndex(DbHelper.COL_SYNC_UUID);
        bill.syncUuid = uuidIndex >= 0 ? c.getString(uuidIndex) : null;
        int updatedIndex = c.getColumnIndex(DbHelper.COL_UPDATED_AT);
        bill.updatedAt = updatedIndex >= 0 ? c.getLong(updatedIndex) : 0;
        int dirtyIndex = c.getColumnIndex(DbHelper.COL_DIRTY);
        bill.dirty = dirtyIndex >= 0 && c.getInt(dirtyIndex) == 1;
        // v9 列：老库升级瞬间这些列已由 Migration 补齐，但降级回旧版再升上来时要容错
        int sourceIndex = c.getColumnIndex(DbHelper.COL_SOURCE);
        bill.source = sourceIndex >= 0 ? c.getInt(sourceIndex) : Bill.SOURCE_MANUAL;
        int kindIndex = c.getColumnIndex(DbHelper.COL_KIND);
        bill.kind = kindIndex >= 0 ? c.getInt(kindIndex) : Bill.KIND_NORMAL;
        int merchantIndex = c.getColumnIndex(DbHelper.COL_MERCHANT);
        bill.merchant = merchantIndex >= 0 ? c.getString(merchantIndex) : null;
        int txnTimeIndex = c.getColumnIndex(DbHelper.COL_TXN_TIME);
        bill.txnTime = txnTimeIndex >= 0 ? c.getLong(txnTimeIndex) : 0L;
        int statusIndex = c.getColumnIndex(DbHelper.COL_STATUS);
        bill.status = statusIndex >= 0 ? c.getInt(statusIndex) : Bill.STATUS_CONFIRMED;
        int reconIndex = c.getColumnIndex(DbHelper.COL_RECON);
        bill.recon = reconIndex >= 0 ? c.getInt(reconIndex) : Bill.RECON_NONE;
        int refundOfIndex = c.getColumnIndex(DbHelper.COL_REFUND_OF);
        bill.refundOf = refundOfIndex >= 0 ? c.getString(refundOfIndex) : null;
        int refundedIndex = c.getColumnIndex(DbHelper.COL_REFUNDED_SUM);
        bill.refundedSum = refundedIndex >= 0 ? c.getLong(refundedIndex) : 0L;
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
