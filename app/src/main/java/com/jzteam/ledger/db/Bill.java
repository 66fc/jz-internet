package com.jzteam.ledger.db;

/**
 * 一条账单。
 * 金额统一用「分」存 long，避免浮点累加误差。
 */
public class Bill {

    public static final int TYPE_EXPENSE = 0;
    public static final int TYPE_INCOME = 1;

    /** 来源：手工记一笔 */
    public static final int SOURCE_MANUAL = 0;
    /** 来源：微信 / 支付宝支付通知自动识别 */
    public static final int SOURCE_NOTIFY = 1;
    /** 来源：官方账单导入 */
    public static final int SOURCE_IMPORT = 2;
    /** 来源：支付截图本机 OCR 识别 */
    public static final int SOURCE_SCREENSHOT = 3;
    /** 来源：无障碍读屏（用户单独开启后，读取支付结果页文字） */
    public static final int SOURCE_A11Y = 4;

    /**
     * 交易性质。
     * <p>
     * 与 {@link #type} 的区别：type 只表达「钱进 / 钱出」，kind 表达「这是什么钱」。
     * 退款既不是普通支出也不是收入，转账和红包也不该进消费统计——这些用 type 一个字段
     * 表达不了，加了 kind 之后统计口径可以按 kind 过滤，不用改已有账单的 type 语义。
     */
    public static final int KIND_NORMAL = 0;
    public static final int KIND_REFUND = 1;
    public static final int KIND_TRANSFER = 2;
    public static final int KIND_REDPACKET = 3;
    /** 收款（别人付给你），与「转账」区分：收款是经营性/劳务收入，转账是资金往来 */
    public static final int KIND_COLLECTION = 4;

    /** 交易状态：待确认（置信度不足或有歧义，等用户处理） */
    public static final int STATUS_PENDING = 0;
    /** 交易状态：已确认（正常账单，参与统计） */
    public static final int STATUS_CONFIRMED = 1;
    /** 交易状态：已忽略（用户主动丢弃，不参与统计） */
    public static final int STATUS_IGNORED = 2;

    /** 对账状态：未与官方账单核对（通知独有） */
    public static final int RECON_NONE = 0;
    /** 对账状态：通知与官方账单已匹配 */
    public static final int RECON_DONE = 1;
    /** 对账状态：只有通知，官方账单里没有（可能漏记/待补账单） */
    public static final int RECON_NOTIFY_ONLY = 2;
    /** 对账状态：只有官方账单，通知缺失（导入补录） */
    public static final int RECON_BILL_ONLY = 3;

    public long id;
    public int type;
    public String category;
    public long amount;
    public String date;      // yyyy-MM-dd
    public String note;
    public long createdAt;   // 毫秒时间戳（写入时间）
    public String extId;     // 外部交易单号（导入去重用），手记为空
    // 云同步字段
    public String syncUuid;  // 稳定 UUID，服务端按它做业务唯一键
    public long updatedAt;   // 最后修改时间（毫秒）
    public boolean dirty;    // true=本地改过未推云端
    /** 云端标记为已删除：落库时要从本地删掉（不进 bill 表，只用于传递） */
    public boolean remoteDeleted;

    // ---------------- v9：自动记账 ----------------
    /** 交易来源，见 SOURCE_* */
    public int source = SOURCE_MANUAL;
    /** 交易性质，见 KIND_* */
    public int kind = KIND_NORMAL;
    /** 商户 / 对方名称；识别不出为 null（会进待确认） */
    public String merchant;
    /** 真实交易时间（毫秒）。通知里的交易时间优先，缺失时回落 createdAt */
    public long txnTime;
    /** 交易状态，见 STATUS_* */
    public int status = STATUS_CONFIRMED;
    /** 对账状态，见 RECON_* */
    public int recon = RECON_NONE;
    /** 退款的原始交易 sync_uuid；非退款为 null */
    public String refundOf;
    /** 本条（原交易）已累计退回的金额，分 */
    public long refundedSum;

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

    /** 是否是自动来源（通知 / 截图 / 无障碍）：可以互相去重，但不与手工、导入自动合并 */
    public static boolean isAutoSource(int source) {
        return source == SOURCE_NOTIFY || source == SOURCE_SCREENSHOT || source == SOURCE_A11Y;
    }

    /** 转账 / 红包 / 收款：属于资金往来，默认不计入消费统计 */
    public boolean isTransferLike() {
        return kind == KIND_TRANSFER || kind == KIND_REDPACKET || kind == KIND_COLLECTION;
    }

    /**
     * 是否参与收支统计：待确认、已忽略、转账/红包都不计入。
     * <p>
     * 口径必须与 {@code BillDao.STATS_FILTER} 完全一致，否则列表上显示「计入」、汇总里却没算，
     * 会出现对不上账的灵异现象。收款（COLLECTION）属于真实收入，计入收入统计。
     */
    public boolean countsInStats() {
        return status == STATUS_CONFIRMED && kind != KIND_TRANSFER && kind != KIND_REDPACKET;
    }
}
