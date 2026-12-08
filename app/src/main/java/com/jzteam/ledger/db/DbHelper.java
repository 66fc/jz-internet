package com.jzteam.ledger.db;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

/**
 * 数据库帮助类：只负责建表和版本升级，SQL 一眼可见，便于答辩讲解。
 *
 * 版本历史：
 * v1 建表 + date 索引；
 * v2 补 (date, type) 复合索引（批次 5 的性能优化）；
 * v3 补 ext_id 列（账单导入去重用的外部交易单号）；
 * v4 给 ext_id 加唯一部分索引（!17，导入去重的 DB 层兜底）；
 * v5 删掉被复合索引覆盖的冗余 idx_bill_date（!21）；
 * v6 加云同步三列 sync_uuid / updated_at / dirty（客户端同步）；
 * v7 给 v6 已有的空 UUID 账单回填（v6 只加了列，存量行没 UUID 导致同步被服务端丢弃）；
 * v8 补建删除墓碑表（v7 那一版漏建，已升到 v7 的设备必须在这里补上）；
 * v9 自动记账：bill 加来源/性质/商户/交易时间/状态/对账/退款关联 8 列，
 *    新增 notify_event（通知事件）与 merchant_rule（商户分类规则）两张表。
 * v10 多实体云同步 + 游戏化：新增三张同步影子表（sync_category / sync_budget /
 *    sync_setting，带 updated_at + dirty）与三张游戏化权威表（streak_day / badge /
 *    challenge）。影子表只记「同步状态」，界面仍读 Prefs；升级时从 Prefs 播种并全部标脏，
 *    保证老设备升级后第一次同步就能把预算、自定义分类、白名单设置推上云。
 * <p>
 * 注意：!17 与 !21 都动了 DB_VERSION，合入顺序上 !17 先合（v4）、!21 后合（v5）。
 * 本合流分支已把各段迁移逻辑都保留，v1→v9 一次升级到位。
 */
public class DbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "xiaozhangben.db";
    private static final int DB_VERSION = 10;

    public static final String TABLE_BILL = "bill";
    public static final String COL_ID = "id";
    public static final String COL_TYPE = "type";
    public static final String COL_CATEGORY = "category";
    public static final String COL_AMOUNT = "amount";
    public static final String COL_DATE = "date";
    public static final String COL_NOTE = "note";
    public static final String COL_CREATED_AT = "created_at";
    /** 外部账单的交易单号，用于导入去重；手记账单为 null */
    public static final String COL_EXT_ID = "ext_id";
    /** 云同步用的稳定 UUID：客户端生成，服务端按它做业务唯一键 */
    public static final String COL_SYNC_UUID = "sync_uuid";
    /** 最后修改时间（毫秒），同步冲突判断用「最后写入优先」 */
    public static final String COL_UPDATED_AT = "updated_at";
    /** 脏标记：1=本地改过尚未推到云端，同步成功后清 0 */
    public static final String COL_DIRTY = "dirty";

    // ---------------- v9：自动记账相关列 ----------------
    /** 来源：0 手工 / 1 通知 / 2 导入，见 Bill.SOURCE_* */
    public static final String COL_SOURCE = "source";
    /** 交易性质：0 普通 / 1 退款 / 2 转账 / 3 红包 / 4 收款，见 Bill.KIND_* */
    public static final String COL_KIND = "kind";
    /** 商户（对方）名称 */
    public static final String COL_MERCHANT = "merchant";
    /** 真实交易时间（毫秒）；0 表示未知，统计与对账按 date + createdAt 回落 */
    public static final String COL_TXN_TIME = "txn_time";
    /** 交易状态：0 待确认 / 1 已确认 / 2 已忽略，见 Bill.STATUS_* */
    public static final String COL_STATUS = "status";
    /** 对账状态：0 未对账 / 1 已对账 / 2 仅通知 / 3 仅账单，见 Bill.RECON_* */
    public static final String COL_RECON = "recon";
    /** 退款的原始交易 sync_uuid */
    public static final String COL_REFUND_OF = "refund_of";
    /** 原交易已累计退回金额（分） */
    public static final String COL_REFUNDED_SUM = "refunded_sum";

    private static final String SQL_CREATE_BILL =
            "CREATE TABLE " + TABLE_BILL + " (" +
                    COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    COL_TYPE + " INTEGER NOT NULL, " +
                    COL_CATEGORY + " TEXT NOT NULL, " +
                    COL_AMOUNT + " INTEGER NOT NULL, " +
                    COL_DATE + " TEXT NOT NULL, " +
                    COL_NOTE + " TEXT, " +
                    COL_CREATED_AT + " INTEGER NOT NULL, " +
                    COL_EXT_ID + " TEXT, " +
                    COL_SYNC_UUID + " TEXT, " +
                    COL_UPDATED_AT + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_DIRTY + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_SOURCE + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_KIND + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_MERCHANT + " TEXT, " +
                    COL_TXN_TIME + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_STATUS + " INTEGER NOT NULL DEFAULT 1, " +
                    COL_RECON + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_REFUND_OF + " TEXT, " +
                    COL_REFUNDED_SUM + " INTEGER NOT NULL DEFAULT 0)";

    /**
     * v1 的单列 date 索引。
     * <p>
     * 从 v4 起不再创建：它已被 {@link #SQL_CREATE_INDEX_DATE_TYPE}（复合索引）完全覆盖——
     * 复合索引的最左前缀就是 date，只按 date 过滤的查询照样能走它。留着只会白占空间
     * 并拖慢每次写入。老库在 onUpgrade 里 DROP 掉。
     */
    private static final String SQL_DROP_LEGACY_INDEX = "DROP INDEX IF EXISTS idx_bill_date";

    /** 月+类型是最高频的查询条件（首页汇总、列表、统计都按它过滤），建复合索引 */
    private static final String SQL_CREATE_INDEX_DATE_TYPE =
            "CREATE INDEX IF NOT EXISTS idx_bill_date_type ON " + TABLE_BILL
                    + "(" + COL_DATE + ", " + COL_TYPE + ")";

    /**
     * ext_id 唯一部分索引：只对非 NULL 值生效（手记账单 ext_id 为 NULL，
     * 而 SQLite 的 UNIQUE 允许多个 NULL，所以普通 UNIQUE 索引在这里也够用；
     * 用部分索引是为了语义更明确，且不把手记账单纳入约束）。
     * <p>
     * 导入去重原先完全靠 BillImporter 传入的已有单号集合，DB 层没有约束——
     * 并发导入或代码路径变更都可能写进重复账单，这里加一道兜底。
     */
    private static final String SQL_CREATE_INDEX_EXT_ID =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_bill_ext_id ON " + TABLE_BILL
                    + "(" + COL_EXT_ID + ") WHERE " + COL_EXT_ID + " IS NOT NULL";

    /** sync_uuid 唯一索引：同步时按 UUID 定位本地行，必须唯一 */
    private static final String SQL_CREATE_INDEX_SYNC_UUID =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_bill_sync_uuid ON " + TABLE_BILL
                    + "(" + COL_SYNC_UUID + ") WHERE " + COL_SYNC_UUID + " IS NOT NULL";

    // ---------------- 删除墓碑 ----------------
    /** 已删除但还没推给云端的账单 UUID：用于同步删除，防止云端旧数据把删掉的账单"复活" */
    public static final String TABLE_TOMBSTONE = "bill_tombstone";
    public static final String COL_TOMB_UUID = "uuid";
    public static final String COL_TOMB_DELETED_AT = "deleted_at";

    private static final String SQL_CREATE_TOMBSTONE =
            "CREATE TABLE IF NOT EXISTS " + TABLE_TOMBSTONE + " (" +
                    COL_TOMB_UUID + " TEXT PRIMARY KEY, " +
                    COL_TOMB_DELETED_AT + " INTEGER NOT NULL)";

    // ---------------- 通知事件表（v9） ----------------
    /**
     * 通知事件：每一条收到的支付通知都留痕，与「财务交易」严格分离。
     * <p>
     * 为什么必须有这张表：通知是「事件」，账单是「交易」。同一条通知可能被系统重发多次、
     * 一笔交易可能收到多条通知、一个通知也可能解析失败。没有事件表就无法回答
     * 「这笔账是哪条通知生成的」「这条通知为什么没生成账」，去重和对账都无从下手。
     * <p>
     * 唯一约束 (notif_key, finger)：同一通知 key + 同样内容只落一次，
     * 系统重发同一条通知会被 DB 直接挡掉，不依赖进程内变量（重启也不会漏）。
     */
    public static final String TABLE_NOTIFY_EVENT = "notify_event";
    public static final String COL_NE_ID = "id";
    public static final String COL_NE_PKG = "pkg";
    public static final String COL_NE_KEY = "notif_key";
    /** 内容指纹：标题 + 正文 + 金额 的摘要，用于区分「同 key 但内容变了」 */
    public static final String COL_NE_FINGER = "finger";
    public static final String COL_NE_TITLE = "title";
    public static final String COL_NE_TEXT = "text";
    public static final String COL_NE_AMOUNT = "amount_fen";
    public static final String COL_NE_KIND = "kind";
    public static final String COL_NE_CONFIDENCE = "confidence";
    public static final String COL_NE_RECEIVED_AT = "received_at";
    public static final String COL_NE_TXN_TIME = "txn_time";
    public static final String COL_NE_STATE = "state";
    public static final String COL_NE_REASON = "fail_reason";
    /** 该事件生成的账单 sync_uuid；未生成/待确认为 null */
    public static final String COL_NE_BILL_UUID = "bill_uuid";

    /** 事件状态：已解析并成功入账 */
    public static final int NE_STATE_POSTED = 1;
    /** 事件状态：解析成功但置信度不足，进待确认 */
    public static final int NE_STATE_PENDING = 2;
    /** 事件状态：重复通知 / 非支付，已丢弃 */
    public static final int NE_STATE_DROPPED = 3;
    /** 事件状态：解析失败（无金额 / 结构不认识） */
    public static final int NE_STATE_FAILED = 4;

    private static final String SQL_CREATE_NOTIFY_EVENT =
            "CREATE TABLE IF NOT EXISTS " + TABLE_NOTIFY_EVENT + " (" +
                    COL_NE_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    COL_NE_PKG + " TEXT NOT NULL, " +
                    COL_NE_KEY + " TEXT NOT NULL, " +
                    COL_NE_FINGER + " TEXT NOT NULL, " +
                    COL_NE_TITLE + " TEXT, " +
                    COL_NE_TEXT + " TEXT, " +
                    COL_NE_AMOUNT + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_NE_KIND + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_NE_CONFIDENCE + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_NE_RECEIVED_AT + " INTEGER NOT NULL, " +
                    COL_NE_TXN_TIME + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_NE_STATE + " INTEGER NOT NULL, " +
                    COL_NE_REASON + " TEXT, " +
                    COL_NE_BILL_UUID + " TEXT)";

    private static final String SQL_CREATE_INDEX_NE_UNIQUE =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_ne_key_finger ON " + TABLE_NOTIFY_EVENT
                    + "(" + COL_NE_KEY + ", " + COL_NE_FINGER + ")";

    private static final String SQL_CREATE_INDEX_NE_TIME =
            "CREATE INDEX IF NOT EXISTS idx_ne_received ON " + TABLE_NOTIFY_EVENT
                    + "(" + COL_NE_RECEIVED_AT + ")";

    // ---------------- 商户分类规则表（v9） ----------------
    /**
     * 商户 → 分类的长期规则。命中次数用于「用户改了分类是否另存规则」的判断，
     * 也方便以后按使用频率排序。
     */
    public static final String TABLE_MERCHANT_RULE = "merchant_rule";
    public static final String COL_MR_MERCHANT = "merchant";
    public static final String COL_MR_CATEGORY = "category";
    public static final String COL_MR_TYPE = "type";
    public static final String COL_MR_HITS = "hits";
    public static final String COL_MR_UPDATED_AT = "updated_at";

    private static final String SQL_CREATE_MERCHANT_RULE =
            "CREATE TABLE IF NOT EXISTS " + TABLE_MERCHANT_RULE + " (" +
                    COL_MR_MERCHANT + " TEXT PRIMARY KEY, " +
                    COL_MR_CATEGORY + " TEXT NOT NULL, " +
                    COL_MR_TYPE + " INTEGER NOT NULL, " +
                    COL_MR_HITS + " INTEGER NOT NULL DEFAULT 1, " +
                    COL_MR_UPDATED_AT + " INTEGER NOT NULL)";

    /** 待确认 / 未对账列表按状态过滤，数据量大时也需要索引 */
    private static final String SQL_CREATE_INDEX_BILL_STATUS =
            "CREATE INDEX IF NOT EXISTS idx_bill_status ON " + TABLE_BILL + "(" + COL_STATUS + ")";

    private static final String SQL_CREATE_INDEX_BILL_TXN_TIME =
            "CREATE INDEX IF NOT EXISTS idx_bill_txn_time ON " + TABLE_BILL + "(" + COL_TXN_TIME + ")";

    // ---------------- v10：多实体云同步影子表 + 游戏化表 ----------------
    /**
     * 分类 / 预算 / 设置的同步影子表。
     *
     * 为什么是「影子表」而不是把 Prefs 搬进 SQLite：界面读写的仍是 Prefs，
     * 影子表只补 Prefs 缺的两件事——「这一行最后改是什么时候」和「改了还没推」。
     * 有了这两列，服务端那套「最后写入优先 + 增量回传」才玩得转。
     */
    public static final String TABLE_SYNC_CATEGORY = "sync_category";
    public static final String COL_SC_TYPE = "type";
    public static final String COL_SC_NAME = "name";
    public static final String COL_SC_UPDATED_AT = "updated_at";
    public static final String COL_SC_DIRTY = "dirty";
    public static final String COL_SC_DELETED = "deleted";

    public static final String TABLE_SYNC_BUDGET = "sync_budget";
    public static final String COL_SB_YM = "ym";
    public static final String COL_SB_AMOUNT = "amount";
    public static final String COL_SB_UPDATED_AT = "updated_at";
    public static final String COL_SB_DIRTY = "dirty";

    public static final String TABLE_SYNC_SETTING = "sync_setting";
    public static final String COL_SS_KEY = "key";
    public static final String COL_SS_VALUE = "value";
    public static final String COL_SS_UPDATED_AT = "updated_at";
    public static final String COL_SS_DIRTY = "dirty";

    /** 打卡日：与账单解耦，删掉某天的账单不会让打卡消失 */
    public static final String TABLE_STREAK_DAY = "streak_day";
    public static final String COL_SD_DATE = "date";
    public static final String COL_SD_UPDATED_AT = "updated_at";
    public static final String COL_SD_DIRTY = "dirty";

    /** 徽章 / 成长阶段：只升不降 */
    public static final String TABLE_BADGE = "badge";
    public static final String COL_BG_CODE = "code";
    public static final String COL_BG_ACHIEVED_AT = "achieved_at";
    public static final String COL_BG_UPDATED_AT = "updated_at";
    public static final String COL_BG_DIRTY = "dirty";

    /** 挑战：uuid 做业务唯一键，删除打墓碑 */
    public static final String TABLE_CHALLENGE = "challenge";
    public static final String COL_CH_UUID = "uuid";
    public static final String COL_CH_CODE = "code";
    public static final String COL_CH_TITLE = "title";
    public static final String COL_CH_TARGET = "target";
    public static final String COL_CH_PROGRESS = "progress";
    public static final String COL_CH_STATUS = "status";
    public static final String COL_CH_CREATED_AT = "created_at";
    public static final String COL_CH_UPDATED_AT = "updated_at";
    public static final String COL_CH_DIRTY = "dirty";
    public static final String COL_CH_DELETED = "deleted";

    private static final String SQL_CREATE_SYNC_CATEGORY =
            "CREATE TABLE IF NOT EXISTS " + TABLE_SYNC_CATEGORY + " (" +
                    COL_SC_TYPE + " INTEGER NOT NULL, " +
                    COL_SC_NAME + " TEXT NOT NULL, " +
                    COL_SC_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_SC_DIRTY + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_SC_DELETED + " INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(" + COL_SC_TYPE + ", " + COL_SC_NAME + "))";

    private static final String SQL_CREATE_SYNC_BUDGET =
            "CREATE TABLE IF NOT EXISTS " + TABLE_SYNC_BUDGET + " (" +
                    COL_SB_YM + " TEXT PRIMARY KEY, " +
                    COL_SB_AMOUNT + " INTEGER NOT NULL, " +
                    COL_SB_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_SB_DIRTY + " INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_CREATE_SYNC_SETTING =
            "CREATE TABLE IF NOT EXISTS " + TABLE_SYNC_SETTING + " (" +
                    COL_SS_KEY + " TEXT PRIMARY KEY, " +
                    COL_SS_VALUE + " TEXT, " +
                    COL_SS_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_SS_DIRTY + " INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_CREATE_STREAK_DAY =
            "CREATE TABLE IF NOT EXISTS " + TABLE_STREAK_DAY + " (" +
                    COL_SD_DATE + " TEXT PRIMARY KEY, " +
                    COL_SD_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_SD_DIRTY + " INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_CREATE_BADGE =
            "CREATE TABLE IF NOT EXISTS " + TABLE_BADGE + " (" +
                    COL_BG_CODE + " TEXT PRIMARY KEY, " +
                    COL_BG_ACHIEVED_AT + " INTEGER NOT NULL, " +
                    COL_BG_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_BG_DIRTY + " INTEGER NOT NULL DEFAULT 0)";

    private static final String SQL_CREATE_CHALLENGE =
            "CREATE TABLE IF NOT EXISTS " + TABLE_CHALLENGE + " (" +
                    COL_CH_UUID + " TEXT PRIMARY KEY, " +
                    COL_CH_CODE + " TEXT NOT NULL, " +
                    COL_CH_TITLE + " TEXT, " +
                    COL_CH_TARGET + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_CH_PROGRESS + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_CH_STATUS + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_CH_CREATED_AT + " INTEGER NOT NULL, " +
                    COL_CH_UPDATED_AT + " INTEGER NOT NULL, " +
                    COL_CH_DIRTY + " INTEGER NOT NULL DEFAULT 0, " +
                    COL_CH_DELETED + " INTEGER NOT NULL DEFAULT 0)";

    private static DbHelper instance;
    /** 升级时要从 Prefs 播种影子表，需要 Context */
    private final Context appContext;

    public static synchronized DbHelper get(Context context) {
        if (instance == null) {
            instance = new DbHelper(context.getApplicationContext());
        }
        return instance;
    }

    private DbHelper(@Nullable Context context) {
        super(context, DB_NAME, null, DB_VERSION);
        this.appContext = context == null ? null : context.getApplicationContext();
    }

    /**
     * 启用 WAL（Write-Ahead Logging）。
     * <p>
     * 默认的 rollback journal 模式下「读」会阻塞「写」、「写」也会阻塞「读」。
     * 本项目从 !14 起把首页汇总与列表查询挪到了后台线程，主线程读 + 后台线程写
     * 同时发生时更容易撞上 {@code SQLiteDatabaseLockedException}。
     * WAL 允许读写并发（一个写者 + 多个读者），而且写操作更快。
     */
    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.enableWriteAheadLogging();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(SQL_CREATE_BILL);
        // 只建复合索引：单列 date 索引已被它覆盖，不再单独建
        db.execSQL(SQL_CREATE_INDEX_DATE_TYPE);
        db.execSQL(SQL_CREATE_INDEX_EXT_ID);
        db.execSQL(SQL_CREATE_INDEX_SYNC_UUID);
        db.execSQL(SQL_CREATE_TOMBSTONE);
        db.execSQL(SQL_CREATE_NOTIFY_EVENT);
        db.execSQL(SQL_CREATE_INDEX_NE_UNIQUE);
        db.execSQL(SQL_CREATE_INDEX_NE_TIME);
        db.execSQL(SQL_CREATE_MERCHANT_RULE);
        db.execSQL(SQL_CREATE_INDEX_BILL_STATUS);
        db.execSQL(SQL_CREATE_INDEX_BILL_TXN_TIME);
        db.execSQL(SQL_CREATE_SYNC_CATEGORY);
        db.execSQL(SQL_CREATE_SYNC_BUDGET);
        db.execSQL(SQL_CREATE_SYNC_SETTING);
        db.execSQL(SQL_CREATE_STREAK_DAY);
        db.execSQL(SQL_CREATE_BADGE);
        db.execSQL(SQL_CREATE_CHALLENGE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 逐版本迁移，绝不清库：任何一次 DB_VERSION 提升都不能 DROP 用户数据
        if (oldVersion < 2) {
            db.execSQL(SQL_CREATE_INDEX_DATE_TYPE);
        }
        if (oldVersion < 3 && !hasColumn(db, TABLE_BILL, COL_EXT_ID)) {
            db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + COL_EXT_ID + " TEXT");
        }
        if (oldVersion < 4) {
            // 老库里可能已经有重复 ext_id（此前无约束），先清掉重复再建唯一索引，
            // 否则 CREATE UNIQUE INDEX 会直接抛 SQLiteConstraintException 导致升级失败
            db.execSQL("DELETE FROM " + TABLE_BILL + " WHERE " + COL_ID + " NOT IN ("
                    + "SELECT MIN(" + COL_ID + ") FROM " + TABLE_BILL
                    + " WHERE " + COL_EXT_ID + " IS NOT NULL GROUP BY " + COL_EXT_ID + ")"
                    + " AND " + COL_EXT_ID + " IS NOT NULL");
            db.execSQL(SQL_CREATE_INDEX_EXT_ID);
        }
        if (oldVersion < 5) {
            // idx_bill_date（单列）已被 idx_bill_date_type（复合）完全覆盖：
            // 复合索引的最左前缀就是 date，只按 date 过滤的查询照样能走它。
            // 留着只会白占空间并拖慢每次写入。
            db.execSQL(SQL_DROP_LEGACY_INDEX);
        }
        if (oldVersion < 6) {
            // 云同步三列，逐列加并先判存在：老库可能由两条分支的不同 v5 升上来
            if (!hasColumn(db, TABLE_BILL, COL_SYNC_UUID)) {
                db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + COL_SYNC_UUID + " TEXT");
            }
            if (!hasColumn(db, TABLE_BILL, COL_UPDATED_AT)) {
                db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + COL_UPDATED_AT
                        + " INTEGER NOT NULL DEFAULT 0");
            }
            if (!hasColumn(db, TABLE_BILL, COL_DIRTY)) {
                db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + COL_DIRTY
                        + " INTEGER NOT NULL DEFAULT 0");
            }
            db.execSQL(SQL_CREATE_INDEX_SYNC_UUID);
            // 老账单迁移前没有 UUID：空 UUID 推到服务端会被整行丢弃（服务端按 uuid 做唯一键），
            // 必须给存量数据回填一个稳定 UUID 和合理的 updatedAt，否则历史账单永远上不了云。
            android.database.Cursor c = db.rawQuery(
                    "SELECT " + COL_ID + " FROM " + TABLE_BILL
                            + " WHERE " + COL_SYNC_UUID + " IS NULL OR " + COL_SYNC_UUID + "=''", null);
            try {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(COL_SYNC_UUID, java.util.UUID.randomUUID().toString());
                    cv.put(COL_UPDATED_AT, System.currentTimeMillis());
                    cv.put(COL_DIRTY, 1);
                    db.update(TABLE_BILL, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
                }
            } finally {
                c.close();
            }
        }
        if (oldVersion < 7) {
            // 从 v6 升上来的设备：v6 迁移未回填（或回填时账单为空），这里再兜底一次
            android.database.Cursor c = db.rawQuery(
                    "SELECT " + COL_ID + " FROM " + TABLE_BILL
                            + " WHERE " + COL_SYNC_UUID + " IS NULL OR " + COL_SYNC_UUID + "=''", null);
            try {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(COL_SYNC_UUID, java.util.UUID.randomUUID().toString());
                    cv.put(COL_UPDATED_AT, System.currentTimeMillis());
                    cv.put(COL_DIRTY, 1);
                    db.update(TABLE_BILL, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
                }
            } finally {
                c.close();
            }
            db.execSQL(SQL_CREATE_TOMBSTONE);
        }
        if (oldVersion < 8) {
            // v7 已发过一版但那版没建墓碑表（表是后来补上的），这里补建。
            // 用 IF NOT EXISTS，v8 全新安装走 onCreate 也不会重复建
            db.execSQL(SQL_CREATE_TOMBSTONE);
        }
        if (oldVersion < 9) {
            // 自动记账升级：bill 全部用加列，存量账单默认「手工来源 / 普通性质 / 已确认」，
            // 语义与升级前完全一致，不需要回填，也不会让老数据在统计里变样。
            addColumnIfMissing(db, COL_SOURCE, " INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(db, COL_KIND, " INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(db, COL_MERCHANT, " TEXT");
            addColumnIfMissing(db, COL_TXN_TIME, " INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(db, COL_STATUS, " INTEGER NOT NULL DEFAULT 1");
            addColumnIfMissing(db, COL_RECON, " INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(db, COL_REFUND_OF, " TEXT");
            addColumnIfMissing(db, COL_REFUNDED_SUM, " INTEGER NOT NULL DEFAULT 0");
            db.execSQL(SQL_CREATE_NOTIFY_EVENT);
            db.execSQL(SQL_CREATE_INDEX_NE_UNIQUE);
            db.execSQL(SQL_CREATE_INDEX_NE_TIME);
            db.execSQL(SQL_CREATE_MERCHANT_RULE);
            db.execSQL(SQL_CREATE_INDEX_BILL_STATUS);
            db.execSQL(SQL_CREATE_INDEX_BILL_TXN_TIME);
        }
        if (oldVersion < 10) {
            db.execSQL(SQL_CREATE_SYNC_CATEGORY);
            db.execSQL(SQL_CREATE_SYNC_BUDGET);
            db.execSQL(SQL_CREATE_SYNC_SETTING);
            db.execSQL(SQL_CREATE_STREAK_DAY);
            db.execSQL(SQL_CREATE_BADGE);
            db.execSQL(SQL_CREATE_CHALLENGE);
            seedSyncShadow(db);
        }
    }

    /**
     * v10 首次升级：把 Prefs 里已有的预算 / 自定义分类 / 白名单设置播种进影子表。
     *
     * 全部标脏（dirty=1）：老设备升级前这些值从没上过云，播种后第一次同步就会整批推上去。
     * 只在影子表为空时播种，避免重复升级把远端刚落库的值又覆盖成旧的。
     */
    private void seedSyncShadow(SQLiteDatabase db) {
        if (appContext == null) {
            return;
        }
        if (hasRows(db, TABLE_SYNC_CATEGORY) || hasRows(db, TABLE_SYNC_BUDGET)
                || hasRows(db, TABLE_SYNC_SETTING)) {
            return;
        }
        android.content.SharedPreferences sp =
                appContext.getSharedPreferences(com.jzteam.ledger.util.Prefs.FILE, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();

        for (java.util.Map.Entry<String, ?> entry : sp.getAll().entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null
                    || !key.startsWith(com.jzteam.ledger.util.Prefs.KEY_BUDGET_PREFIX)
                    || !(value instanceof Long)) {
                continue;
            }
            String ym = key.substring(com.jzteam.ledger.util.Prefs.KEY_BUDGET_PREFIX.length());
            if (ym.isEmpty()) {
                continue;
            }
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(COL_SB_YM, ym);
            cv.put(COL_SB_AMOUNT, (Long) value);
            cv.put(COL_SB_UPDATED_AT, now);
            cv.put(COL_SB_DIRTY, 1);
            db.insertWithOnConflict(TABLE_SYNC_BUDGET, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        }

        for (int type = 0; type <= 1; type++) {
            String raw = sp.getString(com.jzteam.ledger.util.Prefs.KEY_CUSTOM_PREFIX + type, "");
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            for (String name : raw.split("\n")) {
                String trimmed = name.trim();
                if (trimmed.isEmpty()
                        || com.jzteam.ledger.util.Prefs.checkCategoryName(trimmed) != null) {
                    continue;
                }
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(COL_SC_TYPE, type);
                cv.put(COL_SC_NAME, trimmed);
                cv.put(COL_SC_UPDATED_AT, now);
                cv.put(COL_SC_DIRTY, 1);
                cv.put(COL_SC_DELETED, 0);
                db.insertWithOnConflict(TABLE_SYNC_CATEGORY, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
        }

        for (String key : com.jzteam.ledger.util.Prefs.SYNCED_SETTING_KEYS) {
            if (!sp.contains(key)) {
                continue;
            }
            String value = com.jzteam.ledger.util.Prefs.stringifySetting(sp, key);
            if (value == null) {
                continue;
            }
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(COL_SS_KEY, key);
            cv.put(COL_SS_VALUE, value);
            cv.put(COL_SS_UPDATED_AT, now);
            cv.put(COL_SS_DIRTY, 1);
            db.insertWithOnConflict(TABLE_SYNC_SETTING, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    private boolean hasRows(SQLiteDatabase db, String table) {
        Cursor cursor = db.rawQuery("SELECT 1 FROM " + table + " LIMIT 1", null);
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    /** 加列前先查 PRAGMA，避免两条升级路径（v8→v9 / 全新安装）重复 ALTER 抛异常 */
    private void addColumnIfMissing(SQLiteDatabase db, String column, String definition) {
        if (!hasColumn(db, TABLE_BILL, column)) {
            db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + column + definition);
        }
    }

    /**
     * 版本回退（装回了旧版 APK）：默认行为是直接抛异常导致应用打不开。
     * 这里选择「什么也不做」——旧代码不认识新加的列/索引，但也不会因此崩，
     * 顶多是新功能不可用；总比用户一启动就闪退、连数据都看不到要好。
     */
    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 故意留空：不 DROP、不清库
    }

    /** 两条分支各自升过 v2（一个加列、一个加索引），升级前先确认列是否存在，避免重复 ALTER */
    private boolean hasColumn(SQLiteDatabase db, String table, String column) {
        Cursor cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null);
        try {
            int nameIndex = cursor.getColumnIndex("name");
            while (cursor.moveToNext()) {
                if (column.equals(cursor.getString(nameIndex))) {
                    return true;
                }
            }
            return false;
        } finally {
            cursor.close();
        }
    }
}
