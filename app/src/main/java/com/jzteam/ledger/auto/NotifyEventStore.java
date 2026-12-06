package com.jzteam.ledger.auto;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.db.DbHelper;

/**
 * 通知事件的持久化（notify_event 表）。
 * <p>
 * 这张表存在的意义：把「通知」和「交易」分开记。
 * 通知可能重复、可能解析失败、可能一笔交易收到多条——只有先留痕，才能事后回答
 * 「这笔账是哪条通知来的」「那条通知为什么没生成账」。
 */
public class NotifyEventStore {

    private final DbHelper helper;

    public NotifyEventStore(Context context) {
        this.helper = DbHelper.get(context);
    }

    /** 事件快照，界面展示用 */
    public static class Event {
        public long id;
        public String pkg;
        public String title;
        public String text;
        public long amountFen;
        public int kind;
        public int confidence;
        public long receivedAt;
        public int state;
        public String reason;
        public String billUuid;
    }

    /**
     * 插入一条事件。
     *
     * @return 新行 id；若是重复通知（同 key + 同内容指纹）返回 -1
     */
    public long insert(String pkg, String notifKey, String finger, String title, String text,
                       long amountFen, int kind, int confidence, long receivedAt, long txnTime,
                       int state, String reason, String billUuid) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_NE_PKG, pkg);
        cv.put(DbHelper.COL_NE_KEY, notifKey);
        cv.put(DbHelper.COL_NE_FINGER, finger);
        cv.put(DbHelper.COL_NE_TITLE, title);
        cv.put(DbHelper.COL_NE_TEXT, text);
        cv.put(DbHelper.COL_NE_AMOUNT, amountFen);
        cv.put(DbHelper.COL_NE_KIND, kind);
        cv.put(DbHelper.COL_NE_CONFIDENCE, confidence);
        cv.put(DbHelper.COL_NE_RECEIVED_AT, receivedAt);
        cv.put(DbHelper.COL_NE_TXN_TIME, txnTime);
        cv.put(DbHelper.COL_NE_STATE, state);
        cv.put(DbHelper.COL_NE_REASON, reason);
        cv.put(DbHelper.COL_NE_BILL_UUID, billUuid);
        // 唯一索引 (notif_key, finger) 兜底：系统重发同一条通知时这里直接返回 -1，
        // 不依赖进程内变量，服务被杀重启后同样有效
        return helper.getWritableDatabase().insertWithOnConflict(DbHelper.TABLE_NOTIFY_EVENT,
                null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    /**
     * 解析成功后把金额/性质/置信度回填到事件行。
     * <p>
     * 事件行是先插入（为了留痕）再解析的，所以插入时这些字段都是 0。
     * 不回填的话，「同一个 key 的金额有没有变」就永远判断不了。
     */
    public int updateParsed(long id, long amountFen, int kind, int confidence, long txnTime) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_NE_AMOUNT, amountFen);
        cv.put(DbHelper.COL_NE_KIND, kind);
        cv.put(DbHelper.COL_NE_CONFIDENCE, confidence);
        cv.put(DbHelper.COL_NE_TXN_TIME, txnTime);
        return helper.getWritableDatabase().update(DbHelper.TABLE_NOTIFY_EVENT, cv,
                DbHelper.COL_NE_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** 事件处理完成后回填结果 */
    public int finish(long id, int state, String billUuid, String reason) {        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_NE_STATE, state);
        if (billUuid != null) {
            cv.put(DbHelper.COL_NE_BILL_UUID, billUuid);
        }
        if (reason != null) {
            cv.put(DbHelper.COL_NE_REASON, reason);
        }
        return helper.getWritableDatabase().update(DbHelper.TABLE_NOTIFY_EVENT, cv,
                DbHelper.COL_NE_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** 最近一次收到该来源的通知时间（状态卡「最近一次收到支付通知」） */
    public long lastReceivedAt(String pkg) {
        SQLiteDatabase db = helper.getReadableDatabase();
        String where = pkg == null ? null : DbHelper.COL_NE_PKG + "=?";
        String[] args = pkg == null ? null : new String[]{pkg};
        try (Cursor c = db.rawQuery("SELECT MAX(" + DbHelper.COL_NE_RECEIVED_AT + ") FROM "
                + DbHelper.TABLE_NOTIFY_EVENT + (where == null ? "" : " WHERE " + where), args)) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    /** 最近一条解析失败的事件，返回给状态页展示「为什么没记上」 */
    public Event latestFailed() {
        return queryLatest(DbHelper.COL_NE_STATE + "=" + DbHelper.NE_STATE_FAILED);
    }

    /**
     * 同一个通知 key 最近的一条事件。
     * <p>
     * 用途：系统对「同一条通知」的更新（内容变长、加了时间）会保持 key 不变，
     * 这时不能再生成一笔账——用 key 找到上一次生成的意愿账单直接复用。
     * 两笔不同的支付 key 不同，不会被这条规则误合并。
     */
    public Event latestByKey(String notifKey) {
        if (notifKey == null || notifKey.isEmpty()) {
            return null;
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_NOTIFY_EVENT, null,
                DbHelper.COL_NE_KEY + "=?", new String[]{notifKey}, null, null,
                DbHelper.COL_NE_RECEIVED_AT + " DESC", "1")) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** 最近一条成功入账的事件 */
    public Event latestPosted() {
        return queryLatest(DbHelper.COL_NE_STATE + "=" + DbHelper.NE_STATE_POSTED);
    }

    public int countFailed() {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + DbHelper.TABLE_NOTIFY_EVENT
                + " WHERE " + DbHelper.COL_NE_STATE + "=" + DbHelper.NE_STATE_FAILED, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private Event queryLatest(String where) {
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_NOTIFY_EVENT, null, where, null, null, null,
                DbHelper.COL_NE_RECEIVED_AT + " DESC", "1")) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    private Event read(Cursor c) {
        Event e = new Event();
        e.id = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_NE_ID));
        e.pkg = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NE_PKG));
        e.title = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NE_TITLE));
        e.text = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NE_TEXT));
        e.amountFen = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_NE_AMOUNT));
        e.kind = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_NE_KIND));
        e.confidence = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_NE_CONFIDENCE));
        e.receivedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_NE_RECEIVED_AT));
        e.state = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_NE_STATE));
        e.reason = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NE_REASON));
        e.billUuid = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_NE_BILL_UUID));
        return e;
    }
}
