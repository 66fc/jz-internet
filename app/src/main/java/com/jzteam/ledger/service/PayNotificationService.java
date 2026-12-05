package com.jzteam.ledger.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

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
 *
 * 取文本为什么要读这么多字段：
 * 通知的正文并不总在 EXTRA_TEXT 里。微信把多笔支付合并成一条组通知时，
 * 每条消息的正文（含金额）只存在于 MessagingStyle 的 EXTRA_MESSAGES；
 * 支付宝的部分通知把金额放在 EXTRA_TEXT_LINES。原来只读 TITLE/TEXT/BIG_TEXT，
 * 这些形态全都匹配不到，表现就是「开了通知记账但从来不动」。
 */
public class PayNotificationService extends NotificationListenerService {

    private static final String TAG = "PayNotify";

    private static final String PKG_WECHAT = "com.tencent.mm";
    private static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";

    private static final String CHANNEL_ID = "pay_capture";

    /** 带货币符号：￥25 / ¥25.00 */
    private static final Pattern AMOUNT_PREFIX = Pattern.compile("[¥￥]\\s*(\\d{1,7}(?:\\.\\d{1,2})?)");
    /**
     * 带「元」后缀：25.00元 / 25元。
     * 支付宝与不少微信模板只写「你已成功付款25.00元」，没有货币符号，
     * 只认 ¥ 会漏掉大部分真实通知。
     */
    private static final Pattern AMOUNT_SUFFIX = Pattern.compile("(\\d{1,7}(?:\\.\\d{1,2})?)\\s*元");

    private static String lastKey;
    private static long lastAt;
    /** 提醒通知的 id 基数：每笔支付一条，不再互相覆盖 */
    private static final int NOTIFY_ID_BASE = 1001;
    private static final int NOTIFY_ID_SPAN = 1000;
    private static int notifySeq;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        // 服务连上时打一条：排查「通知使用权给了但没反应」时，先看有没有这行
        Log.i(TAG, "通知监听已连接");
        // 记下来给界面用：部分 ROM 读系统设置读不到已授权状态，但服务连上就是铁证
        new com.jzteam.ledger.util.Prefs(this).setNotifyListenerConnected(true);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "通知监听已断开");
        new com.jzteam.ledger.util.Prefs(this).setNotifyListenerConnected(false);
    }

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

        String content = collectText(sbn.getNotification());
        if (content.isEmpty()) {
            return;
        }

        if (!looksLikePayment(content)) {
            Log.d(TAG, pkg + " 通知不像支付，跳过");
            return;
        }
        String amount = findAmount(content);
        if (amount == null) {
            // 命中支付关键词但没取出金额：打出来，方便对着实际文案补规则
            Log.w(TAG, pkg + " 命中支付但无金额: " + content);
            return;
        }
        boolean income = content.contains("收款")
                || content.contains("到账")
                || content.contains("退款")
                || content.contains("收入")
                || content.contains("转入");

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

        Log.i(TAG, pkg + " 识别到支付: " + amount + (income ? "（收入）" : "（支出）"));
        remind(amount, content, income);
    }

    /**
     * 把通知里所有可能带正文的字段拼起来。
     * 顺序无所谓，后面只做 contains / 正则匹配。
     */
    private String collectText(Notification notification) {
        Bundle extras = notification.extras;
        if (extras == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        append(sb, extras.getCharSequence(Notification.EXTRA_TITLE));
        append(sb, extras.getCharSequence(Notification.EXTRA_TEXT));
        append(sb, extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        append(sb, extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        append(sb, extras.getCharSequence(Notification.EXTRA_INFO_TEXT));
        append(sb, extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT));

        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) {
            for (CharSequence line : lines) {
                append(sb, line);
            }
        }
        // MessagingStyle：微信把多笔支付合并成一条组通知时，每笔的正文只在这里
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (Parcelable p : messages) {
                if (p instanceof Bundle) {
                    append(sb, ((Bundle) p).getCharSequence("text"));
                }
            }
        }
        return sb.toString().trim();
    }

    private void append(StringBuilder sb, CharSequence cs) {
        if (cs == null) {
            return;
        }
        String s = cs.toString().trim();
        if (s.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(' ');
        }
        sb.append(s);
    }

    private boolean looksLikePayment(String content) {
        // 真实的支付通知文案并不统一：「支付成功」「付款成功」「你已成功付款25.00元」
        // 「微信支付凭证」「收款到账」「消费25.00元」都出现过，所以这里只要求出现
        // 支付/付款这类词根，具体是「成功付款」还是「付款成功」不再逐条枚举。
        boolean pay = content.contains("支付") || content.contains("付款")
                || content.contains("收款") || content.contains("到账")
                || content.contains("退款") || content.contains("消费")
                || content.contains("扣款") || content.contains("转账")
                || content.contains("红包");
        // 账单类通知是「本月账单一共多少」，不是单笔交易；还款提醒同理
        return pay && !content.contains("账单") && !content.contains("提醒还款");
    }

    /** 先找 ¥/￥ 前缀，再找「元」后缀；都没有就返回 null */
    private String findAmount(String content) {
        Matcher matcher = AMOUNT_PREFIX.matcher(content);
        if (matcher.find()) {
            return matcher.group(1);
        }
        matcher = AMOUNT_SUFFIX.matcher(content);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return null;
    }

    private void remind(String amount, String content, boolean income) {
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
        intent.putExtra(AddBillActivity.EXTRA_PREFILL_NOTE, noteOf(content));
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
                .setContentText(getString(R.string.pay_capture_text, noteOf(content)))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(noteOf(content)))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build();

        manager.notify(notifyId, notification);
    }

    /**
     * 备注：把通知原文压成一行、截短。
     * 原来直接用标题当备注，微信的通知标题往往只有「微信支付」四个字，
     * 记进账单后完全看不出是哪笔。
     */
    private String noteOf(String content) {
        String one = content.replaceAll("\\s+", " ").trim();
        int max = 40;
        return one.length() <= max ? one : one.substring(0, max);
    }
}
