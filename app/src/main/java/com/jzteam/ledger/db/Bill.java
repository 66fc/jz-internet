package com.jzteam.ledger.db;

/**
 * 一条账单。
 * 金额统一用「分」存 long，避免浮点累加误差。
 */
public class Bill {

    public static final int TYPE_EXPENSE = 0;
    public static final int TYPE_INCOME = 1;

    public long id;
    public int type;
    public String category;
    public long amount;
    public String date;      // yyyy-MM-dd
    public String note;
    public long createdAt;   // 毫秒时间戳
    public String extId;     // 外部交易单号（导入去重用），手记为空

    public Bill() {
    }

    public Bill(int type, String category, long amount, String date, String note, long createdAt) {
        this.type = type;
        this.category = category;
        this.amount = amount;
        this.date = date;
        this.note = note;
        this.createdAt = createdAt;
    }

    public boolean isExpense() {
        return type == TYPE_EXPENSE;
    }
}
