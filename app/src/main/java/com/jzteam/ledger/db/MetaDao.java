package com.jzteam.ledger.db;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.util.Prefs;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 分类 / 预算 / 设置的云同步影子表读写。
 *
 * <p>界面读写的仍是 {@link Prefs}，这里只补两件 Prefs 存不了的事：
 * 「这一行最后改是什么时候」（updated_at）和「改了还没推上去」（dirty）。
 * 服务端那套「最后写入优先 + 增量回传」靠的就是这两列。
 *
 * <p>落远端数据时必须绕开 Prefs 的写方法：Prefs 的 setter 会顺手把行标脏，
 * 那样刚拉下来的值下一轮又会被推回去，来回打乒乓。所以这里直接写 SharedPreferences。
 */
public class MetaDao {

    /** 分类行：type 0 支出 / 1 收入；deleted 为墓碑 */
    public static class CategoryRow {
        public int type;
        public String name;
        public long updatedAt;
        public boolean deleted;
    }

    public static class BudgetRow {
        public String ym;
        public long amount;
        public long updatedAt;
    }

    public static class SettingRow {
        public String key;
        public String value;
        public long updatedAt;
    }

    private final DbHelper helper;
    private final Context appContext;

    public MetaDao(Context context) {
        this.appContext = context.getApplicationContext();
        this.helper = DbHelper.get(context);
    }

    private SQLiteDatabase db() {
        return helper.getWritableDatabase();
    }

    private SharedPreferences prefs() {
        return appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE);
    }

    // ---------------- 标记本地改动 ----------------

    /** 单个分类标脏；deleted=true 表示打墓碑（用户把这个自定义分类删了） */
    public void markCategory(int type, String name, boolean deleted) {
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_SC_TYPE, type);
        cv.put(DbHelper.COL_SC_NAME, name.trim());
        cv.put(DbHelper.COL_SC_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_SC_DIRTY, 1);
        cv.put(DbHelper.COL_SC_DELETED, deleted ? 1 : 0);
        db().insertWithOnConflict(DbHelper.TABLE_SYNC_CATEGORY, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * 把「某类型的完整自定义分类列表」同步进影子表。
     *
     * <p>列表是整体覆盖的语义：新增的标脏，消失的打墓碑，没变的不动
     * （不动很重要，否则每次进分类页都会把全部行标脏、白推一遍）。
     */
    public void syncCategoryList(int type, List<String> names) {
        SQLiteDatabase db = db();
        Set<String> keep = new HashSet<>();
        for (String n : names) {
            if (n != null && !n.trim().isEmpty()) {
                keep.add(n.trim());
            }
        }

        List<String> gone = new ArrayList<>();
        Cursor c = db.query(DbHelper.TABLE_SYNC_CATEGORY,
                new String[]{DbHelper.COL_SC_NAME},
                DbHelper.COL_SC_TYPE + "=? AND " + DbHelper.COL_SC_DELETED + "=0",
                new String[]{String.valueOf(type)}, null, null, null);
        try {
            while (c.moveToNext()) {
                String existing = c.getString(0);
                if (existing != null && !keep.contains(existing)) {
                    gone.add(existing);
                }
            }
        } finally {
            c.close();
        }
        for (String name : gone) {
            markCategory(type, name, true);
        }

        for (String name : keep) {
            boolean alive = false;
            Cursor cur = db.query(DbHelper.TABLE_SYNC_CATEGORY,
                    new String[]{DbHelper.COL_SC_DELETED},
                    DbHelper.COL_SC_TYPE + "=? AND " + DbHelper.COL_SC_NAME + "=?",
                    new String[]{String.valueOf(type), name}, null, null, null);
            try {
                alive = cur.moveToFirst() && cur.getInt(0) == 0;
            } finally {
                cur.close();
            }
            if (!alive) {
                markCategory(type, name, false);
            }
        }
    }

    public void markBudget(String ym, long amountFen) {
        if (ym == null || ym.isEmpty()) {
            return;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_SB_YM, ym);
        cv.put(DbHelper.COL_SB_AMOUNT, amountFen);
        cv.put(DbHelper.COL_SB_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_SB_DIRTY, 1);
        db().insertWithOnConflict(DbHelper.TABLE_SYNC_BUDGET, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void markSetting(String key, String value) {
        if (key == null || key.isEmpty()) {
            return;
        }
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_SS_KEY, key);
        cv.put(DbHelper.COL_SS_VALUE, value);
        cv.put(DbHelper.COL_SS_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_SS_DIRTY, 1);
        db().insertWithOnConflict(DbHelper.TABLE_SYNC_SETTING, null, cv,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------------- 读待推送 ----------------

    /** all=true 用于首次同步（since=0）整批推；否则只推脏行 */
    public List<CategoryRow> queryCategories(boolean all) {
        List<CategoryRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_SYNC_CATEGORY, null,
                all ? null : DbHelper.COL_SC_DIRTY + "=1", null, null, null,
                DbHelper.COL_SC_TYPE + " ASC, " + DbHelper.COL_SC_NAME + " ASC");
        try {
            while (c.moveToNext()) {
                CategoryRow r = new CategoryRow();
                r.type = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_SC_TYPE));
                r.name = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_SC_NAME));
                r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_SC_UPDATED_AT));
                r.deleted = c.getInt(c.getColumnIndexOrThrow(DbHelper.COL_SC_DELETED)) != 0;
                list.add(r);
            }
        } finally {
            c.close();
        }
        return list;
    }

    public List<BudgetRow> queryBudgets(boolean all) {
        List<BudgetRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_SYNC_BUDGET, null,
                all ? null : DbHelper.COL_SB_DIRTY + "=1", null, null, null,
                DbHelper.COL_SB_YM + " ASC");
        try {
            while (c.moveToNext()) {
                BudgetRow r = new BudgetRow();
                r.ym = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_SB_YM));
                r.amount = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_SB_AMOUNT));
                r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_SB_UPDATED_AT));
                list.add(r);
            }
        } finally {
            c.close();
        }
        return list;
    }

    public List<SettingRow> querySettings(boolean all) {
        List<SettingRow> list = new ArrayList<>();
        Cursor c = db().query(DbHelper.TABLE_SYNC_SETTING, null,
                all ? null : DbHelper.COL_SS_DIRTY + "=1", null, null, null,
                DbHelper.COL_SS_KEY + " ASC");
        try {
            while (c.moveToNext()) {
                SettingRow r = new SettingRow();
                r.key = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_SS_KEY));
                r.value = c.getString(c.getColumnIndexOrThrow(DbHelper.COL_SS_VALUE));
                r.updatedAt = c.getLong(c.getColumnIndexOrThrow(DbHelper.COL_SS_UPDATED_AT));
                list.add(r);
            }
        } finally {
            c.close();
        }
        return list;
    }

    // ---------------- 落远端数据 ----------------

    /** 返回真正改动的行数；>0 说明自定义分类变了，调用方需要 Category.refresh */
    public int applyRemoteCategories(List<CategoryRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        int applied = 0;
        for (CategoryRow r : remote) {
            if (r == null || r.name == null || r.name.trim().isEmpty()) {
                continue;
            }
            String name = r.name.trim();
            long local = localUpdatedAt(db, DbHelper.TABLE_SYNC_CATEGORY,
                    new String[]{DbHelper.COL_SC_TYPE, DbHelper.COL_SC_NAME},
                    new String[]{String.valueOf(r.type), name}, DbHelper.COL_SC_UPDATED_AT);
            if (local > r.updatedAt) {
                // 本地这一行更新：留着脏标，等下一轮推上去
                continue;
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_SC_TYPE, r.type);
            cv.put(DbHelper.COL_SC_NAME, name);
            cv.put(DbHelper.COL_SC_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_SC_DIRTY, 0);
            cv.put(DbHelper.COL_SC_DELETED, r.deleted ? 1 : 0);
            db.insertWithOnConflict(DbHelper.TABLE_SYNC_CATEGORY, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            applied++;
        }
        if (applied > 0) {
            writeCustomCategoriesToPrefs(db);
        }
        return applied;
    }

    public int applyRemoteBudgets(List<BudgetRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        SharedPreferences sp = prefs();
        int applied = 0;
        for (BudgetRow r : remote) {
            if (r == null || r.ym == null || r.ym.isEmpty()) {
                continue;
            }
            long local = localUpdatedAt(db, DbHelper.TABLE_SYNC_BUDGET,
                    new String[]{DbHelper.COL_SB_YM}, new String[]{r.ym},
                    DbHelper.COL_SB_UPDATED_AT);
            if (local > r.updatedAt) {
                continue;
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_SB_YM, r.ym);
            cv.put(DbHelper.COL_SB_AMOUNT, r.amount);
            cv.put(DbHelper.COL_SB_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_SB_DIRTY, 0);
            db.insertWithOnConflict(DbHelper.TABLE_SYNC_BUDGET, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            // 直接写 SharedPreferences，不走 Prefs.setBudget（那会把行重新标脏）
            sp.edit().putLong(Prefs.KEY_BUDGET_PREFIX + r.ym, r.amount).apply();
            applied++;
        }
        return applied;
    }

    public int applyRemoteSettings(List<SettingRow> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = db();
        SharedPreferences sp = prefs();
        int applied = 0;
        for (SettingRow r : remote) {
            if (r == null || r.key == null || r.key.isEmpty()) {
                continue;
            }
            long local = localUpdatedAt(db, DbHelper.TABLE_SYNC_SETTING,
                    new String[]{DbHelper.COL_SS_KEY}, new String[]{r.key},
                    DbHelper.COL_SS_UPDATED_AT);
            if (local > r.updatedAt) {
                continue;
            }
            ContentValues cv = new ContentValues();
            cv.put(DbHelper.COL_SS_KEY, r.key);
            cv.put(DbHelper.COL_SS_VALUE, r.value);
            cv.put(DbHelper.COL_SS_UPDATED_AT, r.updatedAt);
            cv.put(DbHelper.COL_SS_DIRTY, 0);
            db.insertWithOnConflict(DbHelper.TABLE_SYNC_SETTING, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
            Prefs.writeSettingRaw(sp, r.key, r.value);
            applied++;
        }
        return applied;
    }

    /** 推成功后清脏标：只清同步开始前改的行，同步期间新改的留着等下一轮 */
    public int clearDirtyBefore(long beforeSync) {
        SQLiteDatabase db = db();
        return clearDirty(db, DbHelper.TABLE_SYNC_CATEGORY, DbHelper.COL_SC_DIRTY,
                DbHelper.COL_SC_UPDATED_AT, beforeSync)
                + clearDirty(db, DbHelper.TABLE_SYNC_BUDGET, DbHelper.COL_SB_DIRTY,
                DbHelper.COL_SB_UPDATED_AT, beforeSync)
                + clearDirty(db, DbHelper.TABLE_SYNC_SETTING, DbHelper.COL_SS_DIRTY,
                DbHelper.COL_SS_UPDATED_AT, beforeSync);
    }

    private int clearDirty(SQLiteDatabase db, String table, String dirtyCol,
                           String updatedCol, long beforeSync) {
        android.database.sqlite.SQLiteStatement st = db.compileStatement(
                "UPDATE " + table + " SET " + dirtyCol + "=0 WHERE "
                        + dirtyCol + "=1 AND " + updatedCol + "<=?");
        try {
            st.bindLong(1, beforeSync);
            return st.executeUpdateDelete();
        } finally {
            st.close();
        }
    }

    // ---------------- 内部 ----------------

    /**
     * 把影子表里「未删除」的分类写回 Prefs，保持界面读到的和云端一致。
     *
     * 顺序按用户原来的顺序保留，只把新同步来的分类追加在后面——
     * 直接按名字排序会把用户自己排好的分类打乱。
     */
    private void writeCustomCategoriesToPrefs(SQLiteDatabase db) {
        SharedPreferences sp = prefs();
        SharedPreferences.Editor editor = sp.edit();
        for (int type = 0; type <= 1; type++) {
            Set<String> alive = new HashSet<>();
            Cursor c = db.query(DbHelper.TABLE_SYNC_CATEGORY,
                    new String[]{DbHelper.COL_SC_NAME},
                    DbHelper.COL_SC_TYPE + "=? AND " + DbHelper.COL_SC_DELETED + "=0",
                    new String[]{String.valueOf(type)}, null, null,
                    DbHelper.COL_SC_NAME + " ASC");
            try {
                while (c.moveToNext()) {
                    String name = c.getString(0);
                    if (name != null && !name.trim().isEmpty()
                            && Prefs.checkCategoryName(name) == null) {
                        alive.add(name.trim());
                    }
                }
            } finally {
                c.close();
            }

            List<String> ordered = new ArrayList<>();
            String current = sp.getString(Prefs.KEY_CUSTOM_PREFIX + type, "");
            if (current != null && !current.isEmpty()) {
                for (String name : current.split("\n")) {
                    String trimmed = name.trim();
                    if (!trimmed.isEmpty() && alive.contains(trimmed) && !ordered.contains(trimmed)) {
                        ordered.add(trimmed);
                        alive.remove(trimmed);
                    }
                }
            }
            // 剩下的是这台设备没有、别的设备新增的：按名字排序追加在后面
            List<String> rest = new ArrayList<>(alive);
            java.util.Collections.sort(rest);
            ordered.addAll(rest);

            StringBuilder sb = new StringBuilder();
            for (String name : ordered) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(name);
            }
            editor.putString(Prefs.KEY_CUSTOM_PREFIX + type, sb.toString());
        }
        editor.apply();
    }

    private long localUpdatedAt(SQLiteDatabase db, String table, String[] keyCols,
                                String[] keyVals, String valueCol) {
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < keyCols.length; i++) {
            if (i > 0) {
                where.append(" AND ");
            }
            where.append(keyCols[i]).append("=?");
        }
        Cursor c = db.query(table, new String[]{valueCol}, where.toString(), keyVals,
                null, null, null);
        try {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        } finally {
            c.close();
        }
    }
}
