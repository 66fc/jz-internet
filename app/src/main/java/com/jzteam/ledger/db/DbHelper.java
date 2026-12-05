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
    private static final int DB_VERSION = 2;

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
        // v2 只加一列外部单号，老数据必须保留，所以走 ALTER 而不是重建
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + TABLE_BILL + " ADD COLUMN " + COL_EXT_ID + " TEXT");
        }
    }
}
