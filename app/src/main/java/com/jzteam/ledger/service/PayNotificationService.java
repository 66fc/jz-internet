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
    private static final String CHANNEL_NAME = "自动记账提醒";

    private static final Pattern AMOUNT = Pattern.compile("[¥￥]\\s*(\\d{1,7}(?:\\.\\d{1,2})?)");

    private static String lastKey;
    private static long lastAt;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return;
        }
        String pkg = sbn.getPackageName();
        if (!PKG_WECHAT.equals(pkg) && !PKG_ALIPAY.equals(pkg)) {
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

        String key = amount + "|" + income;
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
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("检测到微信 / 支付宝支付后提醒记一笔");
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
        PendingIntent pending = PendingIntent.getActivity(this, 1, intent, flags);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_row_notify)
                .setContentTitle((income ? "检测到收入 " : "检测到支出 ") + "¥" + amount)
                .setContentText(note + " · 点一下记进小账本")
                .setStyle(new NotificationCompat.BigTextStyle().bigText(note))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();

        manager.notify(1001, notification);
    }

    private String text(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }
}
