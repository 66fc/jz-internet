package com.jzteam.ledger.accessibility;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.jzteam.ledger.BuildConfig;
import com.jzteam.ledger.auto.AutoPoster;
import com.jzteam.ledger.auto.BillEvents;
import com.jzteam.ledger.auto.DedupeGate;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.util.Prefs;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 可选的无障碍读屏通道，<b>默认关闭</b>。
 * <p>
 * 只做一件事：当白名单 App 的支付结果页出现在前台时，读一遍界面上的文字，
 * 交给 {@link A11yPaymentParser} 判断是不是一笔已完成的支付。它<b>不点击、不输入、
 * 不滚动、不截图</b>，也拿不到密码框的内容——遇到密码/验证码页直接整页放弃。
 * <p>
 * 三道闸门都必须打开才会读取：
 * <ol>
 *   <li>用户在 App 内读过风险说明并明确开启（{@link Prefs#isA11yEnabled()}）；</li>
 *   <li>系统无障碍服务本身已授权（由系统绑定即代表已授权）；</li>
 *   <li>当前事件来自微信 / 支付宝 / 云闪付。</li>
 * </ol>
 * 用户在设置里关掉开关时，API 24+ 会顺手 {@code disableSelf()}，让系统层面的开关也归位；
 * 即使系统仍保留授权，{@link #onAccessibilityEvent} 的第一行也会因为开关关闭直接返回。
 */
public class LedgerAccessibilityService extends AccessibilityService {

    /** 同一页面频繁触发 content changed，做个轻节流；支付结果页不会在半秒内变两次 */
    private static final long MIN_SCAN_INTERVAL_MS = 700;
    private static final String TAG = "JZLedgerA11y";
    /** 单次最多遍历多少节点，防止超长列表把主线程拖住 */
    private static final int MAX_NODES = 350;
    private static final int MAX_DEPTH = 12;

    private static WeakReference<LedgerAccessibilityService> running =
            new WeakReference<>(null);

    private Prefs prefs;
    private AutoPoster poster;
    private DedupeGate dedupe;
    private final Map<String, Long> lastScan = new HashMap<>();

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        prefs = new Prefs(this);
        poster = new AutoPoster(this);
        dedupe = new DedupeGate();
        running = new WeakReference<>(this);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "service connected");
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            handleEvent(event);
        } catch (Throwable ignored) {
            // 无障碍服务崩溃会被系统直接关掉，任何异常都只能吞掉
        }
    }

    private void handleEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) {
            return;
        }
        String pkg = event.getPackageName().toString();
        if (!A11yPaymentParser.supports(pkg)) {
            return;
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "event " + pkg + " type=" + event.getEventType());
        }
        if (prefs == null) {
            prefs = new Prefs(this);
        }
        // 第一道闸门：用户没开就一个字都不读
        if (!prefs.isA11yEnabled()) {
            return;
        }
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        Long last = lastScan.get(pkg);
        if (last != null && now - last < MIN_SCAN_INTERVAL_MS) {
            return;
        }
        lastScan.put(pkg, now);

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }
        Collected collected = collect(root);
        if (collected.passwordSeen || collected.texts.isEmpty()) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "collect skip texts=" + collected.texts.size() + " pwd=" + collected.passwordSeen);
            }
            return;
        }
        ParsedTxn txn = A11yPaymentParser.parse(pkg, collected.texts, System.currentTimeMillis());
        if (txn == null) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parse=null texts=" + collected.texts.size());
            }
            return;
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parse ok conf=" + txn.confidence + " type=" + txn.type + " kind=" + txn.kind);
        }
        prefs.markA11yEvent();

        if (dedupe == null) {
            dedupe = new DedupeGate();
        }
        // 与通知共用同一套三层去重：读屏比通知晚几秒时不能再记一笔
        DedupeGate.Decision decision = dedupe.check(txn, prefs.getUsername());
        if (decision.duplicate) {
            return;
        }
        AutoPoster.Result posted = poster.post(txn);
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "post state=" + posted.state + " bill=" + (posted.billUuid != null)
                    + " reason=" + posted.reason);
        }
        if (posted.billUuid != null) {
            prefs.markA11yPosted();
            BillEvents.notifyChanged();
        }
    }

    /** 广度优先收集可见文本；一旦发现密码框就整页放弃 */
    private Collected collect(AccessibilityNodeInfo root) {
        Collected out = new Collected();
        ArrayDeque<NodeDepth> queue = new ArrayDeque<>();
        queue.add(new NodeDepth(root, 0));
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_NODES) {
            NodeDepth item = queue.poll();
            AccessibilityNodeInfo node = item.node;
            visited++;
            if (node == null) {
                continue;
            }
            if (node.isPassword()) {
                out.passwordSeen = true;
                return out;
            }
            CharSequence text = node.getText();
            if (text != null) {
                out.add(text.toString());
            }
            CharSequence desc = node.getContentDescription();
            if (desc != null) {
                out.add(desc.toString());
            }
            if (item.depth >= MAX_DEPTH) {
                continue;
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(new NodeDepth(child, item.depth + 1));
                }
            }
        }
        return out;
    }

    @Override
    public void onInterrupt() {
        // 没有常驻任务，无需中断
    }

    @Override
    public void onDestroy() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "service destroyed");
        }
        running = new WeakReference<>(null);
        super.onDestroy();
    }

    /** 服务是否正在运行；设置页用来显示「已开启/未开启」 */
    public static boolean isRunning() {
        return running.get() != null;
    }

    /**
     * 用户关掉开关时调用：API 24+ 直接把系统里的无障碍开关也关掉，
     * 避免「App 里关了、系统还在跑」的错觉。低版本只能靠 prefs 闸门立即停止读取。
     */
    public static void disableIfRunning() {
        LedgerAccessibilityService service = running.get();
        if (service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            service.disableSelf();
        }
    }

    private static final class NodeDepth {
        final AccessibilityNodeInfo node;
        final int depth;

        NodeDepth(AccessibilityNodeInfo node, int depth) {
            this.node = node;
            this.depth = depth;
        }
    }

    private static final class Collected {
        final List<String> texts = new ArrayList<>();
        boolean passwordSeen;

        void add(String value) {
            String t = value.trim();
            if (!t.isEmpty() && (texts.isEmpty() || !texts.get(texts.size() - 1).equals(t))) {
                texts.add(t);
            }
        }
    }
}
