package com.jzteam.ledger.screenshot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import org.junit.Test;

/**
 * 账单详情页的真实版式回归：
 * 支付宝的订单金额/折扣、红包广告、顶部记账浮层，抖音的退款页和状态栏数字。
 */
public class BillDetailParserTest {

    private final ScreenshotPayParser parser = new ScreenshotPayParser();
    private static final long CAPTURED_AT = 1_796_600_000_000L;

    private ParsedTxn parse(String... lines) {
        return parser.parse(String.join("\n", lines), CAPTURED_AT);
    }

    @Test
    public void redPacketAdAndOverlay_doNotBeatMainAmount() {
        ParsedTxn txn = parse(
                "09:52", "-¥20.00", "查看记账", "54%", "<账单详情",
                "闪购", "淘宝闪购", "-13.90", "交易成功",
                "支付时间", "2026-09-21 22:18:24",
                "付款方式", "余额宝>",
                "商品说明", "姆斯汉堡(肇庆理工店)外卖订单",
                "推荐服务", "开通自动转入得消费红包", "1.88元",
                "联系商家", "查看往来记录");
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1390, txn.amountFen);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertEquals("淘宝闪购", txn.merchant);
    }

    @Test
    public void orderAmountAndDiscount_usePaidAmount() {
        ParsedTxn txn = parse(
                "09:51", "64.0 5G", "<账单详情",
                "海底捞火锅（益华国际广场店）>", "-428.49", "交易成功",
                "订单金额", "621.00", "商家折扣", "-192.51",
                "支付时间", "2026-12-02 23:53:55",
                "付款方式", "农业银行储蓄卡(9975)>",
                "商品说明", "海底捞肇庆一店");
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                42849, txn.amountFen);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertTrue(txn.merchant != null && txn.merchant.contains("海底捞"));
    }

    @Test
    public void fullRefundPayment_isStillPayment() {
        ParsedTxn txn = parse(
                "09:52", "-¥20.00", "查看记账", "54%", "<账单详情",
                "闲鱼", "×××7", "-20.00", "已全额退款>",
                "关联记录", "查看关联记录",
                "支付时间", "2026-09-28 18:53:34",
                "付款方式", "余额宝>",
                "商品说明", "闪赫SHANHE公路自行车锁鞋锁片",
                "推荐服务", "1.88元");
        assertEquals(2000, txn.amountFen);
        assertEquals("已全额退款是支付页的状态，不是退款详情", Bill.KIND_NORMAL, txn.kind);
        assertEquals("闲鱼", txn.merchant);
    }

    @Test
    public void refundDetail_isRefund() {
        ParsedTxn txn = parse(
                "09:52", "+¥9.20", "查看记账", "5G", "<账单详情",
                "退", "抖音电商商家", "9.20", "退款成功",
                "关联记录", "查看原账单",
                "创建时间", "2026-11-29 16:12:47",
                "退款方式", "余额宝>",
                "商品说明", "退款-抖音App-鱼缸过滤器三合一氧气泵");
        assertEquals(920, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals("抖音电商商家", txn.merchant);
    }

    @Test
    public void douyinOverlay_ignored() {
        ParsedTxn txn = parse(
                "09:53", "-¥79.90", "查看记账", "54%", "(MISSING)删除",
                "退", "退款-闪跃运动羽毛球>", "13.90", "退款成功",
                "关联记录", "查看原账单",
                "退款时间", "2026-12-04 20:28:07",
                "退款方式", "抖音支付(农行储蓄卡9975)>",
                "农行退款单号为12046KXA0Z7X5842");
        assertEquals("顶部浮层 -79.90 不能覆盖真实退款 13.90",
                1390, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals("闪跃运动羽毛球", txn.merchant);
        assertEquals("12046KXA0Z7X5842", txn.orderNo);
    }

    @Test
    public void douyinStatusBarNumber_ignored() {
        ParsedTxn txn = parse(
                "09:53", "83.9", "5G", "7", "KB/s", "删除",
                "退", "退款-昏觉HUNJ>", "79.90", "退款成功",
                "关联记录", "查看原账单 >",
                "退款时间", "2026-12-06 04:01:39",
                "退款方式", "微信支付",
                "微信支付退款单号为", "50300609522026120658730624887");
        assertEquals("状态栏 83.9 不能覆盖真实退款 79.90",
                7990, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals("昏觉HUNJ", txn.merchant);
        assertEquals("50300609522026120658730624887", txn.orderNo);
    }

    @Test
    public void companyNameWithService_isNotUiNoise() {
        ParsedTxn txn = parse(
                "09:54", "X", "全部账单",
                "杭州云鲜岭餐饮管理服务有限公司",
                "-55.80", "支付成功",
                "支付时间", "2026-10-29 19:27:08",
                "支付方式", "微信支付",
                "商户全称", "杭州云鲜岭餐饮管理服务有限公司",
                "交易单号", "4200003237202612046743208982",
                "联系商家");
        assertEquals(5580, txn.amountFen);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
        assertEquals("杭州云鲜岭餐饮管理服务有限公司", txn.merchant);
        assertEquals("4200003237202612046743208982", txn.orderNo);
    }

    @Test
    public void uiButtons_areNotMerchant() {
        ParsedTxn txn = parse(
                "09:52", "-12.90", "交易成功",
                "支付时间", "2026-12-04 12:20:52",
                "商户全称", "百胜餐饮（广东）有限公司",
                "交易单号", "4500000641202612049863605254",
                "联系商家", "商家电话", "查看记账");
        assertEquals(1290, txn.amountFen);
        assertEquals("百胜餐饮（广东）有限公司", txn.merchant);
    }

    @Test
    public void refundWithoutMerchant_isPending() {
        ParsedTxn txn = parse(
                "09:54", "624", "5G", "删除", "退",
                "退款-生活服务-浓系列堡堡成双套餐",
                "28.90", "退款成功",
                "退款时间", "2026-11-09 19:02:16",
                "退款方式", "微信支付",
                "微信支付退款单号为", "50300309122026110975303778981");
        assertEquals(2890, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertNull("标题是商品名，不能硬当商户", txn.merchant);
        assertTrue("退款缺商户必须进待确认", txn.confidence < 85);
    }
}
