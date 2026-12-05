package com.jzteam.ledger.service;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import java.util.Calendar;

/**
 * 用 JobScheduler 排「每月 1 号」的统计任务（进阶项）。
 * <p>
 * 为什么不继续用 AlarmManager：
 * JobScheduler 的任务会被系统统一调度、可以 setPersisted(true) 跨重启存活，
 * 而且不需要精确闹钟权限；缺点是「不保证几点几分」，只有「最早什么时候」。
 * 所以：闹钟管「几点」的准点提醒（用户可感知，必须准时），
 * JobScheduler 管「每月 1 号」的跑批（晚几分钟无所谓，能被合并省电更好）。
 * <p>
 * 实现方式：JobScheduler 没有「每月」这种周期（setPeriodic 最小 15 分钟且不支持按日历日），
 * 因此用「一次性任务 + 任务跑完再排下一次」的链式做法。
 */
public final class StatsJobScheduler {

    private static final String TAG = "StatsJobScheduler";

    public static final int JOB_ID = 7001;

    /** 排到「下个月 1 号 00:05」，凌晨跑，避开用户使用时段 */
    private static final int RUN_HOUR = 0;
    private static final int RUN_MINUTE = 5;

    private StatsJobScheduler() {
    }

    /** 返回 true 表示已成功交给系统 */
    public static boolean scheduleMonthly(Context context) {
        JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return false;
        }
        long delay = millisUntilNextMonthFirst();
        try {
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(context, StatsJobService.class))
                    .setMinimumLatency(delay)                       // 不早于这个时间
                    .setOverrideDeadline(delay + 5 * 60 * 1000L)     // 最晚拖 5 分钟，保证当天会跑
                    .setPersisted(true)                             // 重启后仍然有效（需要 RECEIVE_BOOT_COMPLETED）
                    .build();
            int result = js.schedule(job);
            Log.i(TAG, "JobScheduler 排期结果=" + result + " delayMs=" + delay);
            return result == JobScheduler.RESULT_SUCCESS;
        } catch (Exception e) {
            Log.e(TAG, "JobScheduler 排期失败", e);
            return false;
        }
    }

    public static void cancel(Context context) {
        JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) {
            js.cancel(JOB_ID);
        }
    }

    /**
     * 是否已排期。
     * <p>
     * API 24 以下没有 {@code getPendingJob}，查不到系统里的真实状态——
     * 原来这里直接 {@code return true}，调用方会误以为「已排好」。
     * 改为读我们自己的开关（Prefs），语义变成「用户是否开启了每月自动统计」，
     * 至少是自洽的；高版本仍以系统里的实际排期为准。
     */
    public static boolean isScheduled(Context context) {
        JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return false;
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            return js.getPendingJob(JOB_ID) != null;
        }
        // 降级：只能看自己的开关，不能再假装「已排期」
        return new com.jzteam.ledger.util.Prefs(context).isMonthlyJobEnabled();
    }

    /** 距离下个月 1 号 00:05 的毫秒数 */
    public static long millisUntilNextMonthFirst() {
        long now = System.currentTimeMillis();
        Calendar target = Calendar.getInstance();
        target.set(Calendar.DAY_OF_MONTH, 1);
        target.set(Calendar.HOUR_OF_DAY, RUN_HOUR);
        target.set(Calendar.MINUTE, RUN_MINUTE);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        // 本月 1 号 00:05 还没到就用本月（1 号 00:00~00:05 之间触发时不会误跳到下月），
        // 已经过了才顺延到下个月 1 号。
        if (target.getTimeInMillis() <= now) {
            target.add(Calendar.MONTH, 1);
        }
        long delay = target.getTimeInMillis() - now;
        // 兜底：万一算出来是负数（改过时间/时区），至少给 1 分钟
        return Math.max(delay, 60 * 1000L);
    }
}
