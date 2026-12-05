package com.jzteam.ledger.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.jzteam.ledger.util.Notifications;
import com.jzteam.ledger.util.Prefs;

/**
 * 每日提醒的广播接收者：AlarmManager 到点 → 这里发通知。
 * <p>
 * 两个细节：
 * 1）onReceive 跑在主线程且只有 ~10 秒寿命，通知文案要查数据库（本月还剩多少预算），
 *    所以用 goAsync() 拿一个 PendingResult，把活丢到子线程，干完再 finish；
 * 2）精确闹钟是一次性的（setExactAndAllowWhileIdle 不会自己重复），
 *    所以响完之后必须立刻排「明天」的那一次，否则只会响一天。
 */
public class ReminderReceiver extends BroadcastReceiver {

    private static final String TAG = "ReminderReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!ReminderScheduler.ACTION_REMINDER.equals(action)) {
            return;
        }

        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                // 关掉开关之后，残留的闹钟还可能响一次，这里再挡一道
                Prefs prefs = new Prefs(app);
                if (!prefs.isReminderEnabled()) {
                    Log.i(TAG, "提醒已关闭，忽略本次闹钟");
                    return;
                }
                Notifications.showReminder(app);
                ReminderScheduler.scheduleDaily(app, prefs.getReminderHour(), prefs.getReminderMinute());
                Log.i(TAG, "已发送每日提醒并排下一次");
            } catch (Exception e) {
                Log.e(TAG, "发送提醒失败", e);
            } finally {
                pending.finish();
            }
        }, "reminder-worker").start();
    }
}
