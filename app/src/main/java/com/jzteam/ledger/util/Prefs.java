package com.jzteam.ledger.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 轻量设置存储：登录信息、每月预算、每日提醒的开关与时间。
 * <p>
 * 预算按月份分开存（key = budget_2026-12），切月份自动切换；
 * 月度统计结果也用同一个文件存，key 见 {@code StatsStore}（last_stats_2026-12）。
 */
public class Prefs {

    /** 文件名对外可见，StatsStore 复用同一个文件，避免出现两份配置 */
    public static final String FILE = "xiaozhangben_prefs";

    private static final String KEY_USERNAME = "username";
    private static final String KEY_LOGGED_IN = "logged_in";
    private static final String KEY_BUDGET_PREFIX = "budget_";

    // ---- 每日提醒（Notification + AlarmManager）----
    /** 提醒总开关 */
    public static final String KEY_REMINDER_ENABLED = "reminder_enabled";
    /** 提醒-小时（24 小时制，0~23） */
    public static final String KEY_REMINDER_HOUR = "reminder_hour";
    /** 提醒-分钟（0~59） */
    public static final String KEY_REMINDER_MINUTE = "reminder_minute";

    // ---- 每月 1 号自动统计（JobScheduler，进阶项）----
    public static final String KEY_MONTHLY_JOB = "monthly_stats_job";

    /** 默认提醒时间：晚上 21:00，正好是「今天还没记账」最该被提醒的时候 */
    public static final int DEFAULT_REMINDER_HOUR = 21;
    public static final int DEFAULT_REMINDER_MINUTE = 0;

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

    // ---------------- 每日提醒 ----------------

    public boolean isReminderEnabled() {
        return sp.getBoolean(KEY_REMINDER_ENABLED, false);
    }

    public int getReminderHour() {
        return sp.getInt(KEY_REMINDER_HOUR, DEFAULT_REMINDER_HOUR);
    }

    public int getReminderMinute() {
        return sp.getInt(KEY_REMINDER_MINUTE, DEFAULT_REMINDER_MINUTE);
    }

    /** 一次写入开关 + 时间，避免两次 apply 之间出现「开了但时间是旧的」的中间态 */
    public void setReminder(boolean enabled, int hour, int minute) {
        sp.edit()
                .putBoolean(KEY_REMINDER_ENABLED, enabled)
                .putInt(KEY_REMINDER_HOUR, hour)
                .putInt(KEY_REMINDER_MINUTE, minute)
                .apply();
    }

    public void setReminderEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply();
    }

    // ---------------- 每月 1 号自动统计 ----------------

    public boolean isMonthlyJobEnabled() {
        return sp.getBoolean(KEY_MONTHLY_JOB, false);
    }

    public void setMonthlyJobEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_MONTHLY_JOB, enabled).apply();
    }
}
