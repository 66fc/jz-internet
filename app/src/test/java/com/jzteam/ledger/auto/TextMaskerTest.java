package com.jzteam.ledger.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 通知原文脱敏的单元测试。
 * <p>
 * 重点不是「星号长得对不对」，而是两件事：
 * <ol>
 *   <li>标识类信息确实不再以原文出现在待入库文本里；</li>
 *   <li>金额、商户、时间这些诊断与对账需要的片段不能被误伤。</li>
 * </ol>
 */
public class TextMaskerTest {

    /** 订单号只保留前 4 位，金额原样保留 */
    @Test
    public void orderNo_masked_amountKept() {
        String masked = TextMasker.mask("付款成功23.00元 订单号：202612081830123456");

        assertTrue(masked.contains("订单号：2026****"));
        assertFalse(masked.contains("202612081830123456"));
        assertTrue("金额不能被脱敏破坏", masked.contains("23.00元"));
    }

    /** 手机号保留前三后四 */
    @Test
    public void phone_masked() {
        String masked = TextMasker.mask("如有疑问请联系13812345678");

        assertEquals("如有疑问请联系138****5678", masked);
    }

    /** 银行卡只留后四位，中间的空格不影响识别 */
    @Test
    public void bankCard_masked() {
        String masked = TextMasker.mask("尾号支付卡 6222 0212 3456 7890 123");

        assertFalse(masked.contains("6222 0212 3456 7890 123"));
        assertTrue(masked.contains("****0123"));
    }

    /** 身份证号整段打码 */
    @Test
    public void idCard_masked() {
        String masked = TextMasker.mask("身份证440104199001011234已核验");

        assertFalse(masked.contains("440104199001011234"));
        assertTrue(masked.contains("****"));
    }

    /** 邮箱保留首字母 */
    @Test
    public void email_masked() {
        String masked = TextMasker.mask("回执已发送至 zhangsan@example.com");

        assertEquals("回执已发送至 z***@example.com", masked);
    }

    /** 商户与时间不能被误伤 */
    @Test
    public void merchantAndTime_kept() {
        String masked = TextMasker.mask("12月08日18:30在星巴克消费23.00元");

        assertTrue(masked.contains("星巴克"));
        assertTrue(masked.contains("12月08日18:30"));
    }

    /** 超长文本按上限截断，避免把整段聊天记录写进诊断表 */
    @Test
    public void longText_truncated() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 800; i++) {
            sb.append('字');
        }
        String masked = TextMasker.mask(sb.toString(), 100);

        assertEquals(101, masked.length());
        assertTrue(masked.endsWith("…"));
    }

    /** null / 空串不抛异常 */
    @Test
    public void nullSafe() {
        assertEquals("", TextMasker.mask(null));
        assertEquals("", TextMasker.mask(""));
    }
}
