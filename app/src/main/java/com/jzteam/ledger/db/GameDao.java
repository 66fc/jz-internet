package com.jzteam.ledger.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 游戏化三张表的本地读写：打卡日 / 徽章 / 挑战。
 *
 * <p>这三张表是权威数据源（不是影子表）：打卡、徽章都是「行为记录」，
 * 存进键值对里既没法按业务键合并，也没法防「删账单导致打卡消失」这类问题。
 *
 * <p>同步策略与账单一致：dirty 标记本地改动，updated_at 参与「最后写入优先」，
 * 推成功后清脏标。徽章额外保证「只升不降」：已达成过就不再改。
 */
public class GameDao {

    public static class StreakRow {
        public String date;
        public long updatedAt;
    }

    public static class BadgeRow {
        public String code;
        public long achievedAt;
        public long updatedAt;
    }

    public static class ChallengeRow {
        public String uuid;
        public String code;
        public String title;
        public long target;
        public long progress;
        public int status;
        public long createdAt;
        public long updatedAt;
        public boolean deleted;
    }

    /** 挑战状态 */
    public static final int CHALLENGE_ACTIVE = 0;
    public static final int CHALLENGE_DONE = 1;
    public static final int CHALLENGE_GIVEN_UP = 2;

    /** 成长阶段徽章 code：达成第 n 阶段写 stage_n（n=2..4） */
    public static String stageBadgeCode(int stage) {
        return "stage_" + stage;
    }

    private static final String DATE_PATTERN = "yyyy-MM-dd";

    private final DbHelper helper;

    public GameDao(Context context) {
        this.helper = DbHelper.get(context);
    }

    private SQLiteDatabase db() {
        return helper.getWritableDatabase();
    }

    // ---------------- 打卡 ----------------

    /**
     * 打卡：某天记过账就落一行，重复调用不重复插入。
     *
     * @return 这次是否真的新增了打卡
     */
    public boolean checkIn(String date) {
        if (date == null || date.isEmpty()) {
            return false;
        }
        SQLiteDatabase db = db();
        if (isCheckedIn(date)) {
            return false;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_SD_DATE, date);
        cv.put(DbHelper.COL_SD_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_SD_DIRTY, 1);
        db.insertWithOnConflict(DbHelper.TABLE_STREAK_DAY, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
        return true;
    }

    public boolean isCheckedIn(String date) {
        Cursor c = db().query(DbHelper.TABLE_STREAK_DAY,
                new String[]{DbHelper.COL_SD_DATE},
                DbHelper.COL_SD_DATE + "=?", new String[]{date}, null, null, null);
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    /** 所有打卡日，升序 */
    public List<String> allStreakDates() {
        List<String> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_STREAK_DAY,
                new String[]{DbHelper.COL_SD_DATE}, null, null, null, null,
                DbHelper.COL_SD_DATE + " ASC");
        try {
            while (c.moveToNext()) {
                list.add(c.getString(0));
            }
        } finally {
            c.close();
        }
        return list;
    }

    /**
     * 连续打卡天数：从 today 往前数，一天断掉就停。
     *
     * <p>用 Calendar 逐日回退，不碰 java.time（minSdk 21 没有）。
     */
    public int currentStreak(String today) {
        if (today == null || today.isEmpty()) {
            return 0;
        }
        Set<String> dates = new HashSet<>(allStreakDates());
        if (dates.isEmpty()) {
            return 0;
        }
        SimpleDateFormat fmt = new SimpleDateFormat(DATE_PATTERN, Locale.CHINA);
        Calendar cal = Calendar.getInstance();
        try {
            cal.setTime(fmt.parse(today));
        } catch (Exception e) {
            return 0;
        }
        int streak = 0;
        while (dates.contains(fmt.format(cal.getTime()))) {
            streak++;
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        return streak;
    }

    // ---------------- 徽章 / 成长阶段 ----------------

    /**
     * 授予徽章；已有则不重复写。
     *
     * @return 这次是否真的新达成
     */
    public boolean awardBadge(String code, long achievedAt) {
        if (code == null || code.isEmpty()) {
            return false;
        }
        if (hasBadge(code)) {
            return false;
        }
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_BG_CODE, code);
        cv.put(DbHelper.COL_BG_ACHIEVED_AT, achievedAt > 0 ? achievedAt : now);
        cv.put(DbHelper.COL_BG_UPDATED_AT, now);
        cv.put(DbHelper.COL_BG_DIRTY, 1);
        db().insertWithOnConflict(DbHelper.TABLE_BADGE, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
        return true;
    }

    public boolean hasBadge(String code) {
        Cursor c = db().query(DbHelper.TABLE_BADGE,
                new String[]{DbHelper.COL_BG_CODE},
                DbHelper.COL_BG_CODE + "=?", new String[]{code}, null, null, null);
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    /** 当前成长阶段：1 萌芽（默认）~ 4 结果，只升不降 */
    public int stage() {
        int stage = 1;
        for (int n = 2; n <= 4; n++) {
            if (hasBadge(stageBadgeCode(n))) {
                stage = n;
            }
        }
        return stage;
    }

    // ---------------- 挑战 ----------------

    /** 新建或更新挑战；uuid 传空则自动生成。返回 uuid */
    public String saveChallenge(String uuid, String code, String title, long target) {
        String id = (uuid == null || uuid.isEmpty()) ? UUID.randomUUID().toString() : uuid;
        long now = System.currentTimeMillis();
        SQLiteDatabase db = db();
        long createdAt = now;
        Cursor c = db.query(DbHelper.TABLE_CHALLENGE,
                new String[]{DbHelper.COL_CH_CREATED_AT},
                DbHelper.COL_CH_UUID + "=?", new String[]{id}, null, null, null);
        try {
            if (c.moveToFirst()) {
                createdAt = c.getLong(0);
            }
        } finally {
            c.close();
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_CH_UUID, id);
        cv.put(DbHelper.COL_CH_CODE, code == null ? "" : code);
        cv.put(DbHelper.COL_CH_TITLE, title);
        cv.put(DbHelper.COL_CH_TARGET, target);
        cv.put(DbHelper.COL_CH_CREATED_AT, createdAt);
        cv.put(DbHelper.COL_CH_UPDATED_AT, now);
        cv.put(DbHelper.COL_CH_DIRTY, 1);
        cv.put(DbHelper.COL_CH_DELETED, 0);
        db.insertWithOnConflict(DbHelper.TABLE_CHALLENGE, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
        return id;
    }

    public int updateProgress(String uuid, long progress, int status) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_CH_PROGRESS, progress);
        cv.put(DbHelper.COL_CH_STATUS, status);
        cv.put(DbHelper.COL_CH_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_CH_DIRTY, 1);
        return db().update(DbHelper.TABLE_CHALLENGE, cv,
                DbHelper.COL_CH_UUID + "=?", new String[]{uuid});
    }

    /** 删除挑战：打墓碑而不是物理删，防止另一台设备把它推回来 */
    public int removeChallenge(String uuid) {
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_CH_DELETED, 1);
        cv.put(DbHelper.COL_CH_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_CH_DIRTY, 1);
        return db().update(DbHelper.TABLE_CHALLENGE, cv,
                DbHelper.COL_CH_UUID + "=?", new String[]{uuid});
    }

    /** 未删除的挑战，界面用 */
    public List<ChallengeRow> queryActiveChallenges() {
        List<ChallengeRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_CHALLENGE, null,
                DbHelper.COL_CH_DELETED + "=0", null, null, null,
                DbHelper.COL_CH_CREATED_AT + " ASC");
        try {
            while (c.moveToNext()) {
                list.add(readChallenge(c));
            }
        } finally {
            c.close();
        }
        return list;
    }

    // ---------------- 同步：读待推送 ----------------

    public List<StreakRow> queryStreakDays(boolean all) {
        List<StreakRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_STREAK_DAY, null,
                all ? null : DbHelper.COL_SD_DIRTY + "=1", null, null, null,
                DbHelper.COL_SD_DATE + " ASC");
        try {
            while (c.moveToNext()) {
                StreakRow r = new StreakRow();
                r.date = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_SD_DATE));
                r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_SD_UPDATED_AT));
                list.add(r);
            }
        } finally {
            c.close();
        }
        return list;
    }

    public List<BadgeRow> queryBadges(boolean all) {
        List<BadgeRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_BADGE, null,
                all ? null : DbHelper.COL_BG_DIRTY + "=1", null, null, null,
                DbHelper.COL_BG_CODE + " ASC");
        try {
            while (c.moveToNext()) {
                BadgeRow r = new BadgeRow();
                r.code = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_BG_CODE));
                r.achievedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_BG_ACHIEVED_AT));
                r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_BG_UPDATED_AT));
                list.add(r);
            }
        } finally {
            c.close();
        }
        return list;
    }

    /** 同步用：含墓碑行，墓碑也要推上去 */
    public List<ChallengeRow> queryChallenges(boolean all) {
        List<ChallengeRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_CHALLENGE, null,
                all ? null : DbHelper.COL_CH_DIRTY + "=1", null, null, null,
                DbHelper.COL_CH_UUID + " ASC");
        try {
            while (c.moveToNext()) {
                list.add(readChallenge(c));
            }
        } finally {
            c.close();
        }
        return list;
    }

    // ---------------- 同步：落远端 ----------------

    public int applyRemoteStreakDays(List<StreakRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        int applied = 0;
        for (StreakRow r : remote) {
            if (r == null || r.date == null || r.date.isEmpty()) {
                continue;
            }
            long local = localUpdatedAt(db, DbHelper.TABLE_STREAK_DAY,
                    DbHelper.COL_SD_DATE, r.date, DbHelper.COL_SD_UPDATED_AT);
            if (local > r.updatedAt) {
                continue;
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_SD_DATE, r.date);
            cv.put(DbHelper.COL_SD_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_SD_DIRTY, 0);
            db.insertWithOnConflict(DbHelper.TABLE_STREAK_DAY, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            applied++;
        }
        return applied;
    }

    public int applyRemoteBadges(List<BadgeRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        int applied = 0;
        for (BadgeRow r : remote) {
            if (r == null || r.code == null || r.code.isEmpty()) {
                continue;
            }
            long local = localUpdatedAt(db, DbHelper.TABLE_BADGE,
                    DbHelper.COL_BG_CODE, r.code, DbHelper.COL_BG_UPDATED_AT);
            if (local > r.updatedAt) {
                continue;
            }
            // 达成时间取最早：两台设备各自达成时，谁先达成谁说了算
            long achievedAt = r.achievedAt > 0 ? r.achievedAt : System.currentTimeMillis();
            if (local >= 0) {
                Cursor c = db.query(DbHelper.TABLE_BADGE,
                        new String[]{DbHelper.COL_BG_ACHIEVED_AT},
                        DbHelper.COL_BG_CODE + "=?", new String[]{r.code},
                        null, null, null);
                try {
                    if (c.moveToFirst()) {
                        long current = c.getLong(0);
                        if (current > 0) {
                            achievedAt = Math.min(current, achievedAt);
                        }
                    }
                } finally {
                    c.close();
                }
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_BG_CODE, r.code);
            cv.put(DbHelper.COL_BG_ACHIEVED_AT, achievedAt);
            cv.put(DbHelper.COL_BG_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_BG_DIRTY, 0);
            db.insertWithOnConflict(DbHelper.TABLE_BADGE, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            applied++;
        }
        return applied;
    }

    public int applyRemoteChallenges(List<ChallengeRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        int applied = 0;
        for (ChallengeRow r : remote) {
            if (r == null || r.uuid == null || r.uuid.isEmpty()) {
                continue;
            }
            long local = localUpdatedAt(db, DbHelper.TABLE_CHALLENGE,
                    DbHelper.COL_CH_UUID, r.uuid, DbHelper.COL_CH_UPDATED_AT);
            if (local > r.updatedAt) {
                continue;
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_CH_UUID, r.uuid);
            cv.put(DbHelper.COL_CH_CODE, r.code == null ? "" : r.code);
            cv.put(DbHelper.COL_CH_TITLE, r.title);
            cv.put(DbHelper.COL_CH_TARGET, r.target);
            cv.put(DbHelper.COL_CH_PROGRESS, r.progress);
            cv.put(DbHelper.COL_CH_STATUS, r.status);
            cv.put(DbHelper.COL_CH_CREATED_AT, r.createdAt > 0 ? r.createdAt : r.updatedAt);
            cv.put(DbHelper.COL_CH_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_CH_DIRTY, 0);
            cv.put(DbHelper.COL_CH_DELETED, r.deleted ? 1 : 0);
            db.insertWithOnConflict(DbHelper.TABLE_CHALLENGE, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            applied++;
        }
        return applied;
    }

    public int clearDirtyBefore(long beforeSync) {
        SQLiteDatabase db = db();
        return clearDirty(db, DbHelper.TABLE_STREAK_DAY, DbHelper.COL_SD_DIRTY,
                DbHelper.COL_SD_UPDATED_AT, beforeSync)
                + clearDirty(db, DbHelper.TABLE_BADGE, DbHelper.COL_BG_DIRTY,
                DbHelper.COL_BG_UPDATED_AT, beforeSync)
                + clearDirty(db, DbHelper.TABLE_CHALLENGE, DbHelper.COL_CH_DIRTY,
                DbHelper.COL_CH_UPDATED_AT, beforeSync);
    }

    // ---------------- 内部 ----------------

    private int clearDirty(SQLiteDatabase db, String table, String dirtyCol,
                           String updatedCol, long beforeSync) {
        SQLiteStatement st = db.compileStatement("UPDATE " + table + " SET "
                + dirtyCol + "=0 WHERE " + dirtyCol + "=1 AND " + updatedCol + "<=?");
        try {
            st.bindLong(1, beforeSync);
            return st.executeUpdateDelete();
        } finally {
            st.close();
        }
    }

    private long localUpdatedAt(SQLiteDatabase db, String table, String keyCol,
                                String keyVal, String valueCol) {
        Cursor c = db.query(table, new String[]{valueCol}, keyCol + "=?",
                new String[]{keyVal}, null, null, null);
        try {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        } finally {
            c.close();
        }
    }

    private ChallengeRow readChallenge(Cursor c) {
        ChallengeRow r = new ChallengeRow();
        r.uuid = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_CH_UUID));
        r.code = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_CH_CODE));
        r.title = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_CH_TITLE));
        r.target = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_CH_TARGET));
        r.progress = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_CH_PROGRESS));
        r.status = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_CH_STATUS));
        r.createdAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_CH_CREATED_AT));
        r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_CH_UPDATED_AT));
        r.deleted = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_CH_DELETED)) != 0;
        return r;
    }
}
