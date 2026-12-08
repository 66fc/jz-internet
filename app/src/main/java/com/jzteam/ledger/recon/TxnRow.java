package com.jzteam.ledger.recon;

/**
 * 对账输入的不可变行。
 * <p>
 * 刻意不复用 {@code db.Bill}：对账算法要能在纯 JVM 里跑（不碰 SQLite、不碰 Android），
 * 这样 200 条账单的完整性测试才能变成一次普通的 {@code gradle test}，
 * 而不是插上真机等十几秒。
 * <p>
 * 金额单位是<b>分</b>，时间单位是 epoch millis；两者都是 {@code long}，
 * 整个对账链路不允许出现 {@code double}。
 */
public final class TxnRow {

    /** 交易性质：对账先按性质分组，支出不能和退款互为候选 */
    public static final int TYPE_EXPENSE = 0;
    public static final int TYPE_INCOME = 1;
    public static final int TYPE_TRANSFER = 2;
    public static final int TYPE_REFUND = 3;

    /** 账本记录 / 导入账单里的主键；纯算法层只用于回指，不做数据库操作 */
    public final long id;
    /** 金额（分），恒为正数；方向由 {@link #type} 表达 */
    public final long amountFen;
    public final int type;
    /** 交易发生时间（epoch millis） */
    public final long occurredAt;
    /** 时间是否由通知到达时间推断 */
    public final boolean occurredAtInferred;
    /** 商户名，可空 */
    public final String merchant;

    public TxnRow(long id, long amountFen, int type, long occurredAt,
                  boolean occurredAtInferred, String merchant) {
        this.id = id;
        this.amountFen = Math.abs(amountFen);
        this.type = type;
        this.occurredAt = occurredAt;
        this.occurredAtInferred = occurredAtInferred;
        this.merchant = merchant == null ? null : merchant.trim();
    }

    public boolean hasMerchant() {
        return merchant != null && !merchant.isEmpty();
    }

    @Override
    public String toString() {
        return "TxnRow{" + id + ", " + amountFen + ", type=" + type
                + ", at=" + occurredAt + ", merchant=" + merchant + '}';
    }
}
