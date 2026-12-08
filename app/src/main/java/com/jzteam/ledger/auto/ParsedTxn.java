package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条通知解析出来的交易。解析层与入账层之间的唯一数据契约。
 * <p>
 * 刻意做成「纯数据 + 证据」，不含任何数据库或 Context 依赖：
 * 这样整个解析流程可以在 JVM 单元测试里跑，不需要真机、不需要微信真实通知。
 */
public class ParsedTxn {

    /** 来源包名 */
    public String pkg;
    /** 来源名称（微信支付 / 支付宝 / 截图），落库时写进备注便于追溯 */
    public String sourceName;
    /** 账单来源，见 Bill.SOURCE_*；默认通知来源 */
    public int billSource = Bill.SOURCE_NOTIFY;
    /** 系统给这条通知的唯一 key（StatusBarNotification.getKey()） */
    public String notifKey;
    public String title = "";
    public String text = "";

    /** 金额（分）；<=0 表示解析失败 */
    public long amountFen;
    public String amountRaw = "";
    /** 商户；null 表示识别不出（会进待确认） */
    public String merchant;
    /** Bill.TYPE_* */
    public int type = Bill.TYPE_EXPENSE;
    /** Bill.KIND_* */
    public int kind = Bill.KIND_NORMAL;
    /** 交易时间（毫秒）；通知自带时间优先，否则用通知到达时间 */
    public long txnTime;
    /**
     * 交易时间是否为推断值。
     * <p>
     * true 表示通知里没写时间，txnTime 实际是「通知到达时间」。去重层必须知道这件事：
     * 推断时间参与指纹会让同一笔交易的两次推送因为到达时刻不同而永远判不出重复。
     */
    public boolean timeInferred = true;
    /** 官方订单号 / 凭证号，拿得到就去重与对账优先用它 */
    public String orderNo;

    /** 0-100，低于阈值进待确认 */
    public int confidence;
    /** 置信度扣分/加分理由，待确认页原样展示给用户 */
    public final List<String> evidence = new ArrayList<>();

    public boolean ok() {
        return amountFen > 0;
    }

    public void addEvidence(String item) {
        if (item != null && !item.isEmpty() && !evidence.contains(item)) {
            evidence.add(item);
        }
    }

    /** 证据拼成一行，落库到 fail_reason / 待确认说明 */
    public String evidenceText() {
        StringBuilder sb = new StringBuilder();
        for (String item : evidence) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item);
        }
        return sb.toString();
    }
}
