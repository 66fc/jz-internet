package com.jzteam.ledger.accessibility;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.auto.AutoConfig;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * 无障碍读屏解析的单元测试。
 * <p>
 * 页面文案取自微信/支付宝/云闪付支付结果页的典型结构：标题、金额、商户标签与值、
 * 支付方式、时间、单号。重点验证三件事：正确认支付成功、绝不认失败/密码页、
 * 中间态只能进待确认。
 */
public class A11yPaymentParserTest {

    private static long at(int y, int mo, int d, int h, int mi, int s) {
        Calendar c = Calendar.getInstance();
        c.set(y, mo - 1, d, h, mi, s);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static List<String> wechatSuccess() {
        return Arrays.asList(
                "支付成功",
                "¥23.00",
                "商户全称",
                "星巴克咖啡（肇庆敏捷城店）",
                "支付方式",
                "零钱",
                "支付时间",
                "2026-12-08 21:30:12",
                "交易单号",
                "4200001234567890123");
    }

    @Test
    public void wechatSuccess_parsesAllFields() {
        long now = at(2026, 12, 8, 21, 31, 0);
        ParsedTxn txn = A11yPaymentParser.parse(
                A11yPaymentParser.PKG_WECHAT, wechatSuccess(), now);

        assertNotNull(txn);
        assertEquals(2300, txn.amountFen);
        assertEquals("星巴克咖啡（肇庆敏捷城店）", txn.merchant);
        assertEquals("4200001234567890123", txn.orderNo);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertEquals(Bill.SOURCE_A11Y, txn.billSource);
        assertFalse(txn.timeInferred);
        assertTrue("字段齐全时应达到自动入账门槛", txn.confidence >= AutoConfig.AUTO_POST_CONFIDENCE);
    }

    /** 页面不写时间：可以用读屏时刻，但必须标推断并降分到待确认区间 */
    @Test
    public void noTime_marksInferredAndFallsBelowAutoThreshold() {
        List<String> texts = Arrays.asList(
                "支付成功", "¥18.50", "商户全称", "瑞幸咖啡", "支付方式", "零钱");

        ParsedTxn txn = A11yPaymentParser.parse(
                A11yPaymentParser.PKG_WECHAT, texts, at(2026, 12, 8, 9, 0, 0));

        assertNotNull(txn);
        assertTrue(txn.timeInferred);
        assertTrue(txn.confidence < AutoConfig.AUTO_POST_CONFIDENCE);
        assertTrue(txn.confidence >= AutoConfig.PENDING_MIN_CONFIDENCE);
    }

    /** 「处理中」不是已支付：无论金额多清楚，都不能自动入账 */
    @Test
    public void pendingPage_neverAutoPosts() {
        List<String> texts = Arrays.asList(
                "支付处理中", "¥15.80", "收款方", "美团外卖", "支付时间", "2026-12-08 12:00:00");

        ParsedTxn txn = A11yPaymentParser.parse(
                A11yPaymentParser.PKG_ALIPAY, texts, at(2026, 12, 8, 12, 0, 30));

        assertNotNull(txn);
        assertTrue(txn.confidence < AutoConfig.AUTO_POST_CONFIDENCE);
        assertTrue(txn.evidenceText().contains("处理中"));
    }

    /** 失败页一个字段都不该产出 */
    @Test
    public void failurePage_returnsNull() {
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT, Arrays.asList(
                "支付失败", "¥23.00", "商户全称", "星巴克"), at(2026, 12, 8, 21, 31, 0)));
    }

    /** 密码/验证码页必须整页放弃，哪怕金额已经出现 */
    @Test
    public void passwordPage_returnsNull() {
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_ALIPAY, Arrays.asList(
                "请输入支付密码", "¥23.00", "星巴克"), at(2026, 12, 8, 21, 31, 0)));
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT, Arrays.asList(
                "支付成功", "¥23.00", "验证码", "123456"), at(2026, 12, 8, 21, 31, 0)));
    }

    /** 只有金额、没有成功锚点：聊天页/账单列表页不能被当成支付页 */
    @Test
    public void amountWithoutSuccessAnchor_returnsNull() {
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT, Arrays.asList(
                "聊天", "¥23.00", "晚上吃什么"), at(2026, 12, 8, 21, 31, 0)));
    }

    /** 聊天里的「已支付」+ 金额也不能算：缺少支付结果页的结构标签 */
    @Test
    public void chatBubbleWithPaidWord_returnsNull() {
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT, Arrays.asList(
                "张三", "已支付 ¥23.00", "收到"), at(2026, 12, 8, 21, 31, 0)));
    }

    /** 退款成功要记成退款，而不是一笔支出 */
    @Test
    public void refundPage_taggedAsRefund() {
        ParsedTxn txn = A11yPaymentParser.parse(A11yPaymentParser.PKG_ALIPAY, Arrays.asList(
                "退款成功", "¥23.00", "商户全称", "星巴克",
                "退款时间", "2026-12-08 22:00:00"), at(2026, 12, 8, 22, 1, 0));

        assertNotNull(txn);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals(Bill.TYPE_INCOME, txn.type);
    }

    /** 收款成功是收入，不是支出 */
    @Test
    public void collectionPage_isIncome() {
        ParsedTxn txn = A11yPaymentParser.parse(A11yPaymentParser.PKG_ALIPAY, Arrays.asList(
                "收款成功", "¥100.00", "收款时间", "2026-12-08 10:00:00"), at(2026, 12, 8, 10, 1, 0));

        assertNotNull(txn);
        assertEquals(Bill.TYPE_INCOME, txn.type);
        assertEquals(Bill.KIND_COLLECTION, txn.kind);
    }

    /** 千分位金额要能正确转成分 */
    @Test
    public void thousandSeparator_parsed() {
        ParsedTxn txn = A11yPaymentParser.parse(A11yPaymentParser.PKG_UNIONPAY, Arrays.asList(
                "支付成功", "¥1,234.50", "商户名称", "某家居商城",
                "支付时间", "2026-12-08 15:20:00"), at(2026, 12, 8, 15, 21, 0));

        assertNotNull(txn);
        assertEquals(123450, txn.amountFen);
    }

    /** 只认三个白名单包名 */
    @Test
    public void whitelistOnly() {
        assertTrue(A11yPaymentParser.supports(A11yPaymentParser.PKG_WECHAT));
        assertTrue(A11yPaymentParser.supports(A11yPaymentParser.PKG_ALIPAY));
        assertTrue(A11yPaymentParser.supports(A11yPaymentParser.PKG_UNIONPAY));
        assertFalse(A11yPaymentParser.supports("com.tencent.mobileqq"));
        assertFalse(A11yPaymentParser.supports(null));
        assertNull(A11yPaymentParser.parse("com.tencent.mobileqq", wechatSuccess(), 0));
    }

    /** 空输入不崩 */
    @Test
    public void emptyInputs_safe() {
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT, null, 0));
        assertNull(A11yPaymentParser.parse(A11yPaymentParser.PKG_WECHAT,
                Collections.<String>emptyList(), 0));
    }
}
