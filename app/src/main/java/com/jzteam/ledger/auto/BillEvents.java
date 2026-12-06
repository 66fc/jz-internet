package com.jzteam.ledger.auto;

import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 账单变更的进程内通知。
 * <p>
 * 为什么需要它：自动入账发生在后台线程、由系统回调驱动，界面完全不知情。原来只有
 * {@code onResume} 才会 {@code refreshAll()}，于是「应用一直开着（分屏 / 悬浮窗 / 刚下拉完通知栏）」
 * 这种情况下，钱已经记进去了，首页数字却停在旧值——用户会以为漏记了又重新记一笔。
 * </p>
 * <p>
 * 不用 LocalBroadcastManager：那要多引一个依赖，而这里只需要「有人在后台插了账」这一个信号。
 * 也不直接持有 Activity：监听者自己注册、自己注销，避免生命周期泄漏。
 * </p>
 */
public final class BillEvents {

    /** 账单发生变化（新增 / 改状态 / 退款关联）；回调总在主线程 */
    public interface Listener {
        void onBillsChanged();
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /**
     * 合并短时间内的多次变更：一笔支付可能连着触发「事件落库 + 账单落库 + 退款回填」，
     * 每次都刷新界面没有意义，攒一下只刷一次。
     */
    private static final long COALESCE_MS = 200L;

    private static final Runnable DISPATCH = new Runnable() {
        @Override
        public void run() {
            dispatchPending = false;
            for (Listener l : LISTENERS) {
                l.onBillsChanged();
            }
        }
    };

    private static boolean dispatchPending;

    private BillEvents() {
    }

    public static void register(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void unregister(Listener listener) {
        LISTENERS.remove(listener);
        if (LISTENERS.isEmpty()) {
            // 界面都走了就别再排队刷新了，晚点重新注册时自然会读最新数据
            MAIN.removeCallbacks(DISPATCH);
            dispatchPending = false;
        }
    }

    /** 可在任意线程调用 */
    public static void notifyChanged() {
        if (LISTENERS.isEmpty()) {
            return;
        }
        if (dispatchPending) {
            return;
        }
        dispatchPending = true;
        MAIN.postDelayed(DISPATCH, COALESCE_MS);
    }
}
