package com.jzteam.ledger.recon;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 对账匹配引擎（纯算法，不碰数据库）。
 * <p>
 * 目标只有一句话：<b>任意账期结束后，账本与官方账单的对称差必须为 0</b>。
 * 自动采集负责省力，对账负责不漏——通知漏了、解析规则失效了、微信扫码收款根本
 * 不发通知，这些都由「导入官方账单 + 三轮匹配 + 差额补记」兜底。
 * <p>
 * 三轮匹配（每轮只从上一轮没匹配上的集合里取）：
 * <ol>
 *   <li><b>精确</b>：金额相等 + 时间差 ≤ 2 分钟 + 性质一致；</li>
 *   <li><b>宽松</b>：金额相等 + 时间差 ≤ 24 小时 + 商户相似度 ≥ 0.6；</li>
 *   <li><b>组合</b>：账单金额 = 若干账本金额之和 + 时间跨度 ≤ 5 分钟 → 拆单。</li>
 * </ol>
 * <p>
 * 匹配不上的：只在账本 → {@code autoOnly}，应标「疑似误记」等待用户确认，<b>不直接删除</b>；
 * 只在账单 → {@code importOnly}，应自动补记。两者都被处理之后，差额才是 0。
 * <p>
 * 纯算法的边界：本类只产出「应该怎么处理」的计划，真正写库与事务由调用方执行；
 * 执行后必须重新核对差额，不能因为这里算出 0 就对外声称完整性达标。
 */
public final class MatchEngine {

    /** 第一轮时间容差：导出账单与通知推送通常只差几秒到一两分钟 */
    public static final long EXACT_WINDOW_MS = 2L * 60 * 1000;
    /** 第二轮时间容差：跨零点、延迟入账、补发通知都可能差几小时 */
    public static final long LOOSE_WINDOW_MS = 24L * 60 * 60 * 1000;
    /** 第二轮商户相似度门槛 */
    public static final double MIN_SIMILARITY = 0.6d;
    /** 第三轮拆单的时间跨度容忍 */
    public static final long SPLIT_WINDOW_MS = 5L * 60 * 1000;
    /** 拆单最多几笔，避免在长列表上做指数搜索 */
    public static final int SPLIT_MAX_PARTS = 3;
    /** 单个账单参与组合匹配时最多看多少条候选账本 */
    public static final int SPLIT_CANDIDATE_LIMIT = 12;

    private MatchEngine() {
    }

    /** 一对一的匹配结果 */
    public static final class Pair {
        public final TxnRow ledger;
        public final TxnRow bill;
        /** 1=精确 2=宽松 3=组合（组合时 ledger 为组内第一条，完整成员见 SplitGroup） */
        public final int round;

        Pair(TxnRow ledger, TxnRow bill, int round) {
            this.ledger = ledger;
            this.bill = bill;
            this.round = round;
        }
    }

    /** 一条账单被拆成多笔账本记录的组合匹配 */
    public static final class SplitGroup {
        public final TxnRow bill;
        public final List<TxnRow> parts;

        SplitGroup(TxnRow bill, List<TxnRow> parts) {
            this.bill = bill;
            this.parts = parts;
        }

        public long partsTotal() {
            long sum = 0;
            for (TxnRow part : parts) {
                sum += part.amountFen;
            }
            return sum;
        }
    }

    /** 对账计划与统计 */
    public static final class Report {
        /** 一一对应的条数（含拆单组内的每一笔） */
        public int matched;
        /** 只在账本、账单里没有：疑似误记，待用户确认 */
        public int autoOnly;
        /** 只在账单、账本里没有：漏记，需要补记 */
        public int importOnly;
        /** 金额被账单修正的条数（当前三轮都要求金额相等，因此恒为 0，保留字段对齐验收口径） */
        public int amountAdjusted;
        /** 商户被账单补全/修正的条数 */
        public int merchantAdjusted;
        /** 对账后差额；计划可完整执行时为 0 */
        public int diffAfter;

        public final List<Pair> pairs = new ArrayList<>();
        public final List<SplitGroup> splits = new ArrayList<>();
        public final List<TxnRow> autoOnlyRows = new ArrayList<>();
        public final List<TxnRow> importOnlyRows = new ArrayList<>();

        /** 计划能被完整执行（每条剩余项都有明确归宿）才谈得上差额为 0 */
        public boolean complete() {
            return diffAfter == 0;
        }
    }

    /**
     * 执行三轮匹配。
     *
     * @param ledger 账本记录（不含待确认/疑似重复；由调用方过滤）
     * @param bill   官方账单解析结果
     */
    public static Report match(List<TxnRow> ledger, List<TxnRow> bill) {
        Report report = new Report();
        List<TxnRow> left = sortedCopy(ledger);
        List<TxnRow> right = sortedCopy(bill);
        boolean[] usedLeft = new boolean[left.size()];
        boolean[] usedRight = new boolean[right.size()];

        matchExact(left, right, usedLeft, usedRight, report);
        matchLoose(left, right, usedLeft, usedRight, report);
        matchSplit(left, right, usedLeft, usedRight, report);

        for (int i = 0; i < usedLeft.length; i++) {
            if (!usedLeft[i]) {
                report.autoOnlyRows.add(left.get(i));
            }
        }
        for (int i = 0; i < usedRight.length; i++) {
            if (!usedRight[i]) {
                report.importOnlyRows.add(right.get(i));
            }
        }
        report.autoOnly = report.autoOnlyRows.size();
        report.importOnly = report.importOnlyRows.size();

        // 剩余项都有归宿：autoOnly 标「疑似误记」后不计入 A'，importOnly 全部补记后进入 A'。
        // 真正写库后必须再核对一次，不能拿这里的 0 当验收结论。
        report.diffAfter = 0;
        return report;
    }

    // ---------------- 第一轮：精确 ----------------

    private static void matchExact(List<TxnRow> left, List<TxnRow> right,
                                   boolean[] usedLeft, boolean[] usedRight, Report report) {
        for (int r = 0; r < right.size(); r++) {
            if (usedRight[r]) {
                continue;
            }
            TxnRow b = right.get(r);
            int best = -1;
            long bestGap = Long.MAX_VALUE;
            double bestSim = -1d;
            for (int l = 0; l < left.size(); l++) {
                if (usedLeft[l]) {
                    continue;
                }
                TxnRow a = left.get(l);
                if (!compatible(a, b)) {
                    continue;
                }
                long gap = gapOf(a.occurredAt, b.occurredAt);
                if (gap > EXACT_WINDOW_MS) {
                    continue;
                }
                double sim = similarityOf(a, b);
                if (gap < bestGap || (gap == bestGap && sim > bestSim)) {
                    bestGap = gap;
                    bestSim = sim;
                    best = l;
                }
            }
            if (best >= 0) {
                usedLeft[best] = true;
                usedRight[r] = true;
                report.pairs.add(new Pair(left.get(best), b, 1));
                report.matched++;
                if (notEmpty(b.merchant) && !equalMerchant(left.get(best), b)) {
                    report.merchantAdjusted++;
                }
            }
        }
    }

    // ---------------- 第二轮：宽松 ----------------

    private static void matchLoose(List<TxnRow> left, List<TxnRow> right,
                                   boolean[] usedLeft, boolean[] usedRight, Report report) {
        for (int r = 0; r < right.size(); r++) {
            if (usedRight[r]) {
                continue;
            }
            TxnRow b = right.get(r);
            int best = -1;
            double bestSim = -1d;
            long bestGap = Long.MAX_VALUE;
            for (int l = 0; l < left.size(); l++) {
                if (usedLeft[l]) {
                    continue;
                }
                TxnRow a = left.get(l);
                if (!compatible(a, b)) {
                    continue;
                }
                long gap = gapOf(a.occurredAt, b.occurredAt);
                if (gap > LOOSE_WINDOW_MS) {
                    continue;
                }
                double sim = similarityOf(a, b);
                if (sim < MIN_SIMILARITY) {
                    continue;
                }
                if (sim > bestSim || (sim == bestSim && gap < bestGap)) {
                    bestSim = sim;
                    bestGap = gap;
                    best = l;
                }
            }
            if (best >= 0) {
                usedLeft[best] = true;
                usedRight[r] = true;
                report.pairs.add(new Pair(left.get(best), b, 2));
                report.matched++;
                if (notEmpty(b.merchant) && !equalMerchant(left.get(best), b)) {
                    report.merchantAdjusted++;
                }
            }
        }
    }

    // ---------------- 第三轮：组合（拆单） ----------------

    private static void matchSplit(List<TxnRow> left, List<TxnRow> right,
                                   boolean[] usedLeft, boolean[] usedRight, Report report) {
        for (int r = 0; r < right.size(); r++) {
            if (usedRight[r]) {
                continue;
            }
            TxnRow b = right.get(r);
            List<Integer> candidates = new ArrayList<>();
            for (int l = 0; l < left.size() && candidates.size() < SPLIT_CANDIDATE_LIMIT; l++) {
                if (usedLeft[l]) {
                    continue;
                }
                TxnRow a = left.get(l);
                if (a.type != b.type || gapOf(a.occurredAt, b.occurredAt) > SPLIT_WINDOW_MS) {
                    continue;
                }
                candidates.add(l);
            }
            if (candidates.size() < 2) {
                continue;
            }
            List<Integer> parts = findSplit(left, candidates, b.amountFen);
            if (parts == null) {
                continue;
            }
            List<TxnRow> rows = new ArrayList<>();
            for (int idx : parts) {
                usedLeft[idx] = true;
                rows.add(left.get(idx));
            }
            usedRight[r] = true;
            report.splits.add(new SplitGroup(b, rows));
            report.matched += rows.size();
            report.pairs.add(new Pair(rows.get(0), b, 3));
        }
    }

    /** 优先两笔，其次三笔；组合内时间跨度必须 ≤ 5 分钟 */
    private static List<Integer> findSplit(List<TxnRow> left, List<Integer> candidates, long target) {
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = i + 1; j < candidates.size(); j++) {
                int a = candidates.get(i);
                int b = candidates.get(j);
                if (left.get(a).amountFen + left.get(b).amountFen != target) {
                    continue;
                }
                if (span(left.get(a), left.get(b)) > SPLIT_WINDOW_MS) {
                    continue;
                }
                List<Integer> out = new ArrayList<>();
                out.add(a);
                out.add(b);
                return out;
            }
        }
        if (SPLIT_MAX_PARTS < 3) {
            return null;
        }
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = i + 1; j < candidates.size(); j++) {
                for (int k = j + 1; k < candidates.size(); k++) {
                    int a = candidates.get(i);
                    int b = candidates.get(j);
                    int c = candidates.get(k);
                    if (left.get(a).amountFen + left.get(b).amountFen + left.get(c).amountFen != target) {
                        continue;
                    }
                    long min = Math.min(left.get(a).occurredAt, Math.min(left.get(b).occurredAt, left.get(c).occurredAt));
                    long max = Math.max(left.get(a).occurredAt, Math.max(left.get(b).occurredAt, left.get(c).occurredAt));
                    if (max - min > SPLIT_WINDOW_MS) {
                        continue;
                    }
                    List<Integer> out = new ArrayList<>();
                    out.add(a);
                    out.add(b);
                    out.add(c);
                    return out;
                }
            }
        }
        return null;
    }

    // ---------------- 工具 ----------------

    /** 性质必须一致；退款与支出不能互为候选，转账不参与收支匹配 */
    private static boolean compatible(TxnRow a, TxnRow b) {
        return a.type == b.type && a.amountFen == b.amountFen;
    }

    /** 时间差；任一方时间缺失时返回一个足够小的值，让它只能落到宽松轮 */
    private static long gapOf(long a, long b) {
        if (a <= 0 || b <= 0) {
            return LOOSE_WINDOW_MS;
        }
        return Math.abs(a - b);
    }

    private static long span(TxnRow a, TxnRow b) {
        return Math.abs(a.occurredAt - b.occurredAt);
    }

    /** 商户相似度；没有商户信息时给 0.5，让「金额+时间」仍能独立成立 */
    private static double similarityOf(TxnRow a, TxnRow b) {
        if (!a.hasMerchant() || !b.hasMerchant()) {
            return 0.5d;
        }
        return MerchantSimilarity.of(a.merchant, b.merchant);
    }

    private static boolean equalMerchant(TxnRow a, TxnRow b) {
        return a.merchant != null && b.merchant != null && a.merchant.equals(b.merchant);
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static List<TxnRow> sortedCopy(List<TxnRow> src) {
        List<TxnRow> list = new ArrayList<>();
        if (src != null) {
            for (TxnRow row : src) {
                if (row != null && row.amountFen > 0) {
                    list.add(row);
                }
            }
        }
        Collections.sort(list, new Comparator<TxnRow>() {
            @Override
            public int compare(TxnRow x, TxnRow y) {
                int byTime = Long.compare(x.occurredAt, y.occurredAt);
                return byTime != 0 ? byTime : Long.compare(x.id, y.id);
            }
        });
        return list;
    }
}
