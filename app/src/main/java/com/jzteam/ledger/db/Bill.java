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
    // 云同步字段
    public String syncUuid;  // 稳定 UUID，服务端按它做业务唯一键
    public long updatedAt;   // 最后修改时间（毫秒）
    public boolean dirty;    // true=本地改过未推云端
    /** 云端标记为已删除：落库时要从本地删掉（不进 bill 表，只用于传递） */
    public boolean remoteDeleted;

    public Bill() {
    }

    public Bill(int type, String category, long amount, String date, String note, long createdAt) {
        this.type = type;
        this.category = category;
        this.amount = amount;
        this.date = date;
        this.note = note;
        this.createdAt = createdAt;
        // 新账单立刻打脏标并带 UUID：下次同步时推上去
        this.syncUuid = java.util.UUID.randomUUID().toString();
        this.updatedAt = System.currentTimeMillis();
        this.dirty = true;
    }

    public boolean isExpense() {
        return type == TYPE_EXPENSE;
    }
}
