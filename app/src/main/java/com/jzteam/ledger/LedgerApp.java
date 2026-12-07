package com.jzteam.ledger;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import com.jzteam.ledger.service.PresenceReporter;

/**
 * 只做一件事：跟踪 App 是否在前台，决定心跳上报的开关。
 *
 * <p>用 Application 的 Activity 生命周期而不是某一个 Activity，是为了在记账页、
 * 分类页、自动记账页之间切换时心跳不中断；全部 Activity 都 stop 后才停。
 */
public class LedgerApp extends Application implements Application.ActivityLifecycleCallbacks {

    private int startedActivities;

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override
    public void onActivityStarted(Activity activity) {
        if (startedActivities == 0) {
            PresenceReporter.start(this);
        }
        startedActivities++;
    }

    @Override
    public void onActivityStopped(Activity activity) {
        if (startedActivities > 0) {
            startedActivities--;
        }
        if (startedActivities == 0) {
            PresenceReporter.stop();
        }
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
    }

    @Override
    public void onActivityResumed(Activity activity) {
        // 从后台回来/解锁屏幕时补报一次，管理后台能立刻看到在线
        PresenceReporter.reportNow(this);
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
