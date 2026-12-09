package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;

/**
 * 自动记账的可调参数集中在这里。
 * <p>
 * 为什么单独一个类：延迟、阈值、窗口这些数值会随机型、来源、通知模板变化，
 * 散落在服务、解析器、入账器里时，调一个值要翻四五个文件，调完还不知道改了哪几处。
 * <p>
 * 全部是编译期常量而不是运行时可改的配置项：这些值影响「记错账」的概率，
 * 不该被用户在设置里手滑改掉；需要灰度时改这里重新发版即可。
 */
public final class AutoConfig {

    private AutoConfig() {
    }

    // ==================== 采集层：延迟与合并 ====================

    /**
     * 通知到达后等多久再解析。
     * <p>
     * 支付通知经常先到一条「支付中」，几百毫秒后更新成「支付成功」；立刻解析会把中间态
     * 或者残缺正文当成交易。微信的模板最短，支付宝会补发第二条，云闪付的正文最慢补齐，
     * 所以按来源给不同延迟。
     */
    public static final long MERGE_DELAY_WECHAT_MS = 180L;
    public static final long MERGE_DELAY_ALIPAY_MS = 300L;
    public static final long MERGE_DELAY_UNIONPAY_MS = 420L;
    /** 未知来源的兜底延迟 */
    public static final long MERGE_DELAY_DEFAULT_MS = 300L;

    /** 同一个 notif_key 最多保留多久的待处理任务，防止极端情况下任务堆积 */
    public static final long MERGE_MAX_HOLD_MS = 2_000L;

    // ==================== 去重层：窗口与容量 ====================

    /** 第二层：交易时间缺失时，用「来源+方向+性质+商户+金额」判重的滑动窗口 */
    public static final long SHORT_WINDOW_MS = 10_000L;

    /** 第三层：账单指纹窗口。120 秒内相同指纹视为同一条通知的重复推送 */
    public static final long FINGERPRINT_WINDOW_MS = 120_000L;

    /** 指纹表容量上限，超出后淘汰最旧的条目，避免长期运行内存膨胀 */
    public static final int FINGERPRINT_CAPACITY = 256;

    // ==================== 入账层：置信度 ====================

    /**
     * 通知来源的自动入账门槛（0-100）。
     * <p>
     * 与 {@link #confidence01(int)} 的 0-1 语义对应：70 分 = 0.70。
     */
    public static final int AUTO_POST_CONFIDENCE = 70;

    /** 截图来源门槛更高：截图里没有订单号时宁可让用户确认一次 */
    public static final int SCREENSHOT_AUTO_CONFIDENCE = 85;

    /** 低于这个分数连待确认都不进，只留诊断日志 */
    public static final int PENDING_MIN_CONFIDENCE = 40;

    /** 候选匹配窗口：只用于「找可能是同一笔的账单」，不是合并依据 */
    public static final long MATCH_WINDOW_MS = 90_000L;

    /** 通知与截图互相找候选时放宽到 2 分钟 */
    public static final long CROSS_SOURCE_WINDOW_MS = 120_000L;

    /** 退款可以关联多久以内的原交易 */
    public static final long REFUND_MAX_AGE_MS = 30L * 24 * 3600 * 1000;

    /** 通知正文入库前的最大长度，超长截断，避免把整段聊天记录写进诊断表 */
    public static final int RAW_TEXT_MAX = 500;

    /** 按来源返回合并延迟 */
    public static long mergeDelayFor(String pkg) {
        if (WechatParser.PKG.equals(pkg)) {
            return MERGE_DELAY_WECHAT_MS;
        }
        if (AlipayParser.PKG.equals(pkg)) {
            return MERGE_DELAY_ALIPAY_MS;
        }
        if (UnionpayParser.PKG.equals(pkg)) {
            return MERGE_DELAY_UNIONPAY_MS;
        }
        return MERGE_DELAY_DEFAULT_MS;
    }

    /** 0-100 分转 0-1，便于和产品/验收文档里的置信度口径对齐 */
    public static float confidence01(int score) {
        if (score <= 0) {
            return 0f;
        }
        if (score >= 100) {
            return 1f;
        }
        return score / 100f;
    }

    /** 该性质是否应该计入收支统计（转账/红包不进统计） */
    public static boolean countsInStats(int kind) {
        return kind == Bill.KIND_NORMAL || kind == Bill.KIND_REFUND
                || kind == Bill.KIND_COLLECTION;
    }
}
