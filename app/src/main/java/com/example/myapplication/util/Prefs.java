package com.example.myapplication.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 轻量设置存储：登录信息、每月预算。
 * 预算按月份分开存（key = budget_2026-12），切月份自动切换。
 */
public class Prefs {

    private static final String FILE = "xiaozhangben_prefs";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_LOGGED_IN = "logged_in";
    private static final String KEY_BUDGET_PREFIX = "budget_";

    private final SharedPreferences sp;

    public Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public void saveLogin(String username) {
        sp.edit().putString(KEY_USERNAME, username).putBoolean(KEY_LOGGED_IN, true).apply();
    }

    public boolean isLoggedIn() {
        return sp.getBoolean(KEY_LOGGED_IN, false) && !getUsername().isEmpty();
    }

    public String getUsername() {
        return sp.getString(KEY_USERNAME, "");
    }

    public void logout() {
        sp.edit().putBoolean(KEY_LOGGED_IN, false).apply();
    }

    /** 单位：分，未设置返回 0 */
    public long getBudget(String ym) {
        return sp.getLong(KEY_BUDGET_PREFIX + ym, 0L);
    }

    public void setBudget(String ym, long fen) {
        sp.edit().putLong(KEY_BUDGET_PREFIX + ym, fen).apply();
    }
}
