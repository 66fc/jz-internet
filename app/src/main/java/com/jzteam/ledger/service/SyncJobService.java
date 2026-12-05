package com.jzteam.ledger.service;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;

import com.jzteam.ledger.sync.SyncManager;

/**
 * 后台周期同步的执行体：JobScheduler 每 2 小时在有网时拉起一次。
 *
 * <p>只做一件事——触发一次同步，然后告诉系统任务结束。
 * 真正的推拉、落库都在 {@link SyncManager} 里，和前台手动同步走同一条路径，
 * 避免出现「后台同步」和「手动同步」两套逻辑各修各的 bug。
 */
public class SyncJobService extends JobService {

    private static final String TAG = "SyncJobService";

    @Override
    public boolean onStartJob(JobParameters params) {
        Log.i(TAG, "后台同步开始");
        // 返回 true 表示任务还要继续跑（网络在子线程），完成后必须调 jobFinished
        SyncManager.get(this).syncNow(result -> {
            Log.i(TAG, "后台同步结束 ok=" + result.ok + " " + result.message);
            jobFinished(params, false);
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // 被系统打断（比如刚断了网）：返回 true 让系统按退避策略重排
        return true;
    }
}
