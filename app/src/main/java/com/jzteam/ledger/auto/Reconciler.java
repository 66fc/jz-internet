package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 官方账单与通知记账的对账。
 * <p>
 * 要解决的是一件事：<b>同一笔钱不能记两遍，也不能因为漏了一条通知就少记一笔</b>。
 * 通知先到、官方账单后到，是最常见的顺序；如果导入时不认人，同一笔消费就会变成两条。
 * </p>
 *
 * <p>匹配规则（按可靠性从高到低）：</p>
 * <ol>
 *   <li>官方单号相同 —— 在导入解析阶段已经用过 ext_id 唯一索引挡掉，这里不再处理；</li>
 *   <li>方向相同（支出/收入）+ 金额相同 + 日期相差不超过 1 天 + 商户不冲突 —— 视为同一笔，
 *       把单号补到原账单上，不新增；</li>
 *   <li>金额与日期都对得上，但方向相反 —— 记冲突：不新增、不覆盖，把原账单退回待确认，
 *       让人来判断。方向相反时两条都留就会双倍记账，两条都不留就会漏账，只能交给用户；
 *       匹配不上的官方账单 —— 新增，来源标 {@code IMPORT}，对账状态直接记为已对账（有官方凭证）。</li>
 * </ol>
 *
 * <p>匹配是<b>一对一</b>的：同一份账单里两笔同额消费会各自认领一条通知账单，
 * 不会两条都挂到同一条上。认领顺序按交易时间最近优先。</p>
 */
public final class Reconciler {

    /** 日期容差：账单导出按「交易时间」计，通知按「推送时间」计，跨零点、延迟几小时都很常见 */
    private static final int DAY_TOLERANCE = 1;

    /** 通知早于这个时长还没在官方账单里出现，才认定「账单缺失」，否则可能只是账单还没生成 */
    private static final long ORPHAN_MIN_AGE_MS = 24L * 60 * 60 * 1000;

    private Reconciler() {
    }

    /** 一条待执行的动作 */
    public static final class Action {
        public static final int MERGE = 1;
        public static final int INSERT = 2;
        public static final int CONFLICT = 3;

        public final int kind;
        /** MERGE / CONFLICT 时指向已有账单；INSERT 时为 null */
        public final Bill existing;
        /** 官方账单解析出来的那条 */
        public final Bill incoming;

        Action(int kind, Bill existing, Bill incoming) {
            this.kind = kind;
            this.existing = existing;
            this.incoming = incoming;
        }
    }

    public static final class Plan {
        public final List<Action> actions = new ArrayList<>();
        public final List<Bill> orphans = new ArrayList<>();
        public int matched;
        public int inserted;
        public int conflicts;

        public int total() {
            return actions.size();
        }
    }

    /**
     * 只读地算一遍「会怎么处理」，给预览用。
     * <p>不写库的原因：预览阶段用户还可能取消，提前写进去就得回滚，不如一次算清再执行。</p>
     */
    public static Plan plan(BillDao dao, List<Bill> parsed) {
        return plan(dao, parsed, null, null);
    }

    /**
     * @param dateFrom 账单文件覆盖的起始日（可空，空则用解析结果推）
     * @param dateTo   账单文件覆盖的结束日
     *                 <p>
     *                 为什么要单独传：用户重复导入同一份账单时，所有行都被判为重复、{@code parsed} 为空，
     *                 但「通知记了、这份账单里没有」的那几笔仍然应该被标出来。没有文件区间就做不到。
     *                 </p>
     */
    public static Plan plan(BillDao dao, List<Bill> parsed, String dateFrom, String dateTo) {
        Plan plan = new Plan();
        List<Bill> rows = parsed == null ? new ArrayList<Bill>() : parsed;
        String minDay = dateFrom != null ? dateFrom : minDate(rows);
        String maxDay = dateTo != null ? dateTo : maxDate(rows);
        if (minDay == null || maxDay == null) {
            return plan;
        }
        String from = shiftDays(minDay, -DAY_TOLERANCE);
        String to = shiftDays(maxDay, DAY_TOLERANCE);
        List<Bill> candidates = dao.queryReconCandidates(from, to);
        boolean[] used = new boolean[candidates.size()];

        for (Bill in : rows) {
            int best = -1;
            long bestGap = Long.MAX_VALUE;
            int conflictIdx = -1;
            for (int i = 0; i < candidates.size(); i++) {
                if (used[i]) {
                    continue;
                }
                Bill c = candidates.get(i);
                if (Math.abs(c.amount) != Math.abs(in.amount)) {
                    continue;
                }
                if (dayGap(c.date, in.date) > DAY_TOLERANCE) {
                    continue;
                }
                // 商户都非空却对不上，说明是另一笔：宁可新增，也不能把两笔消费并成一笔
                if (notEmpty(c.merchant) && notEmpty(in.merchant)
                        && !c.merchant.equals(in.merchant)) {
                    continue;
                }
                if (c.type != in.type) {
                    // 同额同日但方向相反：两条都留会双倍记账，都不留会漏账，只能交给用户
                    if (conflictIdx < 0) {
                        conflictIdx = i;
                    }
                    continue;
                }
                long gap = Math.abs(c.txnTime - in.txnTime);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = i;
                }
            }
            if (best >= 0) {
                used[best] = true;
                plan.actions.add(new Action(Action.MERGE, candidates.get(best), in));
                plan.matched++;
            } else if (conflictIdx >= 0) {
                used[conflictIdx] = true;
                plan.actions.add(new Action(Action.CONFLICT, candidates.get(conflictIdx), in));
                plan.conflicts++;
            } else {
                plan.actions.add(new Action(Action.INSERT, null, in));
                plan.inserted++;
            }
        }

        // 官方账单覆盖的区间里，通知记过却找不到对应账单的：标「仅通知」，提示用户核对
        long now = System.currentTimeMillis();
        for (int i = 0; i < candidates.size(); i++) {
            if (used[i]) {
                continue;
            }
            Bill c = candidates.get(i);
            long stamp = c.txnTime > 0 ? c.txnTime : c.createdAt;
            if (stamp > 0 && now - stamp < ORPHAN_MIN_AGE_MS) {
                continue;
            }
            plan.orphans.add(c);
        }
        return plan;
    }

    public static final class Result {
        public int matched;
        public int inserted;
        public int conflicts;
        public int notifyOnly;
    }

    /** 执行计划：补单号 / 新增 / 冲突退回待确认 / 标记仅通知 */
    public static Result apply(BillDao dao, Plan plan) {
        Result r = new Result();
        if (plan == null) {
            return r;
        }
        for (Action a : plan.actions) {
            if (a.kind == Action.MERGE) {
                dao.attachExtId(a.existing.id, a.incoming.extId, Bill.RECON_DONE);
                // 通知侧往往没有商户（微信不给），官方账单里有——顺手补上，之后分类更准
                if (!notEmpty(a.existing.merchant) && notEmpty(a.incoming.merchant)) {
                    dao.fillMerchant(a.existing.id, a.incoming.merchant);
                }
                r.matched++;
            } else if (a.kind == Action.INSERT) {
                Bill b = a.incoming;
                b.source = Bill.SOURCE_IMPORT;
                b.recon = Bill.RECON_DONE;
                if (dao.insert(b) > 0) {
                    r.inserted++;
                }
            } else if (a.kind == Action.CONFLICT) {
                // 不新增也不删：把原账单退回待确认，让用户看到「账单与通知方向不一致」
                dao.updateStatus(a.existing.id, Bill.STATUS_PENDING);
                dao.attachExtId(a.existing.id, a.incoming.extId, Bill.RECON_BILL_ONLY);
                r.conflicts++;
            }
        }
        for (Bill c : plan.orphans) {
            dao.attachExtId(c.id, null, Bill.RECON_NOTIFY_ONLY);
            r.notifyOnly++;
        }
        return r;
    }

    // ---------------- 日期工具 ----------------

    private static String minDate(List<Bill> list) {
        String min = null;
        for (Bill b : list) {
            if (notEmpty(b.date) && (min == null || b.date.compareTo(min) < 0)) {
                min = b.date;
            }
        }
        return min;
    }

    private static String maxDate(List<Bill> list) {
        String max = null;
        for (Bill b : list) {
            if (notEmpty(b.date) && (max == null || b.date.compareTo(max) > 0)) {
                max = b.date;
            }
        }
        return max;
    }

    private static final String DAY = "yyyy-MM-dd";

    private static String shiftDays(String day, int delta) {
        if (day == null) {
            return "1970-01-01";
        }
        Calendar c = Calendar.getInstance();
        try {
            c.setTime(new SimpleDateFormat(DAY, Locale.ROOT).parse(day));
        } catch (Exception e) {
            return day;
        }
        c.add(Calendar.DAY_OF_MONTH, delta);
        return new SimpleDateFormat(DAY, Locale.ROOT).format(c.getTime());
    }

    /** 两个 yyyy-MM-dd 相差几天；解析失败返回一个足够大的值，让调用方自然放弃匹配 */
    static int dayGap(String a, String b) {
        if (!notEmpty(a) || !notEmpty(b)) {
            return Integer.MAX_VALUE;
        }
        try {
            SimpleDateFormat f = new SimpleDateFormat(DAY, Locale.ROOT);
            long diff = f.parse(a).getTime() - f.parse(b).getTime();
            return (int) Math.abs(diff / (24L * 60 * 60 * 1000));
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** 冲突清单：界面上按时间倒序列出，方便对照 */
    public static List<Bill> conflictBills(Plan plan) {
        List<Bill> out = new ArrayList<>();
        if (plan == null) {
            return out;
        }
        for (Action a : plan.actions) {
            if (a.kind == Action.CONFLICT) {
                out.add(a.existing);
            }
        }
        Collections.sort(out, new Comparator<Bill>() {
            @Override
            public int compare(Bill x, Bill y) {
                return Long.compare(y.txnTime, x.txnTime);
            }
        });
        return out;
    }
}
