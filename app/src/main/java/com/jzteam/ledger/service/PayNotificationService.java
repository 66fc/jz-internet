package com.jzteam.ledger.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;

import com.jzteam.ledger.AddBillActivity;
import com.jzteam.ledger.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付通知监听：只读取微信 / 支付宝的支付通知，提取金额后弹一条「记一笔」提醒。
 *
 * 范围严格限定：
 * - 只处理 com.tencent.mm 与 com.eg.android.AlipayGphone 两个包名的通知；
 * - 只读标题/正文，不读其它字段，不写入磁盘，不上传；
 * - 用户不开「通知使用权」时本服务完全不工作。
 */
public class PayNotificationService extends NotificationListenerService {

    private static final String PKG_WECHAT = "com.tencent.mm";
    private static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";

    private static final String CHANNEL_ID = "pay_capture";

    private static final Pattern AMOUNT = Pattern.compile("[¥￥]\\s*(\\d{1,7}(?:\\.\\d{1,2})?)");

    private static String lastKey;
    private static long lastAt;
    /** 提醒通知的 id 基数：每笔支付一条，不再互相覆盖 */
    private static final int NOTIFY_ID_BASE = 1001;
    private static final int NOTIFY_ID_SPAN = 1000;
    private static int notifySeq;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return;
        }
        String pkg = sbn.getPackageName();
        if (!PKG_WECHAT.equals(pkg) && !PKG_ALIPAY.equals(pkg)) {
            return;
        }
        // 常驻通知（ongoing）与微信的 summary 通知不是单笔交易，
        // 不滤掉会对同一笔支付反复提醒
        if (sbn.isOngoing() || (sbn.getNotification().flags
                & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) {
            return;
        }
        String title = text(extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = text(extras.getCharSequence(Notification.EXTRA_TEXT));
        String big = text(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        String content = (title + " " + body + " " + big).trim();

        if (!looksLikePayment(content)) {
            return;
        }
        Matcher matcher = AMOUNT.matcher(content);
        if (!matcher.find()) {
            return;
        }
        String amount = matcher.group(1);
        boolean income = content.contains("收款")
                || content.contains("到账")
                || content.contains("退款")
                || content.contains("收入");

        // 去重 key 必须带上通知自身的标识：
        // 原来只用「金额|是否收入」，用户连着付两笔 25 元，第二笔会被当成重复丢掉。
        // sbn.getKey() 是系统给每条通知的唯一 key，同一条通知被系统重发（更新内容）时
        // key 不变，仍能正确去重；两笔不同的支付 key 不同，不会误杀。
        String key = sbn.getKey() + "|" + amount + "|" + income;
        long now = System.currentTimeMillis();
        if (key.equals(lastKey) && now - lastAt < 60_000L) {
            return;
        }
        lastKey = key;
        lastAt = now;

        remind(amount, title.isEmpty() ? body : title, income);
    }

    private boolean looksLikePayment(String content) {
        boolean pay = content.contains("支付成功") || content.contains("付款成功")
                || content.contains("已支付") || content.contains("收款")
                || content.contains("到账") || content.contains("退款");
        return pay && !content.contains("账单") && !content.contains("提醒还款");
    }

    private void remind(String amount, String note, boolean income) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.pay_capture_channel_name),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(getString(R.string.pay_capture_channel_desc));
            manager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, AddBillActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra(AddBillActivity.EXTRA_PREFILL_AMOUNT, amount);
        intent.putExtra(AddBillActivity.EXTRA_PREFILL_NOTE, note);
        intent.putExtra(AddBillActivity.EXTRA_PREFILL_TYPE,
                income ? com.jzteam.ledger.db.Bill.TYPE_INCOME : com.jzteam.ledger.db.Bill.TYPE_EXPENSE);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        // 每笔支付一条独立通知：原来固定用 1001，多笔支付会互相覆盖，
        // 用户只看得见最新一条，前面的提醒直接丢了
        int notifyId = NOTIFY_ID_BASE + (notifySeq++ % NOTIFY_ID_SPAN);
        PendingIntent pending = PendingIntent.getActivity(this, notifyId, intent, flags);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_row_notify)
                .setContentTitle(getString(
                        income ? R.string.pay_capture_title_income : R.string.pay_capture_title_expense,
                        amount))
                .setContentText(getString(R.string.pay_capture_text, note))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(note))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();

        manager.notify(notifyId, notification);
    }

    private String text(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }
}
