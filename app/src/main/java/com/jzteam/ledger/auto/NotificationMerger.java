package com.jzteam.ledger.auto;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;

/**
 * 采集层的「按通知 key 合并 + 延迟解析」。
 * <p>
 * 解决的是真机上最常见的误判：同一条支付通知会被系统更新两三次——
 * 先「支付中」，再「支付成功」，有时还会补一条带订单号的完整版。三次回调的
 * {@code StatusBarNotification.getKey()} 完全相同，正文却一次比一次完整。
 * 如果每次回调都立刻解析，就会出现「支付中」被当成失败丢弃、随后两条又各自入账的混乱。
 * <p>
 * 做法：以 key 为单位只保留一个待处理任务，新回调覆盖旧正文并<b>重置计时</b>，
 * 计时结束只处理一次。计时长度按来源区分（见 {@link AutoConfig#mergeDelayFor(String)}）。
 * <p>
 * 为什么不用 {@code Handler.postAtTime} 的 token 去取消：系统给的任务队列在进程内共享，
 * 用 {@code removeCallbacks} 需要持有同一个 Runnable 实例；这里把 Runnable 存在 map 里，
 * 覆盖时先移除旧的，语义最简单，也不会出现两个任务同时跑。
 */
public final class NotificationMerger {

    /** 合并完成后的交付回调，运行在合并线程（不是主线程） */
    public interface Sink {
        void deliver(String pkg, String notifKey, String title, String body, long postedAt);
    }

    private static volatile NotificationMerger instance;

    private final Handler handler;
    private final Map<String, Pending> pending = new HashMap<>();

    private static final class Pending {
        String pkg;
        String title;
        String body;
        long postedAt;
        Runnable task;
    }

    private NotificationMerger() {
        HandlerThread thread = new HandlerThread("notify-merge");
        thread.start();
        this.handler = new Handler(thread.getLooper());
    }

    public static NotificationMerger get() {
        if (instance == null) {
            synchronized (NotificationMerger.class) {
                if (instance == null) {
                    instance = new NotificationMerger();
                }
            }
        }
        return instance;
    }

    /**
     * 提交一条通知。同一 key 的旧任务会被取消，正文以最后一次为准。
     *
     * @param sink 真正解析 + 落库的回调，在合并线程执行，调用方不必再切线程
     */
    public void submit(final String pkg, final String notifKey, String title, String body,
                       long postedAt, final Sink sink) {
        if (sink == null) {
            return;
        }
        final String key = notifKey == null ? "" : notifKey;
        final long delay = Math.min(AutoConfig.MERGE_MAX_HOLD_MS, AutoConfig.mergeDelayFor(pkg));

        synchronized (pending) {
            Pending old = pending.get(key);
            if (old != null && old.task != null) {
                handler.removeCallbacks(old.task);
            }
            final Pending item = new Pending();
            item.pkg = pkg;
            item.title = title == null ? "" : title;
            item.body = body == null ? "" : body;
            item.postedAt = postedAt;
            item.task = new Runnable() {
                @Override
                public void run() {
                    Pending current;
                    synchronized (pending) {
                        current = pending.remove(key);
                    }
                    if (current == null) {
                        return;
                    }
                    sink.deliver(current.pkg, key, current.title, current.body, current.postedAt);
                }
            };
            pending.put(key, item);
            handler.postDelayed(item.task, delay);
        }
    }

    /** 当前待处理的任务数，诊断页可用 */
    public int pendingCount() {
        synchronized (pending) {
            return pending.size();
        }
    }

    /** 退出通知监听时丢弃所有待处理任务，避免服务销毁后还弹提醒 */
    public void clear() {
        synchronized (pending) {
            for (Pending item : pending.values()) {
                if (item.task != null) {
                    handler.removeCallbacks(item.task);
                }
            }
            pending.clear();
        }
    }

    /** 供测试判断当前线程是否是合并线程 */
    static boolean isMergeThread() {
        Looper looper = Looper.myLooper();
        return looper != null && "notify-merge".equals(looper.getThread().getName());
    }
}
