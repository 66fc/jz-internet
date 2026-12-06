package com.jzteam.ledger.screenshot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import org.junit.Test;

/**
 * 截图 OCR 文本的解析测试：不依赖 Context / ML Kit，纯 JVM 跑。
 * 真实 OCR 的错字、空格与版式差异仍需要真机样本回归。
 */
public class ScreenshotPayParserTest {

    private final ScreenshotPayParser parser = new ScreenshotPayParser();

    @Test
    public void wechat_success_autoReady() {
        String text = "12:34\n微信支付\n支付成功\n¥23.00\n星巴克\n支付方式 零钱";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertTrue(txn.ok());
        assertEquals(2300, txn.amountFen);
        assertEquals("星巴克", txn.merchant);
        assertEquals(Bill.SOURCE_SCREENSHOT, txn.billSource);
        assertTrue("有支付成功语义 + 商户 + ¥，应达到自动入账门槛",
                txn.confidence >= 85);
    }

    @Test
    public void alipay_withOrderAndTime() {
        String text = "支付宝\n交易成功\n付款给 全家便利店\n¥12.50\n"
                + "交易单号 2026120722001234567890\n支付时间 2026-12-07 12:34:56";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(1250, txn.amountFen);
        assertEquals("全家便利店", txn.merchant);
        assertEquals("2026120722001234567890", txn.orderNo);
        assertTrue(txn.confidence >= 85);
    }

    @Test
    public void missingMerchant_pending() {
        String text = "微信支付\n支付成功\n¥23.00";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(2300, txn.amountFen);
        assertEquals(null, txn.merchant);
        assertTrue("缺商户必须低于截图自动入账门槛", txn.confidence < 85);
    }

    @Test
    public void multipleAmounts_labeledIsTrusted() {
        String text = "支付成功\n原价30元\n优惠7元\n实付23.00元\n星巴克";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(2300, txn.amountFen);
        assertEquals("星巴克", txn.merchant);
        assertTrue("confidence=" + txn.confidence + " evidence=" + txn.evidenceText(),
                txn.confidence >= 85);
    }

    @Test
    public void nonPaymentScreenshot_dropped() {
        assertFalse(ScreenshotPayParser.looksLikePayment("微信聊天\n今晚一起吃饭吗"));
        assertFalse(ScreenshotPayParser.looksLikePayment("相册\n42 张照片"));
        assertTrue(ScreenshotPayParser.looksLikePayment("支付成功 ¥23.00"));
    }

    @Test
    public void xiangPay_merchantAndStrongSemantic() {
        String text = "微信支付\n向全家便利店付款12.00元\n支付成功";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(1200, txn.amountFen);
        assertNotNull(txn.merchant);
        assertTrue(txn.merchant.contains("全家"));
        assertTrue("confidence=" + txn.confidence + " evidence=" + txn.evidenceText()
                        + " merchant=" + txn.merchant,
                txn.confidence >= 85);
    }

    @Test
    public void timeInScreenshot_beatsCapturedAt() {
        String text = "支付成功 ¥9.90\n星巴克\n支付时间 2026-12-07 08:05";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(txn.txnTime);
        assertEquals("time=" + new java.util.Date(txn.txnTime),
                2026, c.get(java.util.Calendar.YEAR));
        assertEquals(12, c.get(java.util.Calendar.MONTH) + 1);
        assertEquals(7, c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    @Test
    public void douyinDetail_bareSignedAmount() {
        // 抖音电商账单详情：金额单独一行、没有 ¥/元，OCR 还把「抖音」认成了「抖者」
        String text = "01:59\nX\n|当前状态\n支付时间\n收单和构\n|支付方式\n交易单号\n|商戶单号\n"
                + "可单详情\n账单服希\n支付成功\n抖者电商商家\n零线\n"
                + "2026年12月7日 0/:27:36\n-13.80\n"
                + "对付通支付科技有限公司\n400000B88202b |207J782404378\n"
                + "2001026120707060209440T9O8\n全部账单";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
        assertEquals("抖音电商商家", txn.merchant);
        assertTrue("confidence=" + txn.confidence + " evidence=" + txn.evidenceText(),
                txn.confidence >= 85);
    }

    @Test
    public void douyinDetail_decoratedAmount() {
        // 同一张详情页，OCR 在金额前加了竖线、负号和数字之间多了空格
        String text = "当前状态 支付成功\n支付时间 2026年12月7日 01:37:36\n"
                + "抖音电商商家\n| - 13.80\n交易单号 450000388202612075782404378";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
        assertEquals("抖音电商商家", txn.merchant);
        assertTrue("confidence=" + txn.confidence + " evidence=" + txn.evidenceText(),
                txn.confidence >= 85);
    }

    @Test
    public void douyinDetail_amountGluedToMerchant() {
        // OCR 把金额和商户粘在同一行：整行金额匹配不到，详情页兜底仍要能取到
        String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                + "抖音电商商家 -13.80\n交易单号 450000388202612075782404378";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
        assertEquals("抖音电商商家", txn.merchant);
    }

    @Test
    public void douyinDetail_fullWidthDot() {
        String text = "当前状态 支付成功\n支付时间 2026年12月7日 01:37:36\n"
                + "抖音电商商家\n-13．80\n交易单号 450000388202612075782404378";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
    }

    @Test
    public void douyinDetail_variousOcrErrors_normalized() {
        for (String merchant : new String[]{"抖者电商商家", "抖单电商商家", "抖首电商商家"}) {
            String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                    + merchant + "\n-13.80\n交易单号 450000388202612075782404378";
            ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
            assertEquals("raw=" + merchant, "抖音电商商家", txn.merchant);
        }
    }

    @Test
    public void billDetail_merchantOrderNoIsNotMerchant() {
        // 「商户单号」不是商户。之前 EXPLICIT 会把「商户」后面的「单号」当成商户，
        // 导致真正的「美团」反而被丢掉。
        String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                + "商户单号 450000388202612075782404378\n"
                + "美团\n-13.80";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
        assertEquals("美团", txn.merchant);
    }

    @Test
    public void billDetail_merchantOrderNoOnly_noMerchant() {
        String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                + "商户单号 450000388202612075782404378\n-13.80";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals(null, txn.merchant);
    }

    @Test
    public void billDetail_fullMerchantLabel_extractsValue() {
        String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                + "商户全称 抖音电商商家\n-13.80\n交易单号 450000388202612075782404378";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("抖音电商商家", txn.merchant);
    }

    @Test
    public void billDetail_merchantNameLabel_extractsValue() {
        String text = "当前状态 支付成功\n支付时间 2026-12-07 01:37:36\n"
                + "商家名称：星巴克\n-13.80\n交易单号 450000388202612075782404378";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("星巴克", txn.merchant);
    }

    @Test
    public void realOcr_fullResolution_douyinDetail() {
        // 1.8.4 在 1080×2400 原分辨率下对同一张抖音账单详情截图的实际 OCR 输出。
        // 旧实现会先降成 540×1200，识别结果里「抖音」很容易变成「抖者」。
        String text = "01:19\nX\n当前状态\n支付时间\n收单和构\n|支付方式\n交易单号\n商戶单号\n"
                + "订单详情\n账单服务\n抖音电商商家\n支付成功\n"
                + "2026年12月7日 01:37:36\n零践\n-13.80\n财付通支付科技有限公司\n"
                + "对订单有惑\n94.【 5G\n目在此商戶的交易\nKB/s\n"
                + "4J00000388202b1207782404378\n2001026120707060209440【9J08\n5G\n"
                + "本服务由付通機供\n同发起群收部\n全部账单\n@中请电子凭证";
        ParsedTxn txn = parser.parse(text, 1_796_580_000_000L);
        assertEquals("amount=" + txn.amountFen + " evidence=" + txn.evidenceText(),
                1380, txn.amountFen);
        assertEquals("抖音电商商家", txn.merchant);
        assertTrue("confidence=" + txn.confidence + " evidence=" + txn.evidenceText(),
                txn.confidence >= 85);
    }

    @Test
    public void notificationCenterScreenshot_notPayment() {
        // 用户截了通知中心，里面正好有「截图记账开启 / 支付后截屏」；
        // 这不是支付凭证，不能记成一条「未提取到金额」的失败。
        String text = "02:12月7日 1星期一 通知中心\n截图记账开启\n"
                + "支付后截屏，自动识别全数和商户\n现在";
        assertFalse(ScreenshotPayParser.looksLikePayment(text));
    }

    @Test
    public void disclaimerOnly_noMerchant() {
        // 回归（真机实测）：截图底部的「请勿向他人泄露」被「向」规则误提取成商户
        String text = "微信支付\n支付成功\n¥45.80\n请勿向他人泄露";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(4580, txn.amountFen);
        assertEquals("不能把免责声明当商户", null, txn.merchant);
        assertTrue(txn.confidence < 85);
    }

    @Test
    public void ocrMisreadDisclaimer_notMerchant() {
        // OCR 把「泄露」读成「泄霞」，按整词过滤会漏，必须按「泄/勿/他人」兜住
        String text = "微信支付\n支付成功\n¥45.80\n请勿向他人泄霞";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(4580, txn.amountFen);
        assertEquals(null, txn.merchant);
    }

    @Test
    public void traditionalLabel_nextLineMerchant() {
        // 回归（真机实测）：ML Kit 把「商户全称」吐成繁体「商戶全称」，
        // 且标签与值分两行（微信账单常见排版）
        String text = "微信支付\n支付成功\n¥52.30\n商戶全称\n全家便利店（金泽店）\n支付方式 零钱";
        ParsedTxn txn = parser.parse(text, 1_800_000_000_000L);
        assertEquals(5230, txn.amountFen);
        assertEquals("全家便利店（金泽店）", txn.merchant);
    }

    @Test
    public void emptyText_fails() {
        ParsedTxn txn = parser.parse("", 1_800_000_000_000L);
        assertFalse(txn.ok());
        assertFalse(ScreenshotPayParser.looksLikePayment(null));
    }
}
