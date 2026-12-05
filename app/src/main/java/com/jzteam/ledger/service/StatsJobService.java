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

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try {
                // 1 号凌晨跑，统计刚结束的上个月
                String ym = DateUtil.shiftMonth(DateUtil.currentMonth(), -1);
                MonthStats stats = StatsCalculator.computeAndSave(getApplicationContext(), ym);
                Log.i(TAG, "每月自动统计完成 " + stats.ym + " 支出=" + stats.expense);
            } catch (Exception e) {
                Log.e(TAG, "每月自动统计失败", e);
            } finally {
                // 链式排下一次：JobScheduler 没有「每月」周期，只能跑完再排
                StatsJobScheduler.scheduleMonthly(getApplicationContext());
                jobFinished(params, false);
            }
        }, "stats-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // 任务被系统提前打断：返回 true 表示希望重新排期
        return true;
    }
}
