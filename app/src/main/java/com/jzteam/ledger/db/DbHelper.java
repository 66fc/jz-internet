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
 * v8 补建删除墓碑表（v7 那一版漏建，已升到 v7 的设备必须在这里补上）。
 * <p>
 * 注意：!17 与 !21 都动了 DB_VERSION，合入顺序上 !17 先合（v4）、!21 后合（v5）。
 * 本合流分支已把各段迁移逻辑都保留，v1→v8 一次升级到位。
 */
public class DbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "xiaozhangben.db";
    private static final int DB_VERSION = 8;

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
                    COL_DIRTY + " INTEGER NOT NULL DEFAULT 0)";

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

    private static DbHelper instance;

    public static synchronized DbHelper get(Context context) {
        if (instance == null) {
            instance = new DbHelper(context.getApplicationContext());
        }
        return instance;
    }

    private DbHelper(@Nullable Context context) {
        super(context, DB_NAME, null, DB_VERSION);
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
