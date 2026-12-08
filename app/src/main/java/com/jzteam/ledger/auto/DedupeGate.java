package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 第二、三层去重的内存闸门（第一层「按通知 key 合并」在采集层完成）。
 * <p>
 * 为什么需要它：在 {@code AutoPoster} 之前，同一笔交易已经在账单表里留下候选，但
 * 「候选」要靠金额+商户+时间窗口去查，遇到<b>交易时间缺失</b>的通知时窗口无从谈起，
 * 两次完全一样的推送会各自生成一条待确认。这里用两层轻量结构先挡一次：
 *
 * <ul>
 *   <li><b>短窗口</b>：时间缺失时用「来源+方向+性质+商户+金额」做键，10 秒内重复即丢弃；</li>
 *   <li><b>指纹窗口</b>：完整指纹（含交易时间）120 秒内重复即丢弃，并与「上一条已入账指纹」直接比对，
 *       应对窗口语义不成立的连续重复（比如两条通知时间戳不同但实际是同一笔）。</li>
 * </ul>
 *
 * <p>边界说明：这是<b>进程内</b>去重，进程被杀后失效；数据库唯一索引、订单号复用、
 * 候选匹配仍然是跨进程的兜底，二者不互相替代。</p>
 *
 * <p>线程模型：全部方法 {@code synchronized}，监听回调与测试线程可安全并发调用。</p>
 */
public final class DedupeGate {

    /** 可注入的时钟，测试里用来跨窗口而不必真的 sleep */
    public interface Clock {
        long now();
    }

    /** 判定结果 */
    public static final class Decision {
        public final boolean duplicate;
        public final String reason;

        private Decision(boolean duplicate, String reason) {
            this.duplicate = duplicate;
            this.reason = reason;
        }

        static Decision accept() {
            return new Decision(false, null);
        }

        static Decision duplicate(String reason) {
            return new Decision(true, reason);
        }
    }

    private final long shortWindowMs;
    private final long fingerprintWindowMs;
    private final int capacity;
    private final Clock clock;

    /** 时间缺失场景的短窗口表：key -> 首次出现时间（插入序即时间序） */
    private final LinkedHashMap<String, Long> shortSeen = new LinkedHashMap<>();
    /** 指纹表：fingerprint -> 首次出现时间 */
    private final LinkedHashMap<String, Long> fingerprints = new LinkedHashMap<>();

    /** 上一条被接受（随后会尝试入账）的指纹，用于无窗口语义的连续重复 */
    private String lastAccepted;

    public DedupeGate() {
        this(AutoConfig.SHORT_WINDOW_MS, AutoConfig.FINGERPRINT_WINDOW_MS,
                AutoConfig.FINGERPRINT_CAPACITY, new Clock() {
                    @Override
                    public long now() {
                        return System.currentTimeMillis();
                    }
                });
    }

    public DedupeGate(long shortWindowMs, long fingerprintWindowMs, int capacity, Clock clock) {
        this.shortWindowMs = shortWindowMs;
        this.fingerprintWindowMs = fingerprintWindowMs;
        this.capacity = Math.max(8, capacity);
        this.clock = clock;
    }

    /**
     * 判定一条已解析交易是否应当被丢弃。
     * <p>
     * 注意：只有「准备入账」的交易才应该调用它；解析失败的通知不需要经过闸门，
     * 否则会把诊断日志里的失败事件也当成重复吞掉。
     */
    public synchronized Decision check(ParsedTxn txn) {
        return check(txn, "");
    }

    /**
     * 带账号作用域的判定。
     * <p>
     * 作用域参与指纹计算：换账号后的第一笔同商户同金额交易不应该被上一个账号的
     * 指纹当成重复丢掉。监听服务在每次处理时取当前登录账号传入。
     */
    public synchronized Decision check(ParsedTxn txn, String scope) {
        if (txn == null) {
            return Decision.accept();
        }
        long now = clock.now();
        prune(shortSeen, now, shortWindowMs);
        prune(fingerprints, now, fingerprintWindowMs);

        String fingerprint = fingerprint(txn, scope);
        // 时间缺失时只走 10 秒短窗口：这类通知没有可区分「两笔真实消费」的时间位，
        // 若同时套 120 秒指纹窗口，用户连着买两杯咖啡的第二杯会被吞掉。
        if (!txn.timeInferred) {
            if (lastAccepted != null && lastAccepted.equals(fingerprint)) {
                return Decision.duplicate("与上一条入账指纹完全相同");
            }
            if (fingerprints.containsKey(fingerprint)) {
                return Decision.duplicate("指纹在 " + (fingerprintWindowMs / 1000) + " 秒窗口内出现过");
            }
        }

        String shortKey = null;
        if (txn.timeInferred) {
            shortKey = shortKey(txn, scope);
            if (shortSeen.containsKey(shortKey)) {
                return Decision.duplicate("交易时间缺失，"
                        + (shortWindowMs / 1000) + " 秒内已有同商户同金额");
            }
        }

        // 接受：按有没有真实时间分别登记，供后续几条通知判重
        if (shortKey != null) {
            shortSeen.put(shortKey, now);
        } else {
            fingerprints.put(fingerprint, now);
            lastAccepted = fingerprint;
        }
        enforceCapacity(fingerprints);
        enforceCapacity(shortSeen);
        return Decision.accept();
    }

    /** 退出登录 / 切换账号时清空，避免上一个账号的指纹影响新账号 */
    public synchronized void reset() {
        shortSeen.clear();
        fingerprints.clear();
        lastAccepted = null;
    }

    /** 当前指纹表大小，供诊断页与测试观察容量上限是否生效 */
    public synchronized int fingerprintCount() {
        return fingerprints.size();
    }

    /**
     * 账单指纹：来源 + 方向 + 性质 + 商户 + 金额（+ 交易时间）。
     * <p>
     * 时间只在「明确来自通知」时参与：时间缺失（用到达时间兜底）时把它算进指纹，
     * 会让同一笔交易的两次推送因为毫秒级到达时间不同而永远判不出重复。
     */
    public static String fingerprint(ParsedTxn txn, String scope) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(scope == null ? "" : scope).append('#')
                .append(txn.pkg == null ? "" : txn.pkg).append('|')
                .append(txn.type).append('|')
                .append(txn.kind).append('|')
                .append(txn.merchant == null ? "" : txn.merchant).append('|')
                .append(txn.amountFen);
        if (!txn.timeInferred && txn.txnTime > 0) {
            sb.append('|').append(txn.txnTime);
        }
        return sb.toString();
    }

    /** 时间缺失时的短窗口键：不含来源时间，只含业务字段 */
    public static String shortKey(ParsedTxn txn, String scope) {
        StringBuilder sb = new StringBuilder(48);
        sb.append(scope == null ? "" : scope).append('#')
                .append(txn.pkg == null ? "" : txn.pkg).append('|')
                .append(txn.type).append('|')
                .append(txn.kind).append('|')
                .append(txn.merchant == null ? "" : txn.merchant).append('|')
                .append(txn.amountFen);
        return sb.toString();
    }

    /** 按时间清理过期条目；LinkedHashMap 插入序即时间序，遇到未过期即可停 */
    private static void prune(LinkedHashMap<String, Long> map, long now, long windowMs) {
        Iterator<Map.Entry<String, Long>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            if (now - entry.getValue() > windowMs) {
                it.remove();
            } else {
                break;
            }
        }
    }

    /** 容量上限：超了淘汰最旧的，保证长时间运行不无限增长 */
    private void enforceCapacity(LinkedHashMap<String, Long> map) {
        Iterator<Map.Entry<String, Long>> it = map.entrySet().iterator();
        while (map.size() > capacity && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** 供日志展示：这条交易属于哪一类（普通/退款/转账/红包/收款） */
    public static String kindLabel(int kind) {
        switch (kind) {
            case Bill.KIND_REFUND:
                return "退款";
            case Bill.KIND_TRANSFER:
                return "转账";
            case Bill.KIND_REDPACKET:
                return "红包";
            case Bill.KIND_COLLECTION:
                return "收款";
            default:
                return "消费";
        }
    }
}
