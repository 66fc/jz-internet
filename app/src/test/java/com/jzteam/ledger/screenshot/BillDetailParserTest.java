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
    public void recommendationBeforeAmount_isNotMerchant() {
        // 支付宝这张海底捞截图的 ML Kit 原始 block 顺序：页面底部的「为您推荐」
        // 和账单分类标签被排在主金额前面。解析不能把底部推荐词当商户。
        ParsedTxn txn = parse(
                "IC:06", "4J.3 5G", "ll l 27", "5G", "KB/s", "く账单情",
                "海底撈火揚益华国际广场)>", "-428.49", "交易成功",
                "订单全數", "b21.00", "商家折扣", "-192.I1",
                "支付时闻", "2026-12-02 23:I3:I",
                "甘部方式", "东业银行储蓄卡L997)>",
                "商品说明", "|海底捞肇庆一店",
                "查看昀物详情>", "支付奖励", "立即领取/00积分",
                "服务详情", "海底捞火揚", "进入小程序〉",
                "更多", "咪单管理", "账单分类", "标签", "为您推荐");
        assertEquals(42849, txn.amountFen);
        assertTrue("商户被底部推荐词污染: " + txn.merchant,
                txn.merchant != null && txn.merchant.contains("海底捞"));
        assertTrue("日期至少要被识别出来，不能落回当前时间",
                txn.txnTime > 0);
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
    public void pinduoduoAmountAppendedByFallbackOcr_isParsed() {
        // 拼多多「先用后付」页：整页 OCR 漏掉顶部 -25.08，只认出了下面的字段。
        // ScreenshotOcr 的金额区域复核会把 -25.08 补到最后一行，解析必须能接住。
        ParsedTxn txn = parse(
                "23:11", "©汐|ulO57%。", "<",
                "拼多多", "服务", "交易详情", "先用后付",
                "当前状态", "支付成功",
                "支付时间", "2026年12月07日 16:46:25",
                "商品", "先用后付",
                "收单机构", "财付通支付科技有限公司",
                "支付方式", "农业银行储蓄卡(9870)",
                "交易单号", "4200003248202612073218643413",
                "查看商家订单", "交易服务",
                "对订单有疑惑", "发起群收款",
                "在此商户的交易", "管理扣费服务",
                "申请电子凭证", "本服务由财付通提供",
                "-25.08");
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                2508, txn.amountFen);
        assertEquals("拼多多平台商户", txn.merchant);
        assertEquals(Bill.KIND_NORMAL, txn.kind);
    }

    @Test
    public void wechatRefundPageWithPaymentTime_isRefund() {
        // 微信退款详情页同时有「退款记录」「已全额退款」和原支付的「支付时间」；
        // 不能因为出现支付时间就把它当成原支付，否则截图会与付款账单合并，退款消失。
        ParsedTxn txn = parse(
                "23:10", "2.40 4G+", "全部账单",
                "料音电南南家", "-13.99", "退款记录",
                "已退款羊|3.99", "2026年12月8日 23:10:36",
                "当前状态", "已全额退款",
                "支付时间", "2026年12月8日 23:10:08",
                "收单机构", "财付通支付科技有限公司",
                "支付方式", "零钱",
                "交易单号", "45000005002026I208|6838825|7",
                "商户单号", "20010526120807O6034526999508",
                "账单服务");
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1399, txn.amountFen);
        assertEquals(Bill.KIND_REFUND, txn.kind);
        assertEquals(Bill.TYPE_EXPENSE, txn.type);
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
