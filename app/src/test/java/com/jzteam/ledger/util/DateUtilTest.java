package com.jzteam.ledger.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 日期工具的回归测试。
 * <p>
 * 重点是 {@code shiftMonth} 的跨年与跨月边界——统计页的「近 6 个月」柱状图、
 * 月度环比、上月对比都靠它算，错一个月图表就整体偏移。
 */
public class DateUtilTest {

    // ---------------- monthOf ----------------

    @Test
    public void monthOf_从日期取月份() {
        assertEquals("2026-12", DateUtil.monthOf("2026-12-05"));
        assertEquals("2026-01", DateUtil.monthOf("2026-01-31"));
    }

    @Test
    public void monthOf_输入太短回落当月() {
        // 不抛异常：调用方（列表分组）拿不到月份时退化成当前月
        assertEquals(DateUtil.currentMonth(), DateUtil.monthOf(null));
        assertEquals(DateUtil.currentMonth(), DateUtil.monthOf("2026"));
        assertEquals(DateUtil.currentMonth(), DateUtil.monthOf(""));
    }

    // ---------------- shiftMonth：跨年边界 ----------------

    @Test
    public void shiftMonth_加一个月() {
        assertEquals("2026-02", DateUtil.shiftMonth("2026-01", 1));
        assertEquals("2026-12", DateUtil.shiftMonth("2026-11", 1));
    }

    @Test
    public void shiftMonth_减一个月跨年() {
        // 1 月减 1 个月是去年 12 月，不是「0 月」
        assertEquals("2025-12", DateUtil.shiftMonth("2026-01", -1));
    }

    @Test
    public void shiftMonth_加一个月跨年() {
        assertEquals("2027-01", DateUtil.shiftMonth("2026-12", 1));
    }

    @Test
    public void shiftMonth_跨多个月() {
        assertEquals("2026-06", DateUtil.shiftMonth("2026-12", -6));
        assertEquals("2027-06", DateUtil.shiftMonth("2026-12", 6));
    }

    @Test
    public void shiftMonth_加减零不变() {
        assertEquals("2026-12", DateUtil.shiftMonth("2026-12", 0));
    }

    @Test
    public void shiftMonth_近六个月窗口() {
        // 统计页柱状图：从 endYm 往前数 6 个月（含当月）
        String endYm = "2026-12";
        String[] expect = {"2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"};
        for (int i = 0; i < expect.length; i++) {
            int delta = -(expect.length - 1 - i);
            assertEquals(expect[i], DateUtil.shiftMonth(endYm, delta));
        }
    }

    @Test
    public void shiftMonth_月末不溢出() {
        // 用 Calendar.add(MONTH) 而不是手动加减月份号：
        // 1 月 31 日加一个月不能变成「2 月 31 日」
        assertEquals("2026-02", DateUtil.shiftMonth("2026-01", 1));
    }

    // ---------------- 展示格式已移到 DateFormat ----------------
    //
    // 「2026年12月」「12月05日」这类展示串以前是 DateUtil 里的硬编码中文，
    // 现在改由 DateFormat 读 strings.xml 拼出来（要 Context，单测里没有）。
    // 所以这里只测 DateUtil 剩下的纯逻辑部分，格式本身靠 lint 兜底
    // （代码里不再出现硬编码文案，HardcodedText / SetTextI18n 必须为 0）。

    // ---------------- parseYear / parseMonth ----------------

    @Test
    public void parse_正常解析() {
        assertEquals(2026, DateUtil.parseYear("2026-12"));
        assertEquals(12, DateUtil.parseMonth("2026-12"));
        assertEquals(1, DateUtil.parseMonth("2026-01"));
    }

    @Test
    public void parse_脏输入回落当前值不抛异常() {
        // 防御：任何脏数据都不能让页面崩
        assertTrue(DateUtil.parseYear(null) > 2000);
        assertTrue(DateUtil.parseMonth(null) >= 1 && DateUtil.parseMonth(null) <= 12);
        assertTrue(DateUtil.parseYear("abc") > 2000);
        assertTrue(DateUtil.parseMonth("abc") >= 1 && DateUtil.parseMonth("abc") <= 12);
    }

    // ---------------- 今天 / 当月 ----------------

    @Test
    public void today_格式为yyyy_MM_dd() {
        String today = DateUtil.today();
        assertEquals(10, today.length());
        assertEquals('-', today.charAt(4));
        assertEquals('-', today.charAt(7));
    }

    @Test
    public void currentMonth_格式为yyyy_MM() {
        String ym = DateUtil.currentMonth();
        assertEquals(7, ym.length());
        assertEquals('-', ym.charAt(4));
        // 当月一定等于今天的前 7 位
        assertEquals(DateUtil.today().substring(0, 7), ym);
    }
}
