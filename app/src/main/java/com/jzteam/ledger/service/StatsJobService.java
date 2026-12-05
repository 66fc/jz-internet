package com.jzteam.ledger.service;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;

import com.jzteam.ledger.stats.MonthStats;
import com.jzteam.ledger.stats.StatsCalculator;
import com.jzteam.ledger.util.DateUtil;

/**
 * JobScheduler 的执行体（进阶项）：每月 1 号统计「上个月」的账单。
 * <p>
 * JobService 的回调在应用主线程，onStartJob 里必须自己起线程做耗时活，
 * 返回 true 表示「活儿还没干完，干完再调 jobFinished」。
 */
public class StatsJobService extends JobService {

    private static final String TAG = "StatsJobService";

    /** 本次任务是否已经干完并收尾；用于告诉 onStopJob 要不要重排 */
    private volatile boolean finished;

    @Override
    public boolean onStartJob(JobParameters params) {
        finished = false;
        new Thread(() -> {
            try {
                // 1 号凌晨跑，统计刚结束的上个月
                String ym = DateUtil.shiftMonth(DateUtil.currentMonth(), -1);
                MonthStats stats = StatsCalculator.computeAndSave(getApplicationContext(), ym);
                // 只记月份，不记金额：logcat 里任何应用都能读
                Log.i(TAG, "每月自动统计完成 " + stats.ym + "（金额不落日志）");
            } catch (Exception e) {
                Log.e(TAG, "每月自动统计失败", e);
            } finally {
                // 顺序很重要：JobScheduler 对同一 jobId 是「替换」语义，
                // 在 jobFinished 之前重排会取消掉正在运行的自己。
                jobFinished(params, false);
                finished = true;
                // 链式排下一次：JobScheduler 没有「每月」周期，只能跑完再排
                StatsJobScheduler.scheduleMonthly(getApplicationContext());
            }
        }, "stats-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // 已完成的（我们自己排下一次了）不要再让系统重试，否则一次到期会跑两遍；
        // 只有真被系统提前打断、活还没干完时才要求重排。
        return !finished;
    }
}
