package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信 / 支付宝共用的解析骨架。
 * <p>
 * 两家的通知差异主要在「订单号字段名」和「商户句式」，其余（金额提取、交易性质、
 * 时间兜底、置信度打分）完全一致，所以放在这里；子类只覆写渠道相关的部分。
 */
abstract class AbstractPaymentParser implements NotificationParser {

    /** 订单号 / 凭证号：有它就能和官方账单精确对上 */
    protected abstract String[] orderPatterns();

    /** 商户提取的渠道特有补充规则，默认走通用规则 */
    protected String merchantOf(String title, String text) {
        return MerchantExtractor.extract(title, text);
    }

    /** 交易时间是否可以直接从通知里取（微信一般不写，支付宝偶尔带） */
    protected long txnTimeOf(String text, long postedAt) {
        return postedAt;
    }

    @Override
    public ParsedTxn parse(String title, String text, long postedAt) {
        ParsedTxn txn = new ParsedTxn();
        txn.pkg = packageName();
        txn.sourceName = sourceName();
        txn.title = title == null ? "" : title;
        txn.text = text == null ? "" : text;
        txn.txnTime = txnTimeOf(txn.text, postedAt);
        // 解析器拿不到明确时间时会原样返回 postedAt；1 秒内视为「没有真实交易时间」
        txn.timeInferred = Math.abs(txn.txnTime - postedAt) < 1000L;

        String all = txn.title + " " + txn.text;

        // 1. 金额：多候选打分，排除优惠/余额/原价语境
        AmountParser.Result amount = AmountParser.parse(all);
        txn.amountFen = amount.fen;
        txn.amountRaw = amount.raw;
        if (!amount.ok()) {
            txn.confidence = 0;
            txn.addEvidence("未提取到金额");
            return txn;
        }

        // 2. 交易性质与收支方向
        txn.kind = TxnKind.detectKind(all);
        txn.type = TxnKind.detectType(all, txn.kind);

        // 3. 商户：显式字段 > 标题 > 「向X付款」，渠道名一律排除
        String merchant = merchantOf(txn.title, txn.text);
        if (merchant != null) {
            merchant = MerchantExtractor.stripChannel(merchant);
        }
        txn.merchant = MerchantExtractor.isUsable(merchant) ? merchant : null;

        // 4. 订单号
        txn.orderNo = findOrderNo(txn.text);

        // 5. 置信度
        txn.confidence = score(txn, amount);
        return txn;
    }

    /**
     * 置信度打分：以 100 为起点按证据强弱扣分。
     * <p>
     * 门槛的意义在于「不确定就不要自动写账」——自动记账最贵的事故不是漏记，
     * 而是悄悄记错一笔还进了统计。
     */
    private int score(ParsedTxn txn, AmountParser.Result amount) {
        int score = 100;
        if (!amount.labeled) {
            score -= 18;
            txn.addEvidence("金额非「实付/付款金额」标签");
        }
        if (amount.suspicious) {
            score -= 15;
            txn.addEvidence("文案含多个金额，取值存疑");
        }
        if (txn.merchant == null) {
            // 转账/红包/收款本来就没有「商户」，缺它不影响判断金额与性质，
            // 只是少点佐证；普通消费缺商户才是真问题（不知道钱花给谁了）。
            boolean needsMerchant = txn.kind == Bill.KIND_NORMAL || txn.kind == Bill.KIND_REFUND;
            score -= needsMerchant ? 28 : 5;
            txn.addEvidence("未识别到商户");
        }
        if (txn.kind == Bill.KIND_NORMAL) {
            // 没有明确的退款/转账/红包/收款语义，靠默认值当消费，可信度天然低一点
            String all = txn.title + " " + txn.text;
            boolean strong = all.contains("支付成功") || all.contains("付款成功")
                    || all.contains("交易成功") || all.contains("已支付") || all.contains("消费")
                    || all.contains("支付凭证") || all.contains("付款给");
            if (!strong) {
                score -= 15;
                txn.addEvidence("缺少明确的「支付成功」语义");
            }
        }
        if (txn.text.length() > 160) {
            // 组通知（多笔合并）拼出来的长文本：很可能只取到了其中一笔的金额
            score -= 20;
            txn.addEvidence("疑似组通知，可能含多笔");
        }
        if (txn.orderNo != null) {
            score += 5;
            txn.addEvidence("有订单号");
        }
        if (score > 100) {
            score = 100;
        }
        if (score < 0) {
            score = 0;
        }
        return score;
    }

    /** 按渠道的字段名找订单号 */
    protected String findOrderNo(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        for (String pattern : orderPatterns()) {
            Matcher m = Pattern.compile(pattern).matcher(text);
            if (m.find()) {
                String no = m.group(1).trim();
                if (no.length() >= 8) {
                    return no;
                }
            }
        }
        return null;
    }
}
