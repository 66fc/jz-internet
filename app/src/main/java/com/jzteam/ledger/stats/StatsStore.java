package com.jzteam.ledger.stats;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import com.jzteam.ledger.util.Prefs;

/**
 * 月度统计结果的存取。
 * <p>
 * 存储位置：SharedPreferences（和登录信息、预算共用一个文件 xiaozhangben_prefs）。
 * key 约定：{@code last_stats_2026-12}，一个月一条，页面按当前月份去读。
 * 另外存一个 {@link #KEY_LATEST_YM} 指向最后一次写入的月份，方便「上次统计」这类展示。
 * <p>
 * 为什么用 SharedPreferences 而不是数据库：
 * 1）统计结果就是一行小数据，不需要复杂查询；
 * 2）Service 写、UI 读，双进程/双线程都能立刻拿到最新值；
 * 3）assign 要求「结果写进 SharedPreferences，供页面读取」，这里即取即用。
 */
public final class StatsStore {

    /** key 前缀：last_stats_ + yyyy-MM */
    public static final String KEY_PREFIX = "last_stats_";
    /** 最后写入的月份，例如 2026-12 */
    public static final String KEY_LATEST_YM = "last_stats_latest_ym";

    /**
     * 保留最近多少个月的快照。
     * <p>
     * 原来一个月一条从不清理：一年 12 条虽然不大，但用户用上几年就是几十条死数据
     * 躺在 SharedPreferences 里（每次启动都要全量加载进内存）。
     * 统计页只展示当月与上月环比，更早的快照没有任何读取方。
     */
    private static final int KEEP_MONTHS = 12;

    private StatsStore() {
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE);
    }

    /**
     * Service 侧调用：写入并 commit。
     * 这里特意用 commit 而不是 apply：统计一结束就会发广播，页面立刻去读，
     * apply 是异步落盘，极端情况下可能读到旧值，所以宁可阻塞这一下（在子线程里执行）。
     */
    @SuppressLint("ApplySharedPref")
    public static void save(Context context, MonthStats stats) {
        SharedPreferences.Editor editor = sp(context).edit()
                .putString(KEY_PREFIX + stats.ym, stats.toRecord())
                .putString(KEY_LATEST_YM, stats.ym);
        // 顺手清掉过期快照：只有写入时才需要做，读取路径不付这个成本
        for (String stale : staleKeys(context, stats.ym)) {
            editor.remove(stale);
        }
        editor.commit();
    }

    /** 找出早于「最新月份 - KEEP_MONTHS」的快照 key */
    private static java.util.List<String> staleKeys(Context context, String latestYm) {
        java.util.List<String> stale = new java.util.ArrayList<>();
        String cutoff = com.jzteam.ledger.util.DateUtil.shiftMonth(latestYm, -KEEP_MONTHS);
        for (String key : sp(context).getAll().keySet()) {
            if (!key.startsWith(KEY_PREFIX) || KEY_LATEST_YM.equals(key)) {
                continue;
            }
            String ym = key.substring(KEY_PREFIX.length());
            // key 形如 last_stats_2026-12，长度不对说明不是快照 key，跳过
            if (ym.length() != 7 || ym.charAt(4) != '-') {
                continue;
            }
            // yyyy-MM 是字典序可比的，直接字符串比较即可
            if (ym.compareTo(cutoff) < 0) {
                stale.add(key);
            }
        }
        return stale;
    }

    /** 读取指定月份的结果，没有或格式不认识返回 null */
    public static MonthStats load(Context context, String ym) {
        return MonthStats.fromRecord(sp(context).getString(KEY_PREFIX + ym, null));
    }

    /** 读取最后一次统计的结果（不管哪个月） */
    public static MonthStats loadLatest(Context context) {
        String ym = sp(context).getString(KEY_LATEST_YM, null);
        return ym == null ? null : load(context, ym);
    }

    /** 供调试、答辩演示用：直接看 key 长什么样 */
    public static String keyOf(String ym) {
        return KEY_PREFIX + ym;
    }
}
