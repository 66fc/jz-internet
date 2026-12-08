package com.jzteam.ledger.screenshot;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** OCR 形近字纠正，只修字段词，不动金额和时间。 */
public class OcrTextCorrectorTest {

    @Test
    public void correctsReceiptFieldWords() {
        assertEquals("awl收款", OcrTextCorrector.correct("awl收舞"));
        assertEquals("收款时间", OcrTextCorrector.correct("收專时间"));
        assertEquals("账单详情", OcrTextCorrector.correct("翠单详情"));
        assertEquals("你已收款，资金已存入零钱",
                OcrTextCorrector.correct("你乙收部，資全し存入零钱"));
        assertEquals("支付时间", OcrTextCorrector.correct("支付时闻"));
        assertEquals("付款方式", OcrTextCorrector.correct("甘部方式"));
        assertEquals("海底捞火锅益华国际广场",
                OcrTextCorrector.correct("海底撈火揚益华国际广场"));
        assertEquals("抖音电商商家", OcrTextCorrector.correct("料音电南南家"));
        assertEquals("交易详情", OcrTextCorrector.correct("交易详精"));
        assertEquals("清远市清城区", OcrTextCorrector.correct("清远市清或区"));
        assertEquals("杭州深度求索人工智能", OcrTextCorrector.correct("杭州深度本索人工智能"));
    }

    @Test
    public void keepsAmountAndDateUntouched() {
        assertEquals("¥0.10\n2026年12月07日 10:11:35",
                OcrTextCorrector.correct("¥0.10\n2026年12月07日 10:11:35"));
    }
}
