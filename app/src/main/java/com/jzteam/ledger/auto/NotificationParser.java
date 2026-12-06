package com.jzteam.ledger.auto;

/**
 * 通知解析适配器。
 * <p>
 * 微信和支付宝的通知结构会变（模板改版、字段挪位置、新增交易类型），
 * 把解析收在一个接口后面，改版时只需要换实现，不用碰服务、去重、入账、界面。
 */
public interface NotificationParser {

    /** 该适配器负责的应用包名 */
    String packageName();

    /** 来源展示名，如「微信支付」「支付宝」 */
    String sourceName();

    /**
     * 解析一条通知。
     *
     * @param title    通知标题（已拼接）
     * @param text     通知正文（已由服务层把 EXTRA_TEXT / BIG_TEXT / TEXT_LINES / MESSAGES 拼好）
     * @param postedAt 通知到达时间（毫秒）。微信支付通知一般不带交易时间，用它兜底
     * @return 解析结果；无法解析时返回 amountFen<=0 的对象，由上层记失败事件
     */
    ParsedTxn parse(String title, String text, long postedAt);
}
