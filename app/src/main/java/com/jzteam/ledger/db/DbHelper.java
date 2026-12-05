package com.jzteam.ledger.db;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

/**
 * 数据库帮助类：只负责建表和版本升级，SQL 一眼可见，便于答辩讲解。
 */
public class DbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "xiaozhangben.db";
    private static final int DB_VERSION = 1;

    public static final String TABLE_BILL = "bill";
    public static final String COL_ID = "id";
    public static final String COL_TYPE = "type";
    public static final String COL_CATEGORY = "category";
    public static final String COL_AMOUNT = "amount";
    public static final String COL_DATE = "date";
    public static final String COL_NOTE = "note";
    public static final String COL_CREATED_AT = "created_at";

    private static final String SQL_CREATE_BILL =
            "CREATE TABLE " + TABLE_BILL + " (" +
                    COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    COL_TYPE + " INTEGER NOT NULL, " +
                    COL_CATEGORY + " TEXT NOT NULL, " +
                    COL_AMOUNT + " INTEGER NOT NULL, " +
                    COL_DATE + " TEXT NOT NULL, " +
                    COL_NOTE + " TEXT, " +
                    COL_CREATED_AT + " INTEGER NOT NULL)";

    private static final String SQL_CREATE_INDEX =
            "CREATE INDEX idx_bill_date ON " + TABLE_BILL + "(" + COL_DATE + ")";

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
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 逐版本迁移，绝不清库。
        // 原实现是 DROP TABLE + onCreate：任何一次 DB_VERSION 提升都会把用户账单清空，
        // 到 v2 时就是线上事故。以后加字段/索引请在这里按 oldVersion 累加，例如：
        //   if (oldVersion < 2) db.execSQL("ALTER TABLE bill ADD COLUMN user TEXT");
        // 目前只有 v1，没有需要迁移的步骤。
    }
}
