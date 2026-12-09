package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 徽章 / 成长阶段：达成即写一行，只升不降。
 *
 * code 约定：成长阶段用 stage_2 / stage_3 / stage_4，
 * 其它徽章用各自语义化 code（如 streak_7、first_budget）。
 *
 * 不设墓碑：徽章是「已获得的成就」，任何一端达成过都算数。
 */
@Entity
@Table(name = "badge", indexes = {
        @Index(name = "idx_badge_user_code", columnList = "user_id,code", unique = true),
        @Index(name = "idx_badge_user_updated", columnList = "user_id,updated_at")
})
public class BadgeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    /** 达成时间（毫秒） */
    @Column(name = "achieved_at", nullable = false)
    private long achievedAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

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

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public long getAchievedAt() {
        return achievedAt;
    }

    public void setAchievedAt(long achievedAt) {
        this.achievedAt = achievedAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }
}
