package com.jzteam.ledger.stats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 月度统计快照的序列化回归测试。
 * <p>
 * 这个对象要存进 SharedPreferences 再被页面读出来，是「后台算的数字」和
 * 「前台显示的数字」之间唯一的桥。格式一旦坏掉，统计页会静默显示「还没算过」，
 * 而且没有任何报错——所以序列化/反序列化必须严格测。
 */
public class MonthStatsTest {

    private static MonthStats sample() {
        return new MonthStats("2026-12", 12345L, 6789L,
                "2026-11", 10000L, 5000L, 1762900000000L);
    }

    // ---------------- 序列化往返 ----------------

    @Test
    public void 往返_字段完全一致() {
        MonthStats origin = sample();
        MonthStats back = MonthStats.fromRecord(origin.toRecord());

        assertNotNull(back);
        assertEquals(origin.ym, back.ym);
        assertEquals(origin.expense, back.expense);
        assertEquals(origin.income, back.income);
        assertEquals(origin.prevYm, back.prevYm);
        assertEquals(origin.prevExpense, back.prevExpense);
        assertEquals(origin.prevIncome, back.prevIncome);
        assertEquals(origin.updatedAt, back.updatedAt);
    }

    @Test
    public void 往返_零值也能还原() {
        MonthStats origin = new MonthStats("2026-01", 0L, 0L, "2025-12", 0L, 0L, 0L);
        MonthStats back = MonthStats.fromRecord(origin.toRecord());
        assertNotNull(back);
        assertEquals(0L, back.expense);
        assertEquals(0L, back.prevExpense);
    }

    @Test
    public void 往返_负数金额也能还原() {
        // 理论上不会为负，但格式不能因此崩
        MonthStats origin = new MonthStats("2026-01", -100L, -50L, "2025-12", -200L, -25L, 1L);
        MonthStats back = MonthStats.fromRecord(origin.toRecord());
        assertNotNull(back);
        assertEquals(-100L, back.expense);
        assertEquals(-200L, back.prevExpense);
    }

    // ---------------- 异常输入必须返回 null 而不是抛异常 ----------------

    @Test
    public void fromRecord_null返回null() {
        assertNull(MonthStats.fromRecord(null));
    }

    @Test
    public void fromRecord_空串返回null() {
        assertNull(MonthStats.fromRecord(""));
    }

    @Test
    public void fromRecord_字段不够返回null() {
        // 只有 3 个字段，远少于 8 个
        assertNull(MonthStats.fromRecord("1|2026-12|100"));
    }

    @Test
    public void fromRecord_数字格式错误返回null() {
        // expense 位置是 "abc"
        assertNull(MonthStats.fromRecord("1|2026-12|abc|0|2026-11|0|0|0"));
    }

    @Test
    public void fromRecord_版本号不认识返回null() {
        // 将来字段变了会升版本号，老版本读新格式必须拒绝而不是解析出错误数字
        assertNull(MonthStats.fromRecord("99|2026-12|100|0|2026-11|0|0|0"));
        assertNull(MonthStats.fromRecord("0|2026-12|100|0|2026-11|0|0|0"));
    }

    @Test
    public void fromRecord_不抛异常() {
        // 无论什么脏数据都不能抛——调用方按「还没有统计结果」处理
        String[] dirty = {null, "", "|", "|||||||", "a|b|c|d|e|f|g|h", "1|x|y|z|w|v|u|t"};
        for (String record : dirty) {
            assertNull("应当返回 null: " + record, MonthStats.fromRecord(record));
        }
    }

    // ---------------- 环比计算 ----------------

    @Test
    public void expenseDelta_本月减上月() {
        assertEquals(2345L, sample().expenseDelta());
    }

    @Test
    public void expenseDelta_花得更少为负() {
        MonthStats s = new MonthStats("2026-12", 8000L, 0L, "2026-11", 10000L, 0L, 0L);
        assertEquals(-2000L, s.expenseDelta());
    }

    @Test
    public void expenseRate_上月为零返回null() {
        // 除不尽也没意义，不能返回 Infinity 或 NaN
        MonthStats s = new MonthStats("2026-12", 100L, 0L, "2026-11", 0L, 0L, 0L);
        assertNull(s.expenseRate());
        assertNull(s.expenseRateText());
    }

    @Test
    public void expenseRate_正常百分比() {
        // 12345 vs 10000 → +23.45%
        Double rate = sample().expenseRate();
        assertNotNull(rate);
        assertEquals(23.45, rate, 0.001);
        assertEquals("+23.5%", sample().expenseRateText());
    }

    @Test
    public void expenseRate_下降带负号() {
        MonthStats s = new MonthStats("2026-12", 9000L, 0L, "2026-11", 10000L, 0L, 0L);
        assertEquals("-10.0%", s.expenseRateText());
    }

    @Test
    public void toRecord_肉眼可读() {
        // 格式约定：一行 '|' 分隔，答辩时能直接打印出来看
        String record = sample().toRecord();
        assertTrue(record.startsWith("1|"));
        assertEquals(8, record.split("\\|").length);
        assertTrue(record.contains("2026-12"));
    }
}
