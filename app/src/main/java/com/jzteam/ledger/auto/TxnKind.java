package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;

/**
 * 交易性质判定：消费 / 退款 / 转账 / 红包 / 收款。
 * <p>
 * 判定顺序很重要，越具体的越先匹配：
 * 「退款」优先于「收款」（退款通知里常同时出现「已退回到你的账户」），
 * 「红包」优先于「转账」（微信红包被退回时文案里两者都有）。
 */
public final class TxnKind {

    private TxnKind() {
    }

    /** 退款：原路退回、退款成功、退货退款 */
    private static final String[] REFUND_WORDS = {"退款", "退货", "已退回", "原路退回", "已原路退回"};

    /** 红包：发出/收到红包 */
    private static final String[] REDPACKET_WORDS = {"红包"};

    /** 转账：转账、已收款、待收款 */
    private static final String[] TRANSFER_WORDS = {"转账", "已收款", "待收款", "已存入零钱"};

    /** 收款（经营性收入）：收款到账、收款成功 */
    private static final String[] COLLECTION_WORDS = {"收款到账", "收款成功", "已收款", "到账"};

    /** 收入语境：没有明确交易性质但钱是进来的 */
    private static final String[] INCOME_WORDS = {"收入", "入账", "收到"};

    /** 支付语境：用于区分「这是不是一笔真实支付」 */
    private static final String[] PAY_WORDS = {
            "支付成功", "付款成功", "已支付", "已付款", "支付", "付款", "消费", "扣款",
            "交易成功", "收款", "到账", "退款", "转账", "红包", "账单支付"
    };

    /** 失败/取消/处理中：这些文案里往往也带金额，但绝不能入账 */
    private static final String[] FAILURE_WORDS = {
            "支付失败", "付款失败", "交易失败", "扣款失败", "支付超时", "交易超时",
            "交易关闭", "订单已取消", "已取消", "支付已取消", "退款中", "退款处理中",
            "退款申请", "待支付", "等待支付"
    };

    /**
     * 判断通知是不是一笔真实交易。
     * <p>
     * 不能只靠包名，也不能只要出现「支付」二字就算——微信里有大量「支付设置已更新」
     * 「账单分期提醒」这类非交易通知。
     */
    public static boolean looksLikeTransaction(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        // 失败/取消/处理中优先：这类文案通常也带「支付」「金额」，先判否定再判肯定
        for (String w : FAILURE_WORDS) {
            if (text.contains(w)) {
                return false;
            }
        }
        boolean pay = false;
        for (String w : PAY_WORDS) {
            if (text.contains(w)) {
                pay = true;
                break;
            }
        }
        if (!pay) {
            return false;
        }
        // 月度账单、还款提醒、额度调整、账单分期这些是账户信息，不是单笔交易
        String[] notTxn = {"本月账单", "月度账单", "账单已出", "账单分期", "还款提醒", "请及时还款",
                "额度调整", "提额", "开通成功", "签约成功", "免密支付已", "扣款顺序",
                "验证码", "校验码", "动态码", "支付密码", "安全提醒", "登录提醒"};
        for (String w : notTxn) {
            if (text.contains(w)) {
                return false;
            }
        }
        return true;
    }

    /** 交易性质，返回 Bill.KIND_* */
    public static int detectKind(String text) {
        if (text == null) {
            return Bill.KIND_NORMAL;
        }
        if (containsAny(text, REFUND_WORDS)) {
            return Bill.KIND_REFUND;
        }
        if (containsAny(text, REDPACKET_WORDS)) {
            return Bill.KIND_REDPACKET;
        }
        if (containsAny(text, TRANSFER_WORDS)) {
            // 「已收款」属于收款，不该归到转账
            if (text.contains("收款") && !text.contains("转账")) {
                return Bill.KIND_COLLECTION;
            }
            return Bill.KIND_TRANSFER;
        }
        if (containsAny(text, COLLECTION_WORDS) || looksLikeCollection(text)) {
            return Bill.KIND_COLLECTION;
        }
        return Bill.KIND_NORMAL;
    }

    /**
     * 「你已成功收款200元 来自李四」这类收款通知。
     * <p>
     * 不能只要出现「收款」就算收款：付款通知里常带「收款方：全家便利店」，
     * 那是支出不是收入。所以要求「收款」与成功/到账语境同时出现，且排除收款方/收款人。
     */
    private static boolean looksLikeCollection(String text) {
        if (!text.contains("收款")) {
            return false;
        }
        if (text.contains("收款方") || text.contains("收款人") || text.contains("转账")) {
            return false;
        }
        return text.contains("收款成功") || text.contains("成功收款")
                || text.contains("已收款") || text.contains("收款到账")
                || text.contains("收到") || (text.contains("收款") && text.contains("到账"));
    }

    /**
     * 收支方向。
     * <p>
     * 退款一律记为支出侧（金额在统计时按负数抵消原支出），这样「支出 100、退款 30」
     * 得到的净支出是 70，而不是「支出 100 + 收入 30」两条互不相干的记录。
     */
    public static int detectType(String text, int kind) {
        if (kind == Bill.KIND_REFUND) {
            return Bill.TYPE_EXPENSE;
        }
        if (kind == Bill.KIND_REDPACKET || kind == Bill.KIND_TRANSFER) {
            // 收到 / 收款 → 进账；发出 / 付款 → 出账
            if (text != null && (text.contains("收到") || text.contains("收款")
                    || text.contains("已存入") || text.contains("入账"))) {
                return Bill.TYPE_INCOME;
            }
            return Bill.TYPE_EXPENSE;
        }
        if (kind == Bill.KIND_COLLECTION) {
            return Bill.TYPE_INCOME;
        }
        if (text != null) {
            for (String w : INCOME_WORDS) {
                if (text.contains(w)) {
                    return Bill.TYPE_INCOME;
                }
            }
            // 「退款」已在上面处理，这里只剩普通支出
        }
        return Bill.TYPE_EXPENSE;
    }

    private static boolean containsAny(String text, String[] words) {
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }
}
