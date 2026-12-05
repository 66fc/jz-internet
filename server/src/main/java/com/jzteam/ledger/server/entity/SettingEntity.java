package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 设置项：深色模式、提醒开关与时间等，统一成 key-value 存。
 * key 名与客户端 SharedPreferences 的键保持一致，同步时直接覆盖。
 */
@Entity
@Table(name = "app_setting", indexes = {
        @Index(name = "idx_setting_user_key", columnList = "user_id,setting_key", unique = true),
        @Index(name = "idx_setting_user_updated", columnList = "user_id,updated_at")
})
public class SettingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "setting_key", nullable = false, length = 40)
    private String settingKey;

    @Column(name = "setting_value", length = 200)
    private String settingValue;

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

    public String getSettingKey() {
        return settingKey;
    }

    public void setSettingKey(String settingKey) {
        this.settingKey = settingKey;
    }

    public String getSettingValue() {
        return settingValue;
    }

    public void setSettingValue(String settingValue) {
        this.settingValue = settingValue;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }
}
