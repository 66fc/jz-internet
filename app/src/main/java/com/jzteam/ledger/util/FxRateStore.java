package com.jzteam.ledger.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/**
 * 汇率缓存。
 * <p>
 * 只缓存「1 单位外币 = 多少人民币」，因为展示和折算都按这个方向算，
 * 直接存这一头的数字，用到的地方就不用再取倒数，也不会出现两处取整不一致。
 * 网络失败时用上一次成功的值兜底（对应 issue 里的「失败兜底」）。
 */
public final class FxRateStore {

    /** key 形如 fx_cny_per_USD */
    public static final String KEY_PREFIX = "fx_cny_per_";
    /** 上次成功刷新的时间戳（毫秒），0 表示从没成功过 */
    public static final String KEY_UPDATED_AT = "fx_updated_at";

    /**
     * 缓存有效期：7 天。
     * <p>
     * 原来 {@link #cnyPerUnit} 无论缓存多旧都直接用——用户半年没联网后按半年前的
     * 汇率记账，金额失真而且**已经按人民币分写进数据库**，事后无法纠正。
     * 所以过期缓存一律视为「没有汇率」，由调用方拦下保存并提示重新联网。
     */
    public static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;

    private FxRateStore() {
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE);
    }

    /** 一次性写入所有币种 + 时间戳，避免半套数据 */
    public static void save(Context context, Map<String, Double> cnyPerUnit, long updatedAt) {
        SharedPreferences.Editor editor = sp(context).edit();
        for (Map.Entry<String, Double> entry : cnyPerUnit.entrySet()) {
            editor.putLong(KEY_PREFIX + entry.getKey(),
                    Double.doubleToRawLongBits(entry.getValue()));
        }
        editor.putLong(KEY_UPDATED_AT, updatedAt);
        editor.apply();
    }

    /**
     * 1 单位外币折算多少人民币；没有缓存**或缓存已过期**返回 0。
     * <p>
     * 过期判断是刻意的：宁可让用户联网刷新一次，也不能用半年前的汇率把错误金额
     * 永久写进数据库。
     */
    public static double cnyPerUnit(Context context, String code) {
        if (code == null || "CNY".equals(code)) {
            return 1d;
        }
        if (isStale(context)) {
            return 0d;
        }
        long bits = sp(context).getLong(KEY_PREFIX + code, 0L);
        if (bits == 0L) {
            return 0d;
        }
        double value = Double.longBitsToDouble(bits);
        return value > 0 ? value : 0d;
    }

    public static boolean has(Context context, String code) {
        return "CNY".equals(code) || cnyPerUnit(context, code) > 0;
    }

    public static long updatedAt(Context context) {
        return sp(context).getLong(KEY_UPDATED_AT, 0L);
    }

    /** 缓存是否已过期（从未成功刷新过也算过期） */
    public static boolean isStale(Context context) {
        long at = updatedAt(context);
        return at <= 0 || System.currentTimeMillis() - at > MAX_AGE_MS;
    }

    /** 缓存距今多少天，给用户看的提示用；从未刷新过返回 -1 */
    public static int ageDays(Context context) {
        long at = updatedAt(context);
        if (at <= 0) {
            return -1;
        }
        long diff = System.currentTimeMillis() - at;
        return (int) (diff / (24 * 60 * 60 * 1000L));
    }
}
