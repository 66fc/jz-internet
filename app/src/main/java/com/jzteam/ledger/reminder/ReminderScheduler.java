package com.jzteam.ledger.reminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import com.jzteam.ledger.sync.SyncManager;
import com.jzteam.ledger.util.Prefs;

import java.util.Calendar;
import java.util.Locale;

/**
 * 每日提醒的闹钟注册 / 取消。
 * <p>
 * 一个闹钟 = AlarmManager 到点发广播 → ReminderReceiver 里发通知。
 * 这里只负责「什么时候响」，不负责「响了之后长什么样」。
 * <p>
 * 闹钟类型选 RTC_WAKEUP：
 * RTC  = 用「墙上时间」算，用户改时区/改时间后不用重算；
 * WAKEUP = 到点把设备唤醒（只亮 CPU 不亮屏），提醒才有意义。相对时间用的 ELAPSED_REALTIME 关机就停，不适合日历提醒。
 * <p>
 * 精确性：setExactAndAllowWhileIdle 在 Doze（打盹）下也能响；
 * Android 12（API 31）起需要 SCHEDULE_EXACT_ALARM 权限，没授权就降级成「非精确的一次性闹钟 + 每天重排」。
 */
public final class ReminderScheduler {

    private static final String TAG = "ReminderScheduler";

    /** 广播 action，Receiver 和 PendingIntent 共用 */
    public static final String ACTION_REMINDER =
            "com.jzteam.ledger.action.DAILY_REMINDER";

    /** PendingIntent 的固定 requestCode：同一个闹钟覆盖式更新，不会越排越多 */
    private static final int REQUEST_REMINDER = 6001;

    private ReminderScheduler() {
    }

    private static PendingIntent pendingIntent(Context context) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(ACTION_REMINDER);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE; // 12 起要求显式声明可变性
        }
        return PendingIntent.getBroadcast(context, REQUEST_REMINDER, intent, flags);
    }

    /** 打开提醒：写 Prefs + 立刻排闹钟，返回是否用上了「精确闹钟」 */
    public static boolean setReminder(Context context, int hour, int minute) {
        new Prefs(context).setReminder(true, hour, minute);
        SyncManager.get(context).requestSync();
        return scheduleDaily(context, hour, minute);
    }

    /** 关闭提醒：清开关 + 取消闹钟。三步都要做，缺一步都会留下幽灵闹钟 */
    public static void disable(Context context) {
        new Prefs(context).setReminderEnabled(false);
        SyncManager.get(context).requestSync();
        cancel(context);
    }

    /** 按 Prefs 当前状态恢复闹钟（开机 / 升级 / 进首页时都可以调，幂等） */
    public static void applyFromPrefs(Context context) {
        Prefs prefs = new Prefs(context);
        // 未登录不恢复：提醒文案带「本月还剩 ¥xxx」，退出登录后还响就是泄露账单金额。
        // 开机广播（BootReceiver）会走到这里，不挡住的话登出时取消的闹钟又被排回来。
        if (!prefs.isReminderEnabled() || !prefs.isLoggedIn()) {
            cancel(context);
            return;
        }
        scheduleDaily(context, prefs.getReminderHour(), prefs.getReminderMinute());
    }

    /**
     * 排每天一次的闹钟（下一次触发 = 今天的时间点，已过则明天）。
     *
     * @return true 用了精确闹钟；false 说明没有精确闹钟权限，已降级为非精确闹钟
     */
    public static boolean scheduleDaily(Context context, int hour, int minute) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return false;
        }
        PendingIntent pi = pendingIntent(context);
        am.cancel(pi); // 先撤掉旧的，避免「改了时间却有两个闹钟」

        long triggerAt = nextTriggerMillis(hour, minute);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            // Android 12+ 没给精确闹钟权限：降级成「一次性」闹钟，响完由 ReminderReceiver 排下一次。
            // 不用 setRepeating：它是固定 24 小时，跨夏令时/手动改时间会整体漂移，
            // 而且 setRepeating 在 Doze 下会被合并到维护窗口，可能晚几小时才响。
            // 每次重排都按「今天的 时:分，已过则明天」重新算，语义上仍尽量贴近「每天这个点」。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
            Log.w(TAG, "无 SCHEDULE_EXACT_ALARM 权限，已降级为非精确的一次性闹钟（每天重排）");
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        } else {
            am.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        }
        Log.i(TAG, "已排精确闹钟 " + formatTime(hour, minute) + " -> " + triggerAt);
        return true;
    }

    /** 取消闹钟（改时间、关开关、退出登录都走这里） */
    public static void cancel(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pendingIntent(context));
        }
        pendingIntent(context).cancel();
    }

    /** 下一次触发的绝对时间：今天的 时:分，如果已经过了就顺延到明天 */
    public static long nextTriggerMillis(int hour, int minute) {
        Calendar target = Calendar.getInstance();
        target.set(Calendar.HOUR_OF_DAY, hour);
        target.set(Calendar.MINUTE, minute);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        // 留 1 秒余量：闹钟刚响完马上重排时，避免算出「1 毫秒前的今天」而漏一天
        if (target.getTimeInMillis() <= System.currentTimeMillis() + 1000) {
            target.add(Calendar.DAY_OF_MONTH, 1);
        }
        return target.getTimeInMillis();
    }

    /** true 表示系统允许精确闹钟（API 31 以下永远 true） */
    public static boolean canScheduleExact(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    /** 21:05 这样的展示文本 */
    public static String formatTime(int hour, int minute) {
        return String.format(Locale.CHINA, "%02d:%02d", hour, minute);
    }

    /** 「明天 21:00」「今天 21:00」这种给人看的提示 */
    public static String describeNext(Context context, int hour, int minute) {
        long trigger = nextTriggerMillis(hour, minute);
        Calendar now = Calendar.getInstance();
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(trigger);
        boolean today = now.get(Calendar.DAY_OF_YEAR) == next.get(Calendar.DAY_OF_YEAR)
                && now.get(Calendar.YEAR) == next.get(Calendar.YEAR);
        return (today ? "今天 " : "明天 ") + formatTime(hour, minute);
    }
}
