package com.jzteam.ledger.server.web;

import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单机内存限流：按「IP + 接口」在固定时间窗口内计数，超限抛 429。
 *
 * <h3>为什么需要</h3>
 * 注册和登录接口是唯一不需要令牌就能调的入口。不限流的话：
 * <ul>
 *   <li>攻击者可以无限注册，MySQL 被垃圾账号塞满，2G 小机器的磁盘和内存都会被撑爆；</li>
 *   <li>可以对某个账号无限试密码（BCrypt 单次校验几十毫秒，弱密码仍可能被跑出来）。</li>
 * </ul>
 *
 * <h3>为什么是「单机内存」而不是 Redis</h3>
 * 这个服务只跑一个实例（宝塔里的一个 jar），没有多节点共享计数的问题。
 * 引 Redis 会多一个运维依赖和故障点，对课程项目是负收益。
 * 换成多实例部署时，这里的计数会各算各的——那时才需要换成 Redis。
 *
 * <h3>实现要点</h3>
 * <ul>
 *   <li>固定窗口而不是滑动窗口：实现简单、内存占用小，对防爆破这个场景足够</li>
 *   <li>key = 接口标识 + 客户端 IP，避免不同用户互相影响</li>
 *   <li>带定期清理：条目过期后要删掉，否则攻击者换 IP 就能把 Map 撑爆</li>
 *   <li>清理阈值判断只在访问时触发（惰性清理），不额外开线程</li>
 * </ul>
 */
@Component
public class RateLimiter {

    /** 注册/登录：每分钟最多几次。正常用户几乎不可能触发，只挡自动化脚本 */
    public static final int AUTH_MAX_PER_MINUTE = 10;
    /** 同步：每分钟次数。手动点同步远达不到这个量 */
    public static final int SYNC_MAX_PER_MINUTE = 60;
    /** 心跳：正常 60 秒一次；给切网重报留余量，20 次/分钟足够 */
    public static final int PRESENCE_MAX_PER_MINUTE = 20;

    private static final long WINDOW_MS = 60_000L;
    /** 条目超过这个数就顺手清一遍过期数据，防止内存无限涨 */
    private static final int CLEANUP_THRESHOLD = 5000;

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /** 一个时间窗口内的计数 */
    private static class Window {
        final AtomicInteger count = new AtomicInteger(0);
        volatile long startAt;

        Window(long now) {
            this.startAt = now;
        }
    }

    /**
     * 放行返回，超限抛 {@link ApiException}（429）。
     *
     * @param key 限流键，通常是「接口名 + IP」
     * @param max 窗口内允许的最大次数
     */
    public void check(String key, int max) {
        long now = System.currentTimeMillis();
        Window window = windows.compute(key, (k, old) -> {
            if (old == null || now - old.startAt >= WINDOW_MS) {
                return new Window(now);  // 新窗口，计数从 0 开始
            }
            return old;
        });

        int current = window.count.incrementAndGet();
        if (current > max) {
            long remain = WINDOW_MS - (now - window.startAt);
            long seconds = Math.max(1, (remain + 999) / 1000);
            throw new ApiException(429,
                    "操作太频繁，请 " + seconds + " 秒后再试");
        }

        // 惰性清理：条目多了才扫一遍，不额外开线程
        if (windows.size() > CLEANUP_THRESHOLD) {
            cleanup(now);
        }
    }

    /** 删掉已经过期的窗口。清理期间新请求照常走 compute，不影响正确性 */
    private void cleanup(long now) {
        Iterator<Map.Entry<String, Window>> it = windows.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Window> entry = it.next();
            if (now - entry.getValue().startAt >= WINDOW_MS) {
                it.remove();
            }
        }
    }

    /** 当前条目数，监控用 */
    public int size() {
        return windows.size();
    }
}
