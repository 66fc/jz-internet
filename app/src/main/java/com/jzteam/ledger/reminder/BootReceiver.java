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
 * 监听四类广播：
 * ACTION_BOOT_COMPLETED      正常开机（需要 RECEIVE_BOOT_COMPLETED 权限）
 * MY_PACKAGE_REPLACED        应用更新后闹钟同样会丢，顺手补回来
 * ACTION_TIMEZONE_CHANGED    改时区：RTC 闹钟存的是绝对毫秒，不重算会按旧时区响
 * ACTION_TIME_CHANGED        手动改时间：同理，需要按新的墙上时间重排
 * <p>
 * 注意：Boot 广播里只有约 10 秒，只做「排闹钟」这种毫秒级操作，绝不查库。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "BootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            return;
        }
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action);
        if (!boot) {
            return;
        }

        Context app = context.getApplicationContext();
        // 1）恢复每日提醒闹钟（内部会先看开关，关了就不会排）
        ReminderScheduler.applyFromPrefs(app);

        // 2）恢复「每月 1 号自动统计」：setPersisted(true) 的 Job 系统一般会自己恢复，
        //    但不同 ROM 表现不一致，这里补一刀更稳。
        //    未登录时不恢复：登出时已取消 Job，开机再排回来等于让登出失效。
        Prefs prefs = new Prefs(app);
        if (prefs.isMonthlyJobEnabled() && prefs.isLoggedIn()) {
            StatsJobScheduler.scheduleMonthly(app);
        }

        // 3）恢复云同步的周期任务：同样 setPersisted(true) 但各 ROM 表现不一，
        //    登录着才排（没登录同步只会立刻失败，白唤醒）。
        if (prefs.isLoggedIn()) {
            com.jzteam.ledger.service.SyncJobScheduler.schedule(app);
        }

        // 4）截图记账：不开前台服务，直接同步一次观察者；
        //    真正的常驻宿主是系统绑定的通知监听服务，开机后它会再次 sync。
        if (prefs.isScreenshotEnabled()) {
            try {
                com.jzteam.ledger.service.ScreenshotWatcher.sync(app);
            } catch (RuntimeException e) {
                Log.w(TAG, "恢复截图监听失败", e);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 渠道要在任何通知之前建好，开机时补建一次，保证系统重启后渠道没被清
            com.jzteam.ledger.util.Notifications.ensureChannels(app);
        }
        Log.i(TAG, "闹钟/任务恢复完成 action=" + action);
    }
}
