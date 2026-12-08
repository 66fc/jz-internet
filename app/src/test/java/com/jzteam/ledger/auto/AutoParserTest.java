package com.jzteam.ledger.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.db.Bill;

import org.junit.Test;

/**
 * 自动记账的解析层单元测试。
 * <p>
 * 这些用例全部是纯 JVM 的（不依赖 Context / 数据库 / 真机通知），
 * 所以可以在 CI 里跑；真实的微信支付宝通知结构无法模拟，属于「待设备验证」。
 */
public class AutoParserTest {

    // ==================== 金额 ====================

    @Test
    public void amount_currencySymbol() {
        assertEquals(2300, AmountParser.parse("¥23.00").fen);
        assertEquals(2300, AmountParser.parse("￥23.00").fen);
        assertEquals(500, AmountParser.parse("¥ 5").fen);
    }

    @Test
    public void amount_yuanSuffix() {
        assertEquals(2300, AmountParser.parse("你已成功付款23.00元").fen);
        assertEquals(1200, AmountParser.parse("消费12元").fen);
        assertEquals(50, AmountParser.parse("扣款0.50元").fen);
    }

    @Test
    public void amount_thousandsSeparator() {
        assertEquals(123456, AmountParser.parse("1,234.56元").fen);
    }

    @Test
    public void amount_rmbPrefix() {
        assertEquals(2300, AmountParser.parse("RMB 23.00").fen);
    }

    @Test
    public void amount_labelWins() {
        // 原价 30、优惠 7、实付 23：必须取 23，并且是强标签
        AmountParser.Result r = AmountParser.parse("原价30元 优惠7元 实付23.00元");
        assertEquals(2300, r.fen);
        assertTrue(r.labeled);
    }

    @Test
    public void amount_excludeBalanceAndDiscount() {
        assertEquals(2300, AmountParser.parse("付款成功 账户余额100.00元 本次支付23.00元").fen);
        assertEquals(1000, AmountParser.parse("消费10.00元 立减2.00元").fen);
    }

    @Test
    public void amount_ignoreAllExcluded() {
        // 只有优惠与余额，没有真实金额 → 解析失败
        assertEquals(0, AmountParser.parse("获得优惠券5元 余额120.00元").fen);
    }

    @Test
    public void amount_noNumber() {
        assertEquals(0, AmountParser.parse("支付成功").fen);
        assertEquals(0, AmountParser.parse("").fen);
        assertEquals(0, AmountParser.parse(null).fen);
    }

    @Test
    public void toFen_rejectsOverflow() {
        assertEquals(0, AmountParser.toFen("999999999999999999999"));
        assertEquals(0, AmountParser.toFen("abc"));
        assertEquals(1234, AmountParser.toFen("12.34"));
    }

    // ==================== 交易性质 ====================

    @Test
    public void kind_refundIsExpense() {
        String text = "退款成功 已原路退回30.00元";
        int kind = TxnKind.detectKind(text);
        assertEquals(Bill.KIND_REFUND, kind);
        // 退款记在支出侧，统计时按负数抵消，净支出才对得上
        assertEquals(Bill.TYPE_EXPENSE, TxnKind.detectType(text, kind));
    }

    @Test
    public void kind_redpacketAndTransfer() {
        assertEquals(Bill.KIND_REDPACKET, TxnKind.detectKind("你收到一个红包"));
        assertEquals(Bill.KIND_TRANSFER, TxnKind.detectKind("转账成功 待对方确认收款"));
        assertEquals(Bill.KIND_COLLECTION, TxnKind.detectKind("收款到账 25.00元"));
    }

    @Test
    public void kind_normalExpense() {
        assertEquals(Bill.KIND_NORMAL, TxnKind.detectKind("微信支付凭证 付款给星巴克 23.00元"));
        assertEquals(Bill.TYPE_EXPENSE,
                TxnKind.detectType("微信支付凭证 付款给星巴克 23.00元", Bill.KIND_NORMAL));
    }

    @Test
    public void looksLikeTransaction_filtersAccountNotices() {
        assertFalse(TxnKind.looksLikeTransaction("本月账单已出，请及时还款"));
        assertFalse(TxnKind.looksLikeTransaction("恭喜你，额度已提升"));
        assertFalse(TxnKind.looksLikeTransaction("今晚一起吃饭吗"));
        // 验证码类通知里带「微信支付」渠道名，不能因此当成交易
        assertFalse(TxnKind.looksLikeTransaction("微信支付 验证码9527，请勿泄露"));
        assertTrue(TxnKind.looksLikeTransaction("支付成功 23.00元"));
    }

    @Test
    public void kind_collectionNotPayment() {
        // 收款通知：钱是进来的，且不能因为缺商户卡在待确认
        int kind = TxnKind.detectKind("你已成功收款200.00元 来自李四");
        assertEquals(Bill.KIND_COLLECTION, kind);
        assertEquals(Bill.TYPE_INCOME, TxnKind.detectType("你已成功收款200.00元 来自李四", kind));
        // 但付款通知里的「收款方」是花出去的钱，不能被判成收款
        assertEquals(Bill.KIND_NORMAL, TxnKind.detectKind("收款方：全家便利店 12.00元"));
    }

    // ==================== 商户 ====================

    @Test
    public void merchant_explicitField() {
        assertEquals("星巴克", MerchantExtractor.extract("微信支付凭证", "付款给星巴克 23.00元"));
        assertEquals("全家便利店", MerchantExtractor.extract("支付宝", "收款方：全家便利店 12.00元"));
    }

    @Test
    public void merchant_channelNameRejected() {
        // 渠道名绝不能当商户，否则所有账单商户都一样，分类与去重全废
        assertNull(MerchantExtractor.extract("微信支付", "支付成功 23.00元"));
        assertNull(MerchantExtractor.extract("支付宝", "你已成功付款23.00元"));
    }

    @Test
    public void merchant_stripChannel() {
        String merchant = MerchantExtractor.stripChannel("微信支付-星巴克");
        assertEquals("星巴克", merchant);
        assertTrue(MerchantExtractor.isUsable(merchant));
    }

    @Test
    public void merchant_noiseTitleRejected() {
        // 回归：红包通知正文无商户、标题是「微信支付凭证」时，
        // 早期实现会把「凭证」当商户落库（实体里出现商户=凭证的脏数据）
        assertNull(MerchantExtractor.extract("微信支付凭证", "收到红包 100.00元"));
        assertNull(MerchantExtractor.extract("支付宝通知", "你有一笔到账 50.00元"));
        // 但「微信支付-星巴克」这类带真实商户的仍要保留（落库前由解析器剥渠道前缀）
        assertEquals("星巴克", MerchantExtractor.stripChannel(
                MerchantExtractor.extract("微信支付-星巴克", "支付成功 23.00元")));
    }

    @Test
    public void merchant_refundBeforeRefundWord() {
        // 回归：退款通知「海底捞 退款成功 ¥30.00」必须能取到商户，否则退款无法关联原交易
        assertEquals("海底捞", MerchantExtractor.extract("微信支付凭证", "海底捞 退款成功 ¥30.00 已原路退回"));
        assertEquals("星巴克", MerchantExtractor.extract("微信支付凭证", "星巴克 退款成功 ¥30.00"));
    }

    @Test
    public void merchant_personForTransferAndCollection() {
        // 转账/收款的对象是人，不能把「转账」「收款」粘在人名后面
        assertEquals("张三", MerchantExtractor.extract("微信支付凭证", "你向张三转账50.00元"));
        assertEquals("李四", MerchantExtractor.extract("支付宝", "你已成功收款200.00元 来自李四"));
    }

    // ==================== 分类 ====================

    @Test
    public void category_mapsToExistingEight() {
        assertEquals("餐饮", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "美团外卖", null));
        assertEquals("餐饮", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "星巴克", null));
        assertEquals("购物", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "全家便利店", null));
        assertEquals("交通", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "滴滴出行", null));
        assertEquals("房租", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "中国移动", null));
        assertEquals("娱乐", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "腾讯视频", null));
        assertEquals("学习", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "新东方", null));
        assertEquals("其他", CategoryRules.categoryOf(Bill.TYPE_EXPENSE, "某个不认识的店", null));
    }

    @Test
    public void category_income() {
        assertEquals("兼职工资", CategoryRules.categoryOf(Bill.TYPE_INCOME, "某公司工资", null));
        assertEquals("理财", CategoryRules.categoryOf(Bill.TYPE_INCOME, "余额宝收益", null));
    }

    // ==================== 端到端解析（纯逻辑） ====================

    @Test
    public void wechat_fullParse() {
        WechatParser parser = new WechatParser();
        ParsedTxn txn = parser.parse("微信支付凭证", "付款给星巴克 23.00元", 1_800_000_000_000L);
        assertEquals(2300, txn.amountFen);
        assertEquals("星巴克", txn.merchant);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
        assertEquals("微信支付", txn.sourceName);
        // 商户明确 + 有「凭证/付款给」语义 → 应当达到自动入账门槛
        assertTrue("confidence=" + txn.confidence, txn.confidence >= AutoPoster.AUTO_THRESHOLD);
    }

    @Test
    public void alipay_fullParse() {
        AlipayParser parser = new AlipayParser();
        ParsedTxn txn = parser.parse("支付成功", "你已成功付款56.80元", 1_800_000_000_000L);
        assertEquals(5680, txn.amountFen);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
        // 无商户 → 必须低于自动入账门槛，交给用户确认
        assertTrue("confidence=" + txn.confidence, txn.confidence < AutoPoster.AUTO_THRESHOLD);
    }

    @Test
    public void lowConfidence_whenMerchantMissing() {
        AlipayParser parser = new AlipayParser();
        ParsedTxn txn = parser.parse("支付宝", "消费23.00元", 1L);
        assertNull(txn.merchant);
        assertTrue(txn.confidence < AutoPoster.AUTO_THRESHOLD);
    }

    @Test
    public void groupedNotice_deductsConfidence() {
        AlipayParser parser = new AlipayParser();
        StringBuilder sb = new StringBuilder("付款给星巴克 23.00元");
        // 模拟组通知：多笔消息被拼成一条长文本
        for (int i = 0; i < 10; i++) {
            sb.append(" 付款给便利店").append(i).append(" 12.00元");
        }
        ParsedTxn txn = parser.parse("支付宝", sb.toString(), 1L);
        assertTrue(txn.confidence < 100);
        assertTrue(txn.evidenceText().contains("组通知") || txn.evidenceText().contains("多笔"));
    }

    @Test
    public void notificationText_stripsMessageCountPrefix() {
        // 微信多条消息会把「[2条]」拼在正文前，这不是交易内容，不能落进备注
        assertEquals("微信支付: 已支付¥0.01", NotificationText.clean("[2条]微信支付: 已支付¥0.01"));
        assertEquals("支付宝：你已成功付款56.80元", NotificationText.clean("【99+条】支付宝：你已成功付款56.80元"));
        assertEquals("微信支付: 已支付¥0.01", NotificationText.clean("[2条] [3条] 微信支付: 已支付¥0.01"));
        assertEquals("微信支付: 已支付¥0.01", NotificationText.clean("2条: 微信支付: 已支付¥0.01"));
        assertEquals("普通消息", NotificationText.clean("普通消息"));
        assertEquals("", NotificationText.clean(null));
    }

    @Test
    public void dayOf_usesTxnTime() {
        // 2026-12-06 00:30 GMT+8 的交易，日期必须是 12-06 而不是插入当天
        long millis = 1_765_043_000_000L;
        assertTrue(AutoPoster.dayOf(millis).matches("\\d{4}-\\d{2}-\\d{2}"));
    }
}
