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
            Prefs prefs = new Prefs(app);
            try {
                // 关掉开关之后，残留的闹钟还可能响一次，这里再挡一道
                if (!prefs.isReminderEnabled()) {
                    Log.i(TAG, "提醒已关闭，忽略本次闹钟");
                    return;
                }
                // 未登录不发：提醒文案里带「本月还剩 ¥xxx」，退出登录后还推等于
                // 把账单金额泄露到锁屏通知栏（logout 已取消闹钟，这里防的是
                // 取消之前就已经排进去的那一次，以及其它异常路径）
                if (!prefs.isLoggedIn()) {
                    Log.i(TAG, "未登录，忽略本次提醒");
                    return;
                }
                Notifications.showReminder(app);
                Log.i(TAG, "已发送每日提醒");
            } catch (Exception e) {
                Log.e(TAG, "发送提醒失败", e);
            } finally {
                // 重排必须放 finally：原来放在 try 末尾，showReminder 一抛异常
                // 就再也不会排下一天的闹钟，提醒从此只响一次就哑了
                try {
                    ReminderScheduler.scheduleDaily(app,
                            prefs.getReminderHour(), prefs.getReminderMinute());
                } catch (Exception e) {
                    Log.e(TAG, "重排次日提醒失败", e);
                }
                pending.finish();
            }
        }, "reminder-worker").start();
    }
}
