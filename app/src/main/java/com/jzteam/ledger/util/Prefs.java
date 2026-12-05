package com.jzteam.ledger.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * 轻量设置存储：本地账号、当前登录态、每月预算。
 *
 * 账号不是"输入什么就当什么"：注册时把密码用随机盐做 SHA-256 存哈希，
 * 登录时算一遍比对，SharedPreferences 里永远不会出现明文密码。
 * 这一层独立于界面，后面换成本地数据库或服务端接口时，只要替换这里的实现。
 */
public class Prefs {

    private static final String FILE = "xiaozhangben_prefs";

    /** 当前登录的用户名（仅用户名，不含任何凭据） */
    private static final String KEY_CURRENT_USER = "current_user";
    private static final String KEY_ACCOUNT_PREFIX = "account_";
    private static final String KEY_SALT_SUFFIX = "_salt";
    private static final String KEY_HASH_SUFFIX = "_hash";
    private static final String KEY_BUDGET_PREFIX = "budget_";

    /** 注册 / 登录的结果，交给界面决定提示什么 */
    public enum Result {
        OK,
        USER_EXISTS,
        NO_SUCH_USER,
        WRONG_PASSWORD
    }

    private final SharedPreferences sp;

    public Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------- 账号 ----------------

    private String key(String username, String suffix) {
        return KEY_ACCOUNT_PREFIX + username.trim().toLowerCase(Locale.ROOT) + suffix;
    }

    /** 该用户名是否已注册（本机） */
    public boolean hasAccount(String username) {
        return sp.contains(key(username, KEY_HASH_SUFFIX));
    }

    /**
     * 注册新账号：用户名已存在则拒绝，成功则直接记为已登录。
     */
    public Result register(String username, String password) {
        if (hasAccount(username)) {
            return Result.USER_EXISTS;
        }
        String salt = PasswordUtils.newSalt();
        String hash = PasswordUtils.hash(password, salt);
        sp.edit()
                .putString(key(username, KEY_SALT_SUFFIX), salt)
                .putString(key(username, KEY_HASH_SUFFIX), hash)
                .putString(KEY_CURRENT_USER, username.trim())
                .apply();
        return Result.OK;
    }

    /**
     * 登录：先用账号是否存在区分"没注册"和"密码错"，便于界面给出准确提示。
     */
    public Result login(String username, String password) {
        if (!hasAccount(username)) {
            return Result.NO_SUCH_USER;
        }
        String salt = sp.getString(key(username, KEY_SALT_SUFFIX), null);
        String hash = sp.getString(key(username, KEY_HASH_SUFFIX), null);
        if (!PasswordUtils.matches(password, salt, hash)) {
            return Result.WRONG_PASSWORD;
        }
        sp.edit().putString(KEY_CURRENT_USER, username.trim()).apply();
        return Result.OK;
    }

    public boolean isLoggedIn() {
        String user = getUsername();
        return !user.isEmpty() && hasAccount(user);
    }

    /** 当前登录用户名，未登录返回空串 */
    public String getUsername() {
        return sp.getString(KEY_CURRENT_USER, "");
    }

    /** 退出登录：只清登录态，账号与账单都保留 */
    public void logout() {
        sp.edit().remove(KEY_CURRENT_USER).apply();
    }

    // ---------------- 预算 ----------------

    /** 单位：分，未设置返回 0 */
    public long getBudget(String ym) {
        return sp.getLong(KEY_BUDGET_PREFIX + ym, 0L);
    }

    public void setBudget(String ym, long fen) {
        sp.edit().putLong(KEY_BUDGET_PREFIX + ym, fen).apply();
    }

    // ---------------- 自定义分类 ----------------

    private static final String KEY_CUSTOM_PREFIX = "custom_cat_";

    /** 自定义分类名列表；0 支出，1 收入 */
    public java.util.List<String> getCustomCategories(int type) {
        String raw = sp.getString(KEY_CUSTOM_PREFIX + type, "");
        java.util.List<String> list = new java.util.ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String s : raw.split("\n")) {
            if (!s.trim().isEmpty()) {
                list.add(s.trim());
            }
        }
        return list;
    }

    public void setCustomCategories(int type, java.util.List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String s : names) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        sp.edit().putString(KEY_CUSTOM_PREFIX + type, sb.toString()).apply();
    }

    // ---------------- 外观 ----------------

    private static final String KEY_DARK_MODE = "dark_mode";

    /** 未设置过时跟随系统 */
    public boolean isDarkMode() {
        if (sp.contains(KEY_DARK_MODE)) {
            return sp.getBoolean(KEY_DARK_MODE, false);
        }
        int mode = sp.getInt("system_night", -1);
        if (mode != -1) {
            return mode == 1;
        }
        return false;
    }

    public void setDarkMode(boolean dark) {
        sp.edit().putBoolean(KEY_DARK_MODE, dark).apply();
    }

    /** 记录系统当前是否深色，作为首次进入 App 的默认值 */
    public void cacheSystemNight(boolean night) {
        sp.edit().putInt("system_night", night ? 1 : 0).apply();
    }
}
