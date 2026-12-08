package com.jzteam.ledger.recon;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 对账引擎的完整性测试。
 * <p>
 * 核心用例按提示词 10.1 构造：200 条官方账单，通知只覆盖 140 条（模拟 30% 漏记），
 * 断言漏掉的 60 条全部被判为 {@code importOnly}、无误记、差额为 0。
 * <p>
 * 注意：这里验证的是<b>算法层</b>的账目闭合。真正写库后还必须重新核对一次差额，
 * 不能拿这组数字当线上验收结论。
 */
public class MatchEngineTest {

    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60 * MINUTE;
    private static final long BASE = 1_796_000_000_000L; // 2026-12 附近，仅作为基准

    /** 造一条账单/账本记录 */
    private static TxnRow row(long id, long amountFen, int type, long at, String merchant) {
        return new TxnRow(id, amountFen, type, at, false, merchant);
    }

    private static final String[] MERCHANTS = {
            "星巴克", "瑞幸咖啡", "全家便利店", "美团外卖", "滴滴出行", "京东商城", "中国移动", "肯德基"
    };

    /** 200 条官方账单：金额、性质、时间都互不相同，避免组合匹配误命中 */
    private static List<TxnRow> officialBills(int count) {
        List<TxnRow> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int type;
            switch (i % 10) {
                case 7:
                    type = TxnRow.TYPE_INCOME;
                    break;
                case 8:
                    type = TxnRow.TYPE_TRANSFER;
                    break;
                case 9:
                    type = TxnRow.TYPE_REFUND;
                    break;
                default:
                    type = TxnRow.TYPE_EXPENSE;
            }
            long amount = 1000 + i * 137L;          // 10.00 起，每条差 1.37 元
            long at = BASE + i * 37 * MINUTE;       // 每条差 37 分钟，跨约 5 天
            list.add(row(10_000 + i, amount, type, at, MERCHANTS[i % MERCHANTS.length]));
        }
        return list;
    }

    /** 通知账本：只覆盖前 covered 条，时间偏 40 秒，商户一致 → 应全部走精确轮 */
    private static List<TxnRow> notificationLedger(List<TxnRow> bills, int covered) {
        List<TxnRow> list = new ArrayList<>();
        for (int i = 0; i < covered; i++) {
            TxnRow b = bills.get(i);
            list.add(row(i + 1, b.amountFen, b.type, b.occurredAt + 40_000, b.merchant));
        }
        return list;
    }

    // ==================== 核心完整性用例 ====================

    /** 200 条账单、只记了 140 条：漏的 60 条全部补记，无误记，差额为 0 */
    @Test
    public void completeness_200bills_140captured_60importOnly() {
        List<TxnRow> bills = officialBills(200);
        List<TxnRow> ledger = notificationLedger(bills, 140);

        MatchEngine.Report report = MatchEngine.match(ledger, bills);

        assertEquals("140 条应精确匹配", 140, report.matched);
        assertEquals("漏记的 60 条必须全部识别为待补记", 60, report.importOnly);
        assertEquals("不能把已记的账判成误记", 0, report.autoOnly);
        assertEquals("补记 + 标记之后差额必须归零", 0, report.diffAfter);
        assertTrue(report.complete());
        assertEquals(60, report.importOnlyRows.size());
    }

    /** 账本多出 10 条账单里没有的记录：标疑似误记，但不删除，差额仍为 0 */
    @Test
    public void completeness_extraLedgerRecords_areAutoOnlyNotDeleted() {
        List<TxnRow> bills = officialBills(200);
        List<TxnRow> ledger = notificationLedger(bills, 140);
        for (int i = 0; i < 10; i++) {
            ledger.add(row(90_000 + i, 777_000 + i * 3_100L, TxnRow.TYPE_EXPENSE,
                    BASE + 3 * HOUR + i * 11 * MINUTE, "线下小店" + i));
        }

        MatchEngine.Report report = MatchEngine.match(ledger, bills);

        assertEquals(140, report.matched);
        assertEquals(10, report.autoOnly);
        assertEquals(60, report.importOnly);
        assertEquals(0, report.diffAfter);
        assertEquals("疑似误记只能标记，不能悄悄从结果里消失", 10, report.autoOnlyRows.size());
    }

    // ==================== 三轮匹配 ====================

    /** 时间差了 10 小时、商户写法不同：精确轮不中，宽松轮按商户相似度认领 */
    @Test
    public void looseRound_matchesByMerchantSimilarity() {
        TxnRow bill = row(1, 2300, TxnRow.TYPE_EXPENSE, BASE, "星巴克(肇庆敏捷城店)");
        TxnRow ledger = row(11, 2300, TxnRow.TYPE_EXPENSE, BASE + 10 * HOUR, "星巴克");

        MatchEngine.Report report = MatchEngine.match(
                java.util.Collections.singletonList(ledger),
                java.util.Collections.singletonList(bill));

        assertEquals(1, report.matched);
        assertEquals(2, report.pairs.get(0).round);
        assertEquals(0, report.autoOnly);
        assertEquals(0, report.importOnly);
    }

    /** 商户完全对不上时，宁愿判成两边各一条，也不能错误合并 */
    @Test
    public void looseRound_rejectsUnrelatedMerchant() {
        TxnRow bill = row(1, 2300, TxnRow.TYPE_EXPENSE, BASE, "星巴克");
        TxnRow ledger = row(11, 2300, TxnRow.TYPE_EXPENSE, BASE + 10 * HOUR, "中石化加油站");

        MatchEngine.Report report = MatchEngine.match(
                java.util.Collections.singletonList(ledger),
                java.util.Collections.singletonList(bill));

        assertEquals(0, report.matched);
        assertEquals(1, report.autoOnly);
        assertEquals(1, report.importOnly);
    }

    /** 一笔 100 元账单对两笔 60+40 的账本记录：组合轮命中并记录拆单关系 */
    @Test
    public void splitRound_matchesSumWithinFiveMinutes() {
        TxnRow bill = row(1, 10_000, TxnRow.TYPE_EXPENSE, BASE, "京东商城");
        List<TxnRow> ledger = new ArrayList<>();
        ledger.add(row(11, 6_000, TxnRow.TYPE_EXPENSE, BASE - 60_000, "京东商城"));
        ledger.add(row(12, 4_000, TxnRow.TYPE_EXPENSE, BASE + 120_000, "京东商城"));

        MatchEngine.Report report = MatchEngine.match(ledger, java.util.Collections.singletonList(bill));

        assertEquals(2, report.matched);
        assertEquals(1, report.splits.size());
        assertEquals(10_000, report.splits.get(0).partsTotal());
        assertEquals(0, report.autoOnly);
        assertEquals(0, report.importOnly);
    }

    /** 组合匹配的时间跨度超过 5 分钟就不能拆单，否则会把两天的两笔消费拼成一笔 */
    @Test
    public void splitRound_rejectsWideTimeSpan() {
        TxnRow bill = row(1, 10_000, TxnRow.TYPE_EXPENSE, BASE, "京东商城");
        List<TxnRow> ledger = new ArrayList<>();
        ledger.add(row(11, 6_000, TxnRow.TYPE_EXPENSE, BASE - 30 * MINUTE, "京东商城"));
        ledger.add(row(12, 4_000, TxnRow.TYPE_EXPENSE, BASE + 30 * MINUTE, "京东商城"));

        MatchEngine.Report report = MatchEngine.match(ledger, java.util.Collections.singletonList(bill));

        assertEquals(0, report.matched);
        assertEquals(2, report.autoOnly);
        assertEquals(1, report.importOnly);
    }

    /** 退款不能和同额支出互相认领 */
    @Test
    public void refundNeverMatchesExpenseOfSameAmount() {
        TxnRow bill = row(1, 2300, TxnRow.TYPE_REFUND, BASE, "星巴克");
        TxnRow ledger = row(11, 2300, TxnRow.TYPE_EXPENSE, BASE + MINUTE, "星巴克");

        MatchEngine.Report report = MatchEngine.match(
                java.util.Collections.singletonList(ledger),
                java.util.Collections.singletonList(bill));

        assertEquals(0, report.matched);
        assertEquals(1, report.autoOnly);
        assertEquals(1, report.importOnly);
    }

    /** 同额同时间的两笔真实消费必须各配一条，不能两条挂到同一个账单上 */
    @Test
    public void oneToOne_neverDoubleClaimsSameBill() {
        TxnRow bill = row(1, 2300, TxnRow.TYPE_EXPENSE, BASE, "瑞幸咖啡");
        List<TxnRow> ledger = new ArrayList<>();
        ledger.add(row(11, 2300, TxnRow.TYPE_EXPENSE, BASE + 10_000, "瑞幸咖啡"));
        ledger.add(row(12, 2300, TxnRow.TYPE_EXPENSE, BASE + 70_000, "瑞幸咖啡"));

        MatchEngine.Report report = MatchEngine.match(ledger, java.util.Collections.singletonList(bill));

        assertEquals(1, report.matched);
        assertEquals("另一笔只能留在账本里等用户判断", 1, report.autoOnly);
        assertEquals(0, report.importOnly);
    }

    /** 空输入不抛异常 */
    @Test
    public void emptyInputs() {
        MatchEngine.Report report = MatchEngine.match(null, null);
        assertEquals(0, report.matched);
        assertEquals(0, report.autoOnly);
        assertEquals(0, report.importOnly);
        assertEquals(0, report.diffAfter);
        assertTrue(report.complete());
    }

    /** 差额为 0 的定义：剩余项都有归宿；剩余项数量本身仍要如实统计 */
    @Test
    public void diffAfter_isZeroOnlyWhenEverythingHasAHouse() {
        MatchEngine.Report report = MatchEngine.match(
                java.util.Collections.singletonList(row(1, 100, TxnRow.TYPE_EXPENSE, BASE, "A")),
                java.util.Collections.singletonList(row(2, 200, TxnRow.TYPE_EXPENSE, BASE, "B")));

        assertEquals(0, report.matched);
        assertEquals(0, report.diffAfter);
        assertEquals(1, report.autoOnly);
        assertEquals(1, report.importOnly);
        assertTrue("没有可配对的记录", report.pairs.isEmpty());
    }
}
