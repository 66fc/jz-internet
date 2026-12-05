package com.jzteam.ledger.stats;

import android.content.Context;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.DateUtil;

/**
 * 统计口径的唯一实现点。
 * <p>
 * StatsFragment（前台）和 StatsService（后台）都只能调这里的方法，
 * 保证「两处数字对不上」这种 bug 从结构上就不可能发生。
 * <p>
 * 口径：所有金额来自 BillDao.sumByMonth(ym, type)，即
 * SELECT IFNULL(SUM(amount),0) FROM bill WHERE date >= 'yyyy-MM-01' AND date < '下月-01' AND type = ?
 * 注意是**区间比较**而不是 LIKE 'yyyy-MM%'——LIKE 前缀通配用不上索引，
 * 区间可以走 (date, type) 复合索引（见 BillDao.monthRange 的说明）。
 * 金额单位是「分」，不做任何浮点换算。
 */
public final class StatsCalculator {

    private StatsCalculator() {
    }

    /** 计算某个月的统计快照（纯计算，不落盘，可在任意线程调用） */
    public static MonthStats compute(Context context, String ym) {
        BillDao dao = new BillDao(context);
        long expense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);
        long income = dao.sumByMonth(ym, Bill.TYPE_INCOME);

        String prevYm = DateUtil.shiftMonth(ym, -1);
        long prevExpense = dao.sumByMonth(prevYm, Bill.TYPE_EXPENSE);
        long prevIncome = dao.sumByMonth(prevYm, Bill.TYPE_INCOME);

        return new MonthStats(ym, expense, income, prevYm, prevExpense, prevIncome,
                System.currentTimeMillis());
    }

    /** 计算 + 写入 SharedPreferences，Service / JobService 都走这一个入口 */
    public static MonthStats computeAndSave(Context context, String ym) {
        MonthStats stats = compute(context, ym);
        StatsStore.save(context, stats);
        return stats;
    }
}
