package com.jzteam.ledger.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import com.jzteam.ledger.service.StatsJobScheduler;
import com.jzteam.ledger.util.Prefs;

/**
 * 开机恢复：AlarmManager 的闹钟在重启后全部丢失，必须在这里重新注册。
 * <p>
 * 监听三个广播：
 * ACTION_BOOT_COMPLETED      正常开机（需要 RECEIVE_BOOT_COMPLETED 权限）
 * MY_PACKAGE_REPLACED        应用更新后闹钟同样会丢，顺手补回来
 * QUICKBOOT_POWERON          部分国产 ROM 的「快速开机」广播，小米/OPPO 上常见
 * <p>
 * 注意：Boot 广播里只有约 10 秒，只做「排闹钟」这种毫秒级操作，绝不查库。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "BootReceiver";
    private static final String ACTION_QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            return;
        }
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || ACTION_QUICKBOOT.equals(action)
                || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(action);
        if (!boot) {
            return;
        }

        Context app = context.getApplicationContext();
        // 1）恢复每日提醒闹钟（内部会先看开关，关了就不会排）
        ReminderScheduler.applyFromPrefs(app);

        // 2）恢复「每月 1 号自动统计」：setPersisted(true) 的 Job 系统一般会自己恢复，
        //    但不同 ROM 表现不一致，这里补一刀更稳
        Prefs prefs = new Prefs(app);
        if (prefs.isMonthlyJobEnabled()) {
            StatsJobScheduler.scheduleMonthly(app);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 渠道要在任何通知之前建好，开机时补建一次，保证系统重启后渠道没被清
            com.jzteam.ledger.util.Notifications.ensureChannels(app);
        }
        Log.i(TAG, "开机恢复完成 action=" + action);
    }
}
