package com.jzteam.ledger.stats;

import java.util.Locale;

/**
 * 一次「月度统计」的结果快照。
 * <p>
 * 单位全部是「分」，和数据库、和 StatsFragment 保持同一口径：
 * 支出 = SUM(amount) WHERE date >= 'yyyy-MM-01' AND date < '下月-01' AND type = 0
 * 收入 = SUM(amount) WHERE date >= 'yyyy-MM-01' AND date < '下月-01' AND type = 1
 * （区间比较而非 LIKE 'yyyy-MM%'，为的是能走 (date, type) 复合索引）
 * <p>
 * 之所以单独抽一个类，是因为这个对象要跨进程边界存进 SharedPreferences，
 * 又要在页面里被读出来展示，字段和序列化格式集中在这里，改口径时只改一处。
 */
public class MonthStats {

    /** 记录格式版本号，将来字段变了可以按版本兼容老数据 */
    private static final int RECORD_VERSION = 1;

    /** 统计的月份 yyyy-MM */
    public final String ym;
    /** 本月支出（分） */
    public final long expense;
    /** 本月收入（分） */
    public final long income;
    /** 对比月份 yyyy-MM（上月） */
    public final String prevYm;
    /** 上月支出（分） */
    public final long prevExpense;
    /** 上月收入（分） */
    public final long prevIncome;
    /** 计算完成的时间戳（毫秒） */
    public final long updatedAt;

    public MonthStats(String ym, long expense, long income,
                      String prevYm, long prevExpense, long prevIncome, long updatedAt) {
        this.ym = ym;
        this.expense = expense;
        this.income = income;
        this.prevYm = prevYm;
        this.prevExpense = prevExpense;
        this.prevIncome = prevIncome;
        this.updatedAt = updatedAt;
    }

    /** 本月支出 - 上月支出（分），正数代表花得更多 */
    public long expenseDelta() {
        return expense - prevExpense;
    }

    /** 支出环比百分比；上月为 0 时返回 null（除不尽、也没意义） */
    public Double expenseRate() {
        if (prevExpense == 0) {
            return null;
        }
        return expenseDelta() * 100.0 / prevExpense;
    }

    /** "+12.3%" / "-5.0%" / null（上月无数据） */
    public String expenseRateText() {
        Double rate = expenseRate();
        if (rate == null) {
            return null;
        }
        return String.format(Locale.CHINA, "%+.1f%%", rate);
    }

    /**
     * 序列化成一行字符串，存 SharedPreferences。
     * 用 '|' 分隔而不引入 JSON 库，一行肉眼可读，答辩时也能直接打印出来看。
     */
    public String toRecord() {
        return RECORD_VERSION + "|" + ym + "|" + expense + "|" + income + "|"
                + prevYm + "|" + prevExpense + "|" + prevIncome + "|" + updatedAt;
    }

    /** 解析失败返回 null，调用方按「还没有统计结果」处理，不抛异常 */
    public static MonthStats fromRecord(String record) {
        if (record == null) {
            return null;
        }
        String[] parts = record.split("\\|");
        if (parts.length < 8) {
            return null;
        }
        try {
            int version = Integer.parseInt(parts[0]);
            if (version != RECORD_VERSION) {
                return null;
            }
            return new MonthStats(
                    parts[1],
                    Long.parseLong(parts[2]),
                    Long.parseLong(parts[3]),
                    parts[4],
                    Long.parseLong(parts[5]),
                    Long.parseLong(parts[6]),
                    Long.parseLong(parts[7]));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
