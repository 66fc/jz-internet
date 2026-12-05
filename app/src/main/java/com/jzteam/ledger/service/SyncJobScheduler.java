package com.jzteam.ledger.service;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/**
 * 给云同步排一个周期性后台任务：每 2 小时、有网时跑一次。
 *
 * <p>为什么用 JobScheduler 而不是 WorkManager：
 * 项目里已经有 {@link StatsJobScheduler} 这套现成的用法，targetSdk 32 下够用，
 * 不用为一个周期任务再引一个依赖（WorkManager 会连带引入一整串 androidx 库）。
 *
 * <p>周期下限是系统定的：Android 8+ 最短 15 分钟，这里取 2 小时——
 * 记账是低频操作，2 小时的延迟对用户没有感知，省电优先。
 * 真正「立刻同步」靠的是记账后的防抖触发和回前台补一次，不依赖这个周期任务。
 */
public final class SyncJobScheduler {

    private static final String TAG = "SyncJobScheduler";

    public static final int JOB_ID = 7002;

    private static final long PERIOD_MS = 2 * 60 * 60 * 1000L;

    private SyncJobScheduler() {
    }

    /** 幂等：重复调用只会覆盖同一个任务 */
    public static boolean schedule(Context context) {
        JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return false;
        }
        try {
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(context, SyncJobService.class))
                    .setPeriodic(PERIOD_MS)
                    // 没网就别唤醒：同步是纯网络任务，断网时跑起来只会记一条失败状态
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            int result = js.schedule(job);
            Log.i(TAG, "同步任务排期结果=" + result);
            return result == JobScheduler.RESULT_SUCCESS;
        } catch (Exception e) {
            // 部分 ROM 会限制周期任务数量，排不上不影响其他功能，只是没有后台同步
            Log.e(TAG, "同步任务排期失败", e);
            return false;
        }
    }

    public static void cancel(Context context) {
        JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) {
            js.cancel(JOB_ID);
        }
    }
}
