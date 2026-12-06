package com.jzteam.ledger.auto;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.DbHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 商户分类规则库（merchant_rule 表）。
 * <p>
 * 两层匹配：
 * <ol>
 *   <li>精确商户：归一化后完全相等；</li>
 *   <li>商户别名：一方包含另一方（如「美团外卖」↔「美团」），长度至少 2 个字。</li>
 * </ol>
 * 只有在用户明确同意「存为长期规则」时才写入——单次手工改分类不应自动推广到所有相似商户，
 * 否则一次误操作会污染整个分类体系。
 */
public class MerchantRules {

    /** 别名匹配要求的最短公共长度，太短（如「店」）会误伤一片 */
    private static final int ALIAS_MIN_LEN = 2;

    private final DbHelper helper;

    public MerchantRules(Context context) {
        this.helper = DbHelper.get(context);
    }

    /** 归一化：去空白、统一小写，避免「星巴克 」「STARBUCKS」命中不到同一条规则 */
    public static String normalize(String merchant) {
        if (merchant == null) {
            return null;
        }
        String s = merchant.replaceAll("\\s+", "").trim().toLowerCase(Locale.ROOT);
        return s.isEmpty() ? null : s;
    }

    /** 精确命中返回分类，未命中返回 null */
    public String exact(int type, String merchant) {
        String key = normalize(merchant);
        if (key == null) {
            return null;
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_MERCHANT_RULE,
                new String[]{DbHelper.COL_MR_CATEGORY},
                DbHelper.COL_MR_MERCHANT + "=? AND " + DbHelper.COL_MR_TYPE + "=?",
                new String[]{key, String.valueOf(type)}, null, null, null)) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** 别名命中（包含关系），未命中返回 null */
    public String alias(int type, String merchant) {
        String key = normalize(merchant);
        if (key == null || key.length() < ALIAS_MIN_LEN) {
            return null;
        }
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor c = db.query(DbHelper.TABLE_MERCHANT_RULE,
                new String[]{DbHelper.COL_MR_MERCHANT, DbHelper.COL_MR_CATEGORY},
                DbHelper.COL_MR_TYPE + "=?", new String[]{String.valueOf(type)},
                null, null, DbHelper.COL_MR_HITS + " DESC")) {
            while (c.moveToNext()) {
                String ruleKey = c.getString(0);
                if (ruleKey == null || ruleKey.length() < ALIAS_MIN_LEN) {
                    continue;
                }
                if (key.contains(ruleKey) || ruleKey.contains(key)) {
                    return c.getString(1);
                }
            }
        }
        return null;
    }

    /** 完整匹配链：精确 > 别名 */
    public String lookup(int type, String merchant) {
        String category = exact(type, merchant);
        if (category != null) {
            hit(merchant);
            return category;
        }
        category = alias(type, merchant);
        if (category != null) {
            hit(merchant);
        }
        return category;
    }

    /** 写入/更新一条长期规则；同一商户重复保存时覆盖分类并累加命中次数 */
    public void remember(String merchant, int type, String category) {
        String key = normalize(merchant);
        if (key == null || category == null || category.isEmpty()) {
            return;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(DbHelper.COL_MR_MERCHANT, key);
        cv.put(DbHelper.COL_MR_CATEGORY, category);
        cv.put(DbHelper.COL_MR_TYPE, type);
        cv.put(DbHelper.COL_MR_UPDATED_AT, System.currentTimeMillis());
        // 已存在则覆盖分类，hits 由下面的 SQL 自增，避免「读-改-写」丢掉并发计数
        int updated = db.update(DbHelper.TABLE_MERCHANT_RULE, cv,
                DbHelper.COL_MR_MERCHANT + "=?", new String[]{key});
        if (updated == 0) {
            cv.put(DbHelper.COL_MR_HITS, 1);
            db.insertWithOnConflict(DbHelper.TABLE_MERCHANT_RULE, null, cv,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } else {
            db.execSQL("UPDATE " + DbHelper.TABLE_MERCHANT_RULE + " SET " + DbHelper.COL_MR_HITS
                    + "=" + DbHelper.COL_MR_HITS + "+1 WHERE " + DbHelper.COL_MR_MERCHANT + "=?",
                    new Object[]{key});
        }
    }

    private void hit(String merchant) {
        String key = normalize(merchant);
        if (key == null) {
            return;
        }
        try {
            helper.getWritableDatabase().execSQL("UPDATE " + DbHelper.TABLE_MERCHANT_RULE
                            + " SET " + DbHelper.COL_MR_HITS + "=" + DbHelper.COL_MR_HITS + "+1"
                            + " WHERE " + DbHelper.COL_MR_MERCHANT + "=?",
                    new Object[]{key});
        } catch (RuntimeException ignored) {
            // 计数失败不影响记账，忽略
        }
    }

    /** 全部规则，设置页展示用 */
    public List<String> all() {
        SQLiteDatabase db = helper.getReadableDatabase();
        List<String> list = new ArrayList<>();
        try (Cursor c = db.query(DbHelper.TABLE_MERCHANT_RULE,
                new String[]{DbHelper.COL_MR_MERCHANT, DbHelper.COL_MR_CATEGORY, DbHelper.COL_MR_TYPE},
                null, null, null, null, DbHelper.COL_MR_HITS + " DESC")) {
            while (c.moveToNext()) {
                int type = c.getInt(2);
                list.add(c.getString(0) + " → " + c.getString(1)
                        + (type == Bill.TYPE_INCOME ? "（收入）" : "（支出）"));
            }
        }
        return list;
    }
}
