package com.jzteam.ledger.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.db.Bill;

import org.junit.Test;

import java.util.Calendar;

/**
 * 云闪付解析器单元测试。
 * <p>
 * 样本按云闪付真实通知的句式写：正文常带银行卡尾号、无年份时间（「12月08日18:30」）、
 * 「在 XX 消费」的商户句式。这些结构微信/支付宝都没有，所以单独一组用例，
 * 避免以后改通用骨架时把云闪付悄悄改坏。
 */
public class UnionpayParserTest {

    private final UnionpayParser parser = new UnionpayParser();

    /** 2026-12-08 18:31:00 本地时间，作为「通知到达时间」 */
    private static long postedAt() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 8, 18, 31, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static long expectedTime() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 8, 18, 30, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    @Test
    public void packageAndSource() {
        assertEquals("com.unionpay", parser.packageName());
        assertEquals("云闪付", parser.sourceName());
    }

    /** 银行卡消费：金额、商户、交易时间都要解析出来，且时间不是推断值 */
    @Test
    public void expense_withCardTailMerchantAndTime() {
        ParsedTxn txn = parser.parse("云闪付",
                "您尾号1234的银行卡于12月08日18:30在星巴克消费23.00元", postedAt());

        assertTrue(txn.ok());
        assertEquals(2300, txn.amountFen);
        assertEquals("星巴克", txn.merchant);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertEquals(expectedTime(), txn.txnTime);
        assertFalse("通知里有明确时间，不能标记为推断", txn.timeInferred);
        assertTrue("有商户+明确时间+金额，置信度应达到自动入账门槛",
                txn.confidence >= AutoConfig.AUTO_POST_CONFIDENCE);
    }

    /** 支付成功：带订单号时要能提取，并因此加分 */
    @Test
    public void expense_withOrderNo() {
        ParsedTxn txn = parser.parse("支付成功",
                "向全家便利店付款12.50元 订单号：202612081830123456", postedAt());

        assertTrue(txn.ok());
        assertEquals(1250, txn.amountFen);
        assertEquals("全家便利店", txn.merchant);
        assertEquals("202612081830123456", txn.orderNo);
        assertTrue(txn.confidence >= AutoConfig.AUTO_POST_CONFIDENCE);
    }

    /** 退款：性质必须是 REFUND，金额与支出侧保持一致 */
    @Test
    public void refund_isDetected() {
        ParsedTxn txn = parser.parse("退款通知",
                "退款成功，23.00元已退回至您的银行卡", postedAt());

        assertTrue(txn.ok());
        assertEquals(2300, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
    }

    /** 转账：性质为 TRANSFER，商户取「向 X 转账」里的 X */
    @Test
    public void transfer_isDetected() {
        ParsedTxn txn = parser.parse("云闪付转账",
                "向张三转账100.00元，交易成功", postedAt());

        assertTrue(txn.ok());
        assertEquals(10000, txn.amountFen);
        assertEquals(Bill.KIND_TRANSFER, txn.kind);
        assertEquals("张三", txn.merchant);
    }

    /** 没有金额的通知不能被当成交易 */
    @Test
    public void noAmount_isNotOk() {
        ParsedTxn txn = parser.parse("云闪付", "您的云闪付账户已升级，点击查看详情", postedAt());

        assertFalse(txn.ok());
        assertEquals(0, txn.amountFen);
        assertEquals(0, txn.confidence);
    }

    /** 时间缺失时用到达时间兜底，并标记为推断 */
    @Test
    public void missingTime_isMarkedInferred() {
        ParsedTxn txn = parser.parse("支付成功", "向瑞幸咖啡付款9.90元", postedAt());

        assertTrue(txn.ok());
        assertEquals(postedAt(), txn.txnTime);
        assertTrue(txn.timeInferred);
    }

    /** 失败/取消类文案即使带金额也不能入账 */
    @Test
    public void failureText_isRejected() {
        assertFalse(TxnKind.looksLikeTransaction("云闪付 支付失败，金额23.00元"));
        assertFalse(TxnKind.looksLikeTransaction("交易关闭，本次支付已取消 23.00元"));
        assertFalse(TxnKind.looksLikeTransaction("退款处理中，预计1-3个工作日到账 23.00元"));
        assertTrue(TxnKind.looksLikeTransaction("云闪付 支付成功 23.00元"));
    }

    /** 没有商户时置信度要下降，但金额与时间仍可解析 */
    @Test
    public void missingMerchant_lowersConfidence() {
        ParsedTxn withMerchant = parser.parse("支付成功",
                "在星巴克消费23.00元，交易时间 2026-12-08 18:30:05", postedAt());
        ParsedTxn without = parser.parse("支付成功",
                "消费23.00元，交易时间 2026-12-08 18:30:05", postedAt());

        assertTrue(withMerchant.confidence > without.confidence);
        assertNull(without.merchant);
    }
}
