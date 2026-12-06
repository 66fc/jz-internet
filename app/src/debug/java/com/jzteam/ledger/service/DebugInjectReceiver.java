package com.jzteam.ledger.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import com.jzteam.ledger.R;
import com.jzteam.ledger.auto.Reconciler;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.BillImporter;
import com.jzteam.ledger.util.DbExecutor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

import java.util.ArrayList;
import java.util.List;

/**
 * 仅 debug 构建存在的测试注入器：构造一条结构真实的通知，喂给
 * {@link PayNotificationService#handleStatusBarNotification}。
 * <p>
 * 为什么不直接调 {@code NotifyRouter}：那会绕开服务的字段提取与过滤，而「组摘要是否被丢弃」
 * 「正文只在 EXTRA_TEXT_LINES / MessagingStyle 里能不能取到」恰恰是最容易在真机上翻车的点。
 * 这里构造真的 {@link StatusBarNotification}，走的是和系统回调完全相同的入口。
 * <p>
 * 安全性：本类与清单声明都只在 {@code src/debug} 源集里，release 包不包含该组件。
 * <p>
 * 用法（adb）。注意引号要双层转义，否则 adb shell 会按空格把正文截断：
 * <pre>
 * # 普通支付（正文在 EXTRA_TEXT）
 * adb shell am broadcast -n com.jzteam.ledger/.service.DebugInjectReceiver \
 *   -a com.jzteam.ledger.DEBUG_INJECT \
 *   --es pkg com.tencent.mm --es key s1 --es title "微信支付凭证" \
 *   --es text "\"付款给星巴克 23.00元\""
 *
 * # 支付宝式多行正文（金额只在 EXTRA_TEXT_LINES，lines 用 | 分隔）
 * ... --es pkg com.eg.android.AlipayGphone --es key s2 --es title "支付宝" \
 *   --es text "\"支付成功\"" --es lines "\"付款金额 23.00元|商户 星巴克\""
 *
 * # 微信 MessagingStyle（正文只在 EXTRA_MESSAGES，msgs 用 | 分隔）
 * ... --es msgs "\"付款给星巴克 23.00元\""
 *
 * # 组摘要 / 常驻通知（应被丢弃）
 * ... --es flags group        （或 ongoing）
 * </pre>
 */
public class DebugInjectReceiver extends BroadcastReceiver {

    private static final String TAG = "DebugInject";
    private static final String CHANNEL = "debug_inject";

    /** 与界面导入同一个上限，超了直接拒绝而不是截断解析 */
    private static final int IMPORT_MAX_BYTES = 8 * 1024 * 1024;

    @Override
    public void onReceive(Context context, Intent intent) {
        final String path = intent.getStringExtra("path");
        if (path != null && !path.isEmpty()) {
            // 绕过系统文件选择器的导入通道：选择器没法用 adb 自动化，
            // 而对账逻辑必须能被脚本反复跑（幂等、匹配、冲突）
            importFile(context.getApplicationContext(), path);
            return;
        }
        final String pkg = intent.getStringExtra("pkg");
        if (pkg == null) {
            Log.w(TAG, "缺少 pkg 参数");
            return;
        }
        final Context app = context.getApplicationContext();
        final String key = firstNonEmpty(intent.getStringExtra("key"), "debug-" + System.currentTimeMillis());
        final long at = intent.getLongExtra("at", System.currentTimeMillis());
        final String title = intent.getStringExtra("title");
        final String text = intent.getStringExtra("text");
        final String big = intent.getStringExtra("big");
        final List<String> lines = split(intent.getStringExtra("lines"));
        final List<String> msgs = split(intent.getStringExtra("msgs"));
        final String flags = firstNonEmpty(intent.getStringExtra("flags"), "");

        ensureChannel(app);
        Notification n = build(app, title, text, big, lines, msgs, flags);

        // StatusBarNotification 的构造需要 uid/id/tag，getKey() 由它们拼出来，
        // 所以「同一通知内容更新」要同 key、不同笔交易要不同 key，这里必须如实传。
        int id = Math.abs(key.hashCode() % 100000);
        // uid → userId 的换算是 uid = userId * 100000 + appId（AOSP 约定）；
        // UserHandle.getUserId(uid) 是 @hide 方法，调试代码里不反射它
        int userId = Process.myUid() / 100000;
        StatusBarNotification sbn = new StatusBarNotification(
                pkg, pkg, id, key, Process.myUid(), Process.myPid(),
                userId, n, Process.myUserHandle(), at);

        Log.i(TAG, "inject pkg=" + pkg + " key=" + key + " flags=" + flags
                + " lines=" + lines.size() + " msgs=" + msgs.size());
        // 直接走服务入口，与系统回调完全同一条路径（字段提取、组摘要过滤都在里面）
        PayNotificationService.handleStatusBarNotification(app, sbn);
    }

    /**
     * 跑一遍和界面完全相同的「解析 → 对账计划 → 执行」，结果打到日志。
     * 只在 debug 包存在。
     */
    private static void importFile(Context app, String path) {
        DbExecutor.io(() -> {
            String log;
            try (InputStream is = new FileInputStream(new File(path));
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > IMPORT_MAX_BYTES) {
                        Log.e(TAG, "import too large");
                        return;
                    }
                }
                byte[] data = bos.toByteArray();
                BillDao dao = new BillDao(app);
                BillImporter.Result parsed = BillImporter.isXlsx(data)
                        ? BillImporter.parseXlsx(data, dao.allExtIds())
                        : BillImporter.parse(BillImporter.decode(data), dao.allExtIds());
                Reconciler.Plan plan = Reconciler.plan(dao, parsed.bills,
                        parsed.dateFrom, parsed.dateTo);
                int parsedCount = parsed.bills.size();
                Reconciler.Result rr = Reconciler.apply(dao, plan);
                log = "source=" + parsed.source + " parsed=" + parsedCount
                        + " dup=" + parsed.duplicates + " skipped=" + parsed.skipped
                        + " | plan matched=" + plan.matched + " insert=" + plan.inserted
                        + " conflict=" + plan.conflicts
                        + " | applied matched=" + rr.matched + " inserted=" + rr.inserted
                        + " conflicts=" + rr.conflicts + " notifyOnly=" + rr.notifyOnly;
            } catch (Exception e) {
                log = "import failed: " + e.getClass().getSimpleName() + " " + e.getMessage();
            }
            Log.i(TAG, log);
        });
    }

    private static Notification build(Context ctx, String title, String text, String big,
                                      List<String> lines, List<String> msgs, String flags) {
        Notification.Builder b = newBuilder(ctx)
                .setSmallIcon(R.drawable.ic_row_notify)
                .setContentTitle(title == null ? "" : title)
                .setContentText(text == null ? "" : text)
                .setAutoCancel(true);

        if (big != null && !big.isEmpty()) {
            // BigTextStyle 同时会写 EXTRA_TEXT 与 EXTRA_BIG_TEXT（同一段正文出现两次），
            // 正好用来验证「同一通知里重复的正文不会造成重复入账」
            b.setStyle(new Notification.BigTextStyle().bigText(big));
        } else if (!lines.isEmpty()) {
            // InboxStyle 产出 EXTRA_TEXT_LINES —— 支付宝的部分通知就是这么给正文的
            Notification.InboxStyle style = new Notification.InboxStyle();
            for (String line : lines) {
                style.addLine(line);
            }
            b.setStyle(style);
        }

        Notification n = b.build();
        if (!msgs.isEmpty()) {
            // 手工塞 EXTRA_MESSAGES：解析侧只读每个 Bundle 的 "text"，形状与 MessagingStyle 一致。
            // 不用 MessagingStyle 本体是因为它要求 API 24+ 且 Person（API 28+），
            // 在 minSdk 21 的调试包上得不偿失。
            Bundle[] arr = new Bundle[msgs.size()];
            for (int i = 0; i < msgs.size(); i++) {
                arr[i] = messageBundle(msgs.get(i));
            }
            n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, arr);
        }
        if (flags.contains("group")) {
            // 组摘要：微信/支付宝把多笔合成一条时发的那条，不能当单笔交易
            n.flags |= Notification.FLAG_GROUP_SUMMARY;
        }
        if (flags.contains("ongoing")) {
            n.flags |= Notification.FLAG_ONGOING_EVENT;
        }
        return n;
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder newBuilder(Context ctx) {
        // minSdk 21：无参构造在 26 以下才是唯一选择
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, CHANNEL)
                : new Notification.Builder(ctx);
    }

    private static Bundle messageBundle(String text) {
        Bundle m = new Bundle();
        m.putCharSequence("text", text);
        m.putLong("time", System.currentTimeMillis());
        return m;
    }

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) {
            return;
        }
        NotificationChannel c = new NotificationChannel(CHANNEL, "debug", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(c);
    }

    private static List<String> split(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String s : raw.split("\\|")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String firstNonEmpty(String a, String b) {
        return a == null || a.isEmpty() ? b : a;
    }
}
