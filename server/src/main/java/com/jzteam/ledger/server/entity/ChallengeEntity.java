package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 挑战：带进度的小目标（如「本周记满 5 天」「本月不超预算」）。
 *
 * 用 uuid 做业务唯一键 + deleted 墓碑，规则与账单一致：
 * 删除不物理删，防止另一台设备把已删的挑战推回来。
 */
@Entity
@Table(name = "challenge", indexes = {
        @Index(name = "idx_challenge_user_uuid", columnList = "user_id,uuid", unique = true),
        @Index(name = "idx_challenge_user_updated", columnList = "user_id,updated_at")
})
public class ChallengeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 40)
    private String uuid;

    /** 挑战类型 code，客户端据此决定怎么算进度 */
    @Column(nullable = false, length = 40)
    private String code;

    @Column(length = 60)
    private String title;

    /** 目标值（天 / 次 / 分，按 code 解释） */
    @Column(nullable = false)
    private long target;

    /** 当前进度 */
    @Column(nullable = false)
    private long progress;

    /** 0 进行中 1 已完成 2 已放弃 */
    @Column(nullable = false)
    private int status;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    @Column(nullable = false)
    private boolean deleted;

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

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public long getTarget() {
        return target;
    }

    public void setTarget(long target) {
        this.target = target;
    }

    public long getProgress() {
        return progress;
    }

    public void setProgress(long progress) {
        this.progress = progress;
    }

    public int getStatus() {
        return status;
    }

    public void setStatus(int status) {
        this.status = status;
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
}
