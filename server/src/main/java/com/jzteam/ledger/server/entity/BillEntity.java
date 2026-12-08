package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;
import javax.validation.constraints.NotNull;

@Entity
@Table(name = "bill", indexes = {
        @Index(name = "idx_bill_user_uuid", columnList = "user_id,uuid", unique = true),
        @Index(name = "idx_bill_user_updated", columnList = "user_id,updated_at")
})
public class BillEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 客户端生成的全局唯一 id，跨设备去重的关键 */
    @NotNull
    @Column(nullable = false, length = 40)
    private String uuid;

    /** 0 支出 1 收入 */
    @Column(nullable = false)
    private int type;

    @Column(nullable = false, length = 20)
    private String category;

    /** 分 */
    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 10)
    private String date;

    @Column(length = 200)
    private String note;

    @Column(name = "ext_id", length = 60)
    private String extId;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    /** 软删除墓碑：多端同步时防止已删数据被另一台设备“复活” */
    @Column(nullable = false)
    private boolean deleted;

    // ---------------- 同步协议 v2：自动记账与对账字段 ----------------
    /** 来源：手工 / 通知 / 导入 / 截图，见客户端 Bill.SOURCE_* */
    @Column(nullable = false)
    private int source;

    /** 交易性质：普通 / 退款 / 转账 / 红包 / 收款 */
    @Column(nullable = false)
    private int kind;

    @Column(length = 100)
    private String merchant;

    @Column(name = "txn_time", nullable = false)
    private long txnTime;

    /** 交易状态：待确认 / 已确认 / 已忽略 */
    @Column(nullable = false)
    private int status = 1;

    /** 对账状态：未对账 / 已对账 / 仅通知 / 仅账单 */
    @Column(nullable = false)
    private int recon;

    @Column(name = "refund_of", length = 64)
    private String refundOf;

    @Column(name = "refunded_sum", nullable = false)
    private long refundedSum;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public int getType() {
        return type;
    }

    public void setType(int type) {
        this.type = type;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public long getAmount() {
        return amount;
    }

    public void setAmount(long amount) {
        this.amount = amount;
    }

    public String getDate() {
        return date;
    }

    public void setDate(String date) {
        this.date = date;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getExtId() {
        return extId;
    }

    public void setExtId(String extId) {
        this.extId = extId;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }

    public int getSource() {
        return source;
    }

    public void setSource(int source) {
        this.source = source;
    }

    public int getKind() {
        return kind;
    }

    public void setKind(int kind) {
        this.kind = kind;
    }

    public String getMerchant() {
        return merchant;
    }

    public void setMerchant(String merchant) {
        this.merchant = merchant;
    }

    public long getTxnTime() {
        return txnTime;
    }

    public void setTxnTime(long txnTime) {
        this.txnTime = txnTime;
    }

    public int getStatus() {
        return status;
    }

    public void setStatus(int status) {
        this.status = status;
    }

    public int getRecon() {
        return recon;
    }

    public void setRecon(int recon) {
        this.recon = recon;
    }

    public String getRefundOf() {
        return refundOf;
    }

    public void setRefundOf(String refundOf) {
        this.refundOf = refundOf;
    }

    public long getRefundedSum() {
        return refundedSum;
    }

    public void setRefundedSum(long refundedSum) {
        this.refundedSum = refundedSum;
    }
}
