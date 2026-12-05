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

    /** 1 单位外币折算多少人民币；没有缓存返回 0 */
    public static double cnyPerUnit(Context context, String code) {
        if (code == null || "CNY".equals(code)) {
            return 1d;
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
}
