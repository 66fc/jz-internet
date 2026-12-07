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
    }

    @Test
    public void keepsAmountAndDateUntouched() {
        assertEquals("¥0.10\n2026年12月07日 10:11:35",
                OcrTextCorrector.correct("¥0.10\n2026年12月07日 10:11:35"));
    }
}
