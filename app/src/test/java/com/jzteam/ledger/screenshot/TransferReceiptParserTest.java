package com.jzteam.ledger.screenshot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import org.junit.Test;

import java.util.Calendar;

/** 微信「你已收款，资金已存入零钱」结果页。 */
public class TransferReceiptParserTest {

    private final ScreenshotPayParser parser = new ScreenshotPayParser();

    @Test
    public void wechatReceivePage() {
        ParsedTxn txn = parser.parse(String.join("\n",
                "10:12",
                "0.00 5G",
                "5G",
                "你已收款，资金已存入零钱",
                "¥0.10",
                "零钱余额",
                "转账时间",
                "2026年12月07日10:11:18",
                "收款时间",
                "2026年12月07日10:11:35",
                "零钱通七日年化1.00%",
                "转入",
                "转入零钱通，能赚又能花",
                "账单详情"), 1_796_600_000_000L);

        assertEquals("状态栏 0.00 和年化 1.00% 不能当金额", 10, txn.amountFen);
        assertEquals(Bill.KIND_COLLECTION, txn.kind);
        assertEquals(Bill.TYPE_INCOME, txn.type);
        assertEquals("微信收款", txn.merchant);
        assertTrue("收款页要能自动入账，置信度=" + txn.confidence, txn.confidence >= 85);

        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(txn.txnTime);
        assertEquals(2026, c.get(Calendar.YEAR));
        assertEquals(Calendar.DECEMBER, c.get(Calendar.MONTH));
        assertEquals(7, c.get(Calendar.DAY_OF_MONTH));
        assertEquals(10, c.get(Calendar.HOUR_OF_DAY));
        assertEquals(11, c.get(Calendar.MINUTE));
        assertEquals(35, c.get(Calendar.SECOND));
    }

    @Test
    public void mlKitAwlReceiptWithShouWu() {
        ParsedTxn txn = parser.parse(String.join("\n",
                "awl收舞",
                "转账时间",
                "收舞时间",
                "¥0.10",
                "2026年12月07日 10:11:18",
                "2026年12月07日 10:11:35",
                "账单详情"), 1_796_600_000_000L);

        assertEquals(10, txn.amountFen);
        assertEquals(Bill.KIND_COLLECTION, txn.kind);
        assertEquals(Bill.TYPE_INCOME, txn.type);
        assertEquals("微信收款", txn.merchant);
        assertTrue("「收舞」纠正后应能自动入账，置信度=" + txn.confidence,
                txn.confidence >= 85);
    }

    @Test
    public void mlKitAwlReceiptWithoutCurrencySymbol() {
        // 真机 ML Kit 原文：¥ 漏识别，收款时间被认成「收專时间」，
        // 金额只剩独立一行 0.10，账单详情被认成「翠单详情」。
        ParsedTxn txn = parser.parse(String.join("\n",
                "く",
                "|W:07",
                "转账时间",
                "收專时间",
                "owl 收款",
                "0.10",
                "|7./ 5G 5G",
                "KB/s",
                "2026年12月07日 10:11:18",
                "2026年12月07日 10:11:3",
                "翠单详情"), 1_796_600_000_000L);

        assertEquals("没有 ¥ 也要按收款人后面的独立金额行取值", 10, txn.amountFen);
        assertEquals(Bill.KIND_COLLECTION, txn.kind);
        assertEquals(Bill.TYPE_INCOME, txn.type);
        assertEquals("微信收款", txn.merchant);
        assertEquals("¥0.10", txn.amountRaw);
        assertTrue("应能自动入账，置信度=" + txn.confidence, txn.confidence >= 85);

        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(txn.txnTime);
        assertEquals(2026, c.get(Calendar.YEAR));
        assertEquals(Calendar.DECEMBER, c.get(Calendar.MONTH));
        assertEquals(7, c.get(Calendar.DAY_OF_MONTH));
        assertEquals(10, c.get(Calendar.HOUR_OF_DAY));
        assertEquals(11, c.get(Calendar.MINUTE));
    }

    @Test
    public void mlKitHandwritingVariants() {
        ParsedTxn txn = parser.parse(String.join("\n",
                "く",
                "10:|2",
                "转账时间",
                "收壽时间",
                "|你乙收部,資全し存入零钱",
                "¥0.10",
                "零钱余额",
                "0.00 5G 5G",
                "2026年/2月07日 10:11:18",
                "2026年12月07 日 10:11:3[",
                "零钱通七日年化1.001.",
                "转入零钱通,能赚又能花",
                "|账单详情",
                "|转入"), 1_796_600_000_000L);

        assertEquals(10, txn.amountFen);
        assertEquals(Bill.KIND_COLLECTION, txn.kind);
        assertEquals(Bill.TYPE_INCOME, txn.type);
        assertEquals("微信收款", txn.merchant);
        assertTrue("ML Kit 形近字也要能自动入账，置信度=" + txn.confidence,
                txn.confidence >= 85);
    }

    @Test
    public void ordinaryBillDetail_isNotReceipt() {
        assertTrue(!TransferReceiptParser.looksLike(String.join("\n",
                "账单详情", "-13.90", "交易成功", "支付时间", "2026-09-21 22:18:24",
                "商户全称", "淘宝闪购")));
    }
}
