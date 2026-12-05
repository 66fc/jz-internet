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
 * v3 补 ext_id 列（账单导入去重用的外部交易单号）。
 */
public class DbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "xiaozhangben.db";
    private static final int DB_VERSION = 3;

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

    private static final String SQL_CREATE_BILL =
            "CREATE TABLE " + TABLE_BILL + " (" +
                    COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    COL_TYPE + " INTEGER NOT NULL, " +
                    COL_CATEGORY + " TEXT NOT NULL, " +
                    COL_AMOUNT + " INTEGER NOT NULL, " +
                    COL_DATE + " TEXT NOT NULL, " +
                    COL_NOTE + " TEXT, " +
                    COL_CREATED_AT + " INTEGER NOT NULL, " +
                    COL_EXT_ID + " TEXT)";

    private static final String SQL_CREATE_INDEX =
            "CREATE INDEX idx_bill_date ON " + TABLE_BILL + "(" + COL_DATE + ")";

    /** 月+类型是最高频的查询条件（首页汇总、列表、统计都按它过滤），建复合索引 */
    private static final String SQL_CREATE_INDEX_DATE_TYPE =
            "CREATE INDEX IF NOT EXISTS idx_bill_date_type ON " + TABLE_BILL
                    + "(" + COL_DATE + ", " + COL_TYPE + ")";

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

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(SQL_CREATE_BILL);
        db.execSQL(SQL_CREATE_INDEX);
        db.execSQL(SQL_CREATE_INDEX_DATE_TYPE);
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
