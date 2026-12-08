package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 打卡日：某天记过账就落一行，与账单解耦。
 *
 * 为什么单独落表：连续记账天数是「行为记录」而不是「账单派生量」。
 * 如果靠账单算，用户删掉某天的账单会让打卡消失、连续天数回退，
 * 删账本该是整理账目，不该惩罚记录习惯。
 *
 * 不设墓碑：打卡只增不删，多端合并时谁先到都算。
 */
@Entity
@Table(name = "streak_day", indexes = {
        @Index(name = "idx_streak_user_date", columnList = "user_id,date", unique = true),
        @Index(name = "idx_streak_user_updated", columnList = "user_id,updated_at")
})
public class StreakDayEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** yyyy-MM-dd，与账单 date 同格式 */
    @Column(name = "date", nullable = false, length = 10)
    private String date;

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

    public String getDate() {
        return date;
    }

    public void setDate(String date) {
        this.date = date;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }
}
