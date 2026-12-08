package com.jzteam.ledger.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import androidx.core.app.NotificationCompat;

import com.jzteam.ledger.AutoAccountingActivity;
import com.jzteam.ledger.BuildConfig;
import com.jzteam.ledger.R;
import com.jzteam.ledger.auto.NotificationMerger;
import com.jzteam.ledger.auto.NotificationText;
import com.jzteam.ledger.auto.NotifyRouter;
import com.jzteam.ledger.auto.NotifySampleLog;
import com.jzteam.ledger.auto.TextMasker;
import com.jzteam.ledger.db.DbHelper;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

/**
 * 支付通知监听：读取微信 / 支付宝 / 云闪付的支付通知，解析后自动入账。
 *
 * <p>职责边界很窄，只有三件事：</p>
 * <ol>
 *   <li>只处理 {@link NotifyRouter#supportsPackage(String)} 允许的三个包名；</li>
 *   <li>把通知里可能带正文的字段拼成一段文本（不写盘、不上传）；</li>
 *   <li>交给 {@link NotificationMerger} 合并去抖后，再扔给 {@link NotifyRouter} 在后台线程处理。</li>
 * </ol>
 *
 * <p>解析、去重、分类、退款关联全在 auto 包里，本类不含任何业务规则，
 * 这样规则可以在纯 JVM 单元测试里验证，不必依赖真机和真实通知。</p>
 *
 * <p>取文本为什么要读这么多字段：通知正文并不总在 EXTRA_TEXT 里。微信把多笔支付
 * 合并成一条组通知时，每条消息的正文只存在于 MessagingStyle 的 EXTRA_MESSAGES；
 * 支付宝的部分通知把金额放在 EXTRA_TEXT_LINES。只读 TITLE/TEXT/BIG_TEXT 会漏掉大部分。</p>
 */
public class PayNotificationService extends NotificationListenerService {

    private static final String TAG = "PayNotify";

    /** 待确认提醒：需要用户处理，用高优先级渠道 */
    private static final String CHANNEL_ID = "pay_capture";
    /**
     * 已入账确认：只是告知，不该响铃。
     * 必须用独立渠道 id —— Android 8+ 的渠道一旦创建，importance 就不能再改，
     * 复用同一渠道会让「静音确认」沿用高优先级的响铃行为。
     */
    private static final String CHANNEL_ID_SILENT = "pay_capture_silent";
    private static final int NOTIFY_ID_BASE = 1001;
    private static final int NOTIFY_ID_SPAN = 1000;
    private static int notifySeq;

    /** 延迟初始化：服务可能被系统多次创建，router 持有 DAO，不希望每次重建 */
    private static NotifyRouter router;

    @Override
    public void onCreate() {
        super.onCreate();
        router(this);
        // 截图监听搭在系统已绑定的通知监听服务上，不再额外起前台服务，也就没有常驻通知
        ScreenshotWatcher.sync(this);
    }

    @Override
    public void onDestroy() {
        ScreenshotWatcher.stop(this);
        super.onDestroy();
    }

    /** 懒初始化：服务可能没被创建就先来了注入调用，两者共用同一个实例 */
    private static NotifyRouter router(Context ctx) {
        if (router == null) {
            router = new NotifyRouter(ctx.getApplicationContext());
        }
        return router;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        // 排查「通知使用权给了但没反应」时，先看这一行
        Log.i(TAG, "通知监听已连接");
        new Prefs(this).setNotifyListenerConnected(true);
        // 系统重连后补注册截图监听；重复调用是幂等的
        ScreenshotWatcher.sync(this);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "通知监听已断开");
        new Prefs(this).setNotifyListenerConnected(false);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handleStatusBarNotification(this, sbn);
    }

    /**
     * 真正的处理入口。
     * <p>
     * 抽成包内可见的静态方法，是为了让 debug 注入器能构造一个真实的
     * {@link StatusBarNotification} 走完整条链路。直接调 {@code NotifyRouter} 会绕过上方的
     * 字段提取与过滤，那么「组摘要有没有被丢掉」「正文只存在于 EXTRA_TEXT_LINES 或
     * MessagingStyle 时能不能取到」这类最依赖真实推送结构的问题，在测试里就永远验证不到。
     * </p>
     */
    static void handleStatusBarNotification(Context ctx, StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return;
        }
        String pkg = sbn.getPackageName();
        // 未授权来源连正文都不读：目的性过滤优先，避免把无关通知先读出来再丢掉
        if (!NotifyRouter.supportsPackage(pkg)) {
            return;
        }
        // 常驻通知与微信的 summary 通知不是单笔交易
        if (sbn.isOngoing() || (sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }
        String title = NotificationText.clean(collectTitle(sbn.getNotification()));
        String body = NotificationText.clean(collectBody(sbn.getNotification()));
        if (title.isEmpty() && body.isEmpty()) {
            return;
        }
        String key = sbn.getKey();
        long postedAt = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();

        final Context app = ctx.getApplicationContext();
        final Notification notification = sbn.getNotification();
        // 先合并再解析：同一条通知在几百毫秒内可能被更新两三次（支付中 → 支付成功 → 补订单号），
        // 直接处理会把中间态当交易。合并线程里等一个来源相关的小延迟，只处理最终版本。
        NotificationMerger.get().submit(pkg, key, title, body, postedAt,
                (p, k, mergedTitle, mergedBody, at) -> DbExecutor.io(() -> {
            // 采样放在这里而不是解析之后：样本要能反映「解析器实际读到什么」，
            // 包括那些最终被判为非交易、被丢弃的通知。样本同样脱敏后再落文件。
            if (BuildConfig.DEBUG && new Prefs(app).isNotifySampleCapture()) {
                NotifySampleLog.record(app, p, TextMasker.mask(mergedTitle),
                        TextMasker.mask(mergedBody), notification);
            }
            NotifyRouter.Result result;
            try {
                result = router(app).handle(p, k, mergedTitle, mergedBody, at);
            } catch (RuntimeException e) {
                // 解析层的任何异常都不能让监听服务崩掉——崩了之后系统不会再绑定它
                Log.e(TAG, "处理通知异常: " + e.getClass().getSimpleName());
                return;
            }
            notifyResult(app, result);
        }));
    }

    private static String collectTitle(Notification notification) {
        Bundle extras = notification.extras;
        if (extras == null) {
            return "";
        }
        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        return title == null ? "" : title.toString().trim();
    }

    /**
     * 把通知里所有可能带正文的字段拼起来。
     * 顺序无所谓，解析只做 contains / 正则匹配。
     */
    private static String collectBody(Notification notification) {
        Bundle extras = notification.extras;
        if (extras == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        addPart(parts, extras.getCharSequence(Notification.EXTRA_TEXT));
        addPart(parts, extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        addPart(parts, extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        addPart(parts, extras.getCharSequence(Notification.EXTRA_INFO_TEXT));
        addPart(parts, extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT));

        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) {
            for (CharSequence line : lines) {
                addPart(parts, line);
            }
        }
        // MessagingStyle：微信把多笔支付合并成一条组通知时，每笔的正文只在这里
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (Parcelable p : messages) {
                if (p instanceof Bundle) {
                    addPart(parts, ((Bundle) p).getCharSequence("text"));
                }
            }
        }
        return joinDistinct(parts);
    }

    private static void addPart(List<String> parts, CharSequence cs) {
        if (cs == null) {
            return;
        }
        String s = cs.toString().trim();
        if (!s.isEmpty()) {
            parts.add(s);
        }
    }

    /**
     * 拼正文时剔除「被别的片段完整包含」的片段。
     * <p>
     * 这不是洁癖：BigTextStyle 会把同一段正文同时写进 EXTRA_TEXT 和 EXTRA_BIG_TEXT，
     * 直接拼接就变成「付款给瑞幸 9.90元 付款给瑞幸 9.90元」，金额出现两次，
     * 解析层按「金额有歧义」扣分，置信度从 82 掉到 67，一笔再普通不过的支付就进了待确认。
     * 微信的支付通知恰恰是这种 BigText 结构，真机上会大面积命中。
     * </p>
     * <p>
     * 反向也要处理：EXTRA_TEXT 有时只是 EXTRA_BIG_TEXT 的截断版（「9.90元」 vs
     * 「付款给瑞幸 9.90元」），此时保留长的那个，短的丢掉。
     * </p>
     */
    private static String joinDistinct(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            String cur = parts.get(i);
            boolean covered = false;
            for (int j = 0; j < parts.size(); j++) {
                if (i == j) {
                    continue;
                }
                String other = parts.get(j);
                if (!other.contains(cur)) {
                    continue;
                }
                // 完全相同的两条只留第一条；被更长片段包含的，留长的
                if (other.length() > cur.length() || j < i) {
                    covered = true;
                    break;
                }
            }
            if (covered) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(cur);
        }
        return sb.toString().trim();
    }

    /**
     * 结果提示的统一入口。
     * <p>
     * 做成包内可见的静态方法，是为了让 debug 注入器能走和服务完全相同的提示路径，
     * 否则「自动入账后有没有提醒」这件事在测试环境里永远验证不到。
     */
    static void notifyResult(Context ctx, NotifyRouter.Result result) {
        if (result == null) {
            return;
        }
        if (result.state == DbHelper.NE_STATE_PENDING && !result.duplicate && !result.dropped) {
            notifyPending(ctx, result);
        } else if (result.state == DbHelper.NE_STATE_POSTED && result.txn != null) {
            notifyPosted(ctx, result);
        }
    }

    /** 待确认：金额或商户有疑问，提醒用户去核对（此时账单已落库为待确认状态） */
    private static void notifyPending(Context ctx, NotifyRouter.Result result) {
        showNotification(ctx,
                ctx.getString(R.string.pay_capture_pending_title, amountText(result)),
                ctx.getString(R.string.pay_capture_pending_text, merchantText(result)),
                R.drawable.ic_row_notify,
                true);
    }

    /** 已自动入账：发一条低打扰的确认，让用户知道「刚才那笔已经记上了」 */
    private static void notifyPosted(Context ctx, NotifyRouter.Result result) {
        showNotification(ctx,
                ctx.getString(R.string.pay_capture_posted_title, amountText(result)),
                ctx.getString(R.string.pay_capture_posted_text, merchantText(result)),
                R.drawable.ic_row_notify,
                false);
    }

    private static String amountText(NotifyRouter.Result result) {
        return result.txn == null ? "" : MoneyUtil.format(result.txn.amountFen);
    }

    private static String merchantText(NotifyRouter.Result result) {
        if (result.txn == null) {
            return "";
        }
        if (result.txn.merchant != null) {
            return result.txn.merchant;
        }
        return result.reason == null ? "" : result.reason;
    }

    static void showNotification(Context ctx, String title, String text, int icon,
                                 boolean alert) {
        NotificationManager manager = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        String channelId = alert ? CHANNEL_ID : CHANNEL_ID_SILENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(channelId,
                    ctx.getString(alert ? R.string.pay_capture_channel_name
                            : R.string.pay_capture_channel_silent_name),
                    alert ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(ctx.getString(R.string.pay_capture_channel_desc));
            if (!alert) {
                channel.setSound(null, null);
                channel.enableVibration(false);
            }
            manager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(ctx, AutoAccountingActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        int notifyId = NOTIFY_ID_BASE + (notifySeq++ % NOTIFY_ID_SPAN);
        PendingIntent pending = PendingIntent.getActivity(ctx, notifyId, intent, flags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, channelId)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pending);
        if (alert) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH);
        } else {
            builder.setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true);
        }
        manager.notify(notifyId, builder.build());
    }
}
