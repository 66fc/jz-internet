package com.jzteam.ledger.util;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;

/**
 * 通知相关的集中入口：建渠道、发「记账提醒」、发「后台统计中」。
 * <p>
 * 三个关键点（答辩要能说清）：
 * 1）Android 8.0（API 26）起通知必须挂在 NotificationChannel 上，targetSdk 32 时不建渠道 = 通知直接不显示；
 * 2）渠道一旦创建，名称/重要级别就由用户在系统设置里掌控，代码再改也不生效，所以 id 必须固定（改了等于新建一个渠道）；
 * 3）Android 13（API 33）起还需要运行时权限 POST_NOTIFICATIONS，这里用版本判断兜住，避免以后升 targetSdk 才踩坑。
 */
public final class Notifications {

    /** 「记账提醒」渠道：id 固定，不要随版本改 */
    public static final String CHANNEL_REMINDER = "channel_reminder";
    /** 「后台统计」渠道：Service 跑批时用的低优先级渠道 */
    public static final String CHANNEL_STATS = "channel_stats";

    /** 提醒通知的固定 id（每天覆盖同一条，不刷屏） */
    public static final int ID_REMINDER = 4001;
    /** 统计进度通知的固定 id */
    public static final int ID_STATS = 4002;

    private static final int REQ_OPEN_HOME = 5001;

    private Notifications() {
    }

    /** 建渠道：可重复调用，同 id 的渠道只会创建一次，重复调用不会覆盖用户的设置 */
    public static void ensureChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return; // 8.0 以下没有渠道概念，直接发通知就行
        }
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        NotificationChannel reminder = new NotificationChannel(
                CHANNEL_REMINDER,
                context.getString(R.string.channel_reminder_name),
                NotificationManager.IMPORTANCE_HIGH);
        reminder.setDescription(context.getString(R.string.channel_reminder_desc));
        reminder.enableVibration(true);

        // 统计是后台任务，用 LOW 级别，不响不震动，只在通知栏躺着
        NotificationChannel stats = new NotificationChannel(
                CHANNEL_STATS,
                context.getString(R.string.channel_stats_name),
                NotificationManager.IMPORTANCE_LOW);
        stats.setDescription(context.getString(R.string.channel_stats_desc));
        stats.setShowBadge(false);

        nm.createNotificationChannel(reminder);
        nm.createNotificationChannel(stats);
    }

    /** 点通知回首页：v2.1 起首页是 Compose 四 tab 外壳 */
    private static PendingIntent homeIntent(Context context) {
        Intent intent = new Intent(context, com.jzteam.ledger.ui.home.HomeActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(context, REQ_OPEN_HOME, intent, flags);
    }

    /**
     * 发「记账提醒」。文案不写死：取当月预算剩余，
     * 没有设预算时退化成一句通用的引导语。
     * <p>
     * 该方法的数据库查询由调用方放在子线程里（见 ReminderReceiver）。
     */
    public static void showReminder(Context context) {
        ensureChannels(context);

        String text = buildReminderText(context);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_REMINDER)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(context.getString(R.string.reminder_notify_title))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setContentIntent(homeIntent(context));

        notifySafely(context, ID_REMINDER, builder.build());
    }

    /** 「本月还剩 ¥xxx」/「还没有预算」两种文案，口径与统计页一致 */
    public static String buildReminderText(Context context) {
        String ym = DateUtil.currentMonth();
        Prefs prefs = new Prefs(context);
        long budget = prefs.getBudget(ym);

        if (budget <= 0) {
            return context.getString(R.string.reminder_notify_no_budget);
        }
        long spent = new BillDao(context).sumByMonth(ym, Bill.TYPE_EXPENSE);
        long left = budget - spent;
        if (left < 0) {
            return context.getString(R.string.reminder_notify_over, MoneyUtil.fen2yuan(-left));
        }
        return context.getString(R.string.reminder_notify_left, MoneyUtil.fen2yuan(left));
    }

    /** Service 跑批时的常驻/进度通知 */
    public static Notification buildStatsNotification(Context context, String ym) {
        ensureChannels(context);
        return new NotificationCompat.Builder(context, CHANNEL_STATS)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(context.getString(R.string.stats_running_title))
                .setContentText(context.getString(R.string.stats_running_text,
                        DateFormat.month(context, ym)))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setProgress(0, 0, true)
                .build();
    }

    /**
     * 发通知的统一出口。
     * API 33 起没有 POST_NOTIFICATIONS 权限时 notify 会被系统静默丢弃，
     * 这里先自己判断一次，避免日志里出现无意义的告警。
     */
    public static void notifySafely(Context context, int id, Notification notification) {
        if (!canPostNotification(context)) {
            return;
        }
        try {
            NotificationManagerCompat.from(context).notify(id, notification);
        } catch (SecurityException e) {
            // 极少数 ROM 会在权限刚被收回时抛异常，吞掉不影响主流程
        }
    }

    public static boolean canPostNotification(Context context) {
        // API 33 = Android 13，POST_NOTIFICATIONS 是运行时权限；compileSdk 32 上常量还没生成，用字面量
        if (Build.VERSION.SDK_INT >= 33) {
            String permission = "android.permission.POST_NOTIFICATIONS";
            return context.checkCallingOrSelfPermission(permission)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }
}
