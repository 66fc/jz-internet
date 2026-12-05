package com.jzteam.ledger.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 金额换算的回归测试。
 * <p>
 * 金额是这个 App 最核心的数据，历史上踩过的坑：
 * <ul>
 *   <li>浮点累加（0.1 + 0.2 != 0.3）——所以全程用「分」存 long</li>
 *   <li>{@code longValue()} 截断小数——所以必须 HALF_UP + longValueExact</li>
 *   <li>预算回显用 {@code existing / 100L} 整数除——123.45 元会显示成 123</li>
 * </ul>
 * 这些都是纯逻辑、不需要真机，跑 JUnit 最便宜。
 */
public class MoneyUtilTest {

    // ---------------- fen2yuan ----------------

    @Test
    public void fen2yuan_整数() {
        assertEquals("25.00", MoneyUtil.fen2yuan(2500L));
        assertEquals("0.00", MoneyUtil.fen2yuan(0L));
        assertEquals("1.00", MoneyUtil.fen2yuan(100L));
    }

    @Test
    public void fen2yuan_带小数() {
        // 预算回显就靠这个：12345 分必须显示 123.45，不能被整数除法吞掉
        assertEquals("123.45", MoneyUtil.fen2yuan(12345L));
        assertEquals("0.01", MoneyUtil.fen2yuan(1L));
        assertEquals("0.99", MoneyUtil.fen2yuan(99L));
    }

    @Test
    public void fen2yuan_四舍五入到分() {
        // 1234.5 分 → 12.35（HALF_UP）
        assertEquals("12.35", MoneyUtil.fen2yuan(1235L));
    }

    @Test
    public void fen2yuan_负数() {
        // 结余可能为负
        assertEquals("-25.00", MoneyUtil.fen2yuan(-2500L));
        assertEquals("-0.01", MoneyUtil.fen2yuan(-1L));
    }

    @Test
    public void fen2yuan_大额不转科学计数() {
        // toPlainString 而不是 toString：十亿级金额不能变成 1.0E7
        assertEquals("1000000000.00", MoneyUtil.fen2yuan(100_000_000_000L));
    }

    // ---------------- format ----------------

    @Test
    public void format_带货币符号() {
        assertEquals("¥25.00", MoneyUtil.format(2500L));
        assertEquals("¥0.00", MoneyUtil.format(0L));
        // 负数是「符号 + ¥ + 金额」，不是「¥-25.00」
        // （首页结余为负时会用到，符号位置和 formatWithSign 必须一致）
        assertEquals("-¥25.00", MoneyUtil.format(-2500L));
        assertEquals("-¥0.01", MoneyUtil.format(-1L));
    }

    @Test
    public void format_取绝对值不会因Long_MIN_VALUE溢出() {
        // Math.abs(Long.MIN_VALUE) 还是负数，这里必须用 BigDecimal.abs
        assertTrue(MoneyUtil.format(Long.MIN_VALUE).startsWith("-¥"));
        assertFalse(MoneyUtil.format(Long.MIN_VALUE).contains("-¥-"));
    }

    @Test
    public void formatWithSign_按类型加正负号() {
        assertEquals("-¥25.00", MoneyUtil.formatWithSign(2500L, 0));
        assertEquals("+¥25.00", MoneyUtil.formatWithSign(2500L, 1));
    }

    // ---------------- yuan2fen ----------------

    @Test
    public void yuan2fen_正常输入() {
        assertEquals(2550L, MoneyUtil.yuan2fen("25.5"));
        assertEquals(2500L, MoneyUtil.yuan2fen("25"));
        assertEquals(1L, MoneyUtil.yuan2fen("0.01"));
        assertEquals(12345L, MoneyUtil.yuan2fen("123.45"));
    }

    @Test
    public void yuan2fen_四舍五入而非截断() {
        // 12.345 元 → 1234.5 分 → HALF_UP 得 1235
        // 若用 longValue() 截断会得 1234，白丢 0.5 分
        assertEquals(1235L, MoneyUtil.yuan2fen("12.345"));
        assertEquals(1234L, MoneyUtil.yuan2fen("12.344"));
    }

    @Test
    public void yuan2fen_非法输入返回负一() {
        assertEquals(-1L, MoneyUtil.yuan2fen(null));
        assertEquals(-1L, MoneyUtil.yuan2fen(""));
        assertEquals(-1L, MoneyUtil.yuan2fen("   "));
        assertEquals(-1L, MoneyUtil.yuan2fen("abc"));
        assertEquals(-1L, MoneyUtil.yuan2fen("12.3.4"));
    }

    @Test
    public void yuan2fen_零与负数视为非法() {
        // 金额必须为正：0 元和负数都不该入库
        assertEquals(-1L, MoneyUtil.yuan2fen("0"));
        assertEquals(-1L, MoneyUtil.yuan2fen("0.00"));
        assertEquals(-1L, MoneyUtil.yuan2fen("-5"));
    }

    @Test
    public void yuan2fen_溢出返回负一而非回绕() {
        // longValue() 会静默回绕成负数；longValueExact() 抛异常被吃掉返回 -1
        assertEquals(-1L, MoneyUtil.yuan2fen("999999999999999999999"));
    }

    @Test
    public void yuan2fen_前后空格被容忍() {
        assertEquals(2550L, MoneyUtil.yuan2fen("  25.5  "));
    }

    // ---------------- 往返一致性 ----------------

    @Test
    public void 往返_分转元再转分不变() {
        // 注意：0 不在样本里——金额必须为正，yuan2fen("0.00") 按设计返回 -1（非法），
        // 所以 0 分不是「往返可还原」的合法输入。
        long[] samples = {1L, 99L, 100L, 2500L, 12345L, 999_999L};
        for (long fen : samples) {
            assertEquals("往返失败: " + fen, fen, MoneyUtil.yuan2fen(MoneyUtil.fen2yuan(fen)));
        }
    }

    @Test
    public void 往返_零分被当作非法金额拒绝() {
        // 0 元不该入库：手动记账输入 0 会产生一条没意义的账单
        assertEquals(-1L, MoneyUtil.yuan2fen(MoneyUtil.fen2yuan(0L)));
    }

    @Test
    public void 往返_元转分再转元保留两位() {
        String[] samples = {"0.01", "25.50", "123.45", "9999.99"};
        for (String yuan : samples) {
            assertEquals(yuan, MoneyUtil.fen2yuan(MoneyUtil.yuan2fen(yuan)));
        }
    }

    @Test
    public void 金额运算不出现浮点误差() {
        // 0.1 + 0.2 用 double 会得 0.30000000000000004；
        // 走「分」是整数加法，精确
        long a = MoneyUtil.yuan2fen("0.1");
        long b = MoneyUtil.yuan2fen("0.2");
        assertEquals(30L, a + b);
        assertEquals("0.30", MoneyUtil.fen2yuan(a + b));
        assertTrue(MoneyUtil.fen2yuan(a + b).equals("0.30"));
    }
}
