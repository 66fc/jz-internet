package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

/**
 * 登录令牌：一个账号可以有多个，每个设备一条。
 *
 * <p>以前令牌直接存在 app_user.token 上，等于一个账号只有一个槽位，
 * 第二台设备登录就会把第一台顶下线。挪到独立表后按 device_id 区分，
 * 多台设备可以同时在线；同一台设备重新登录仍然会换掉自己那条旧令牌
 * （设备丢了、密码改过之后旧令牌不会一直挂着）。
 */
@Entity
@Table(name = "user_token", indexes = {
        @Index(name = "idx_user_token_user", columnList = "user_id"),
        @Index(name = "idx_user_token_device", columnList = "user_id,device_id")
})
public class UserTokenEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 原始令牌的 SHA-256（64 位十六进制），库中不存可直接使用的明文令牌。 */
    @Column(nullable = false, unique = true, length = 64)
    private String token;

    /**
     * 客户端自己生成的设备标识。
     * 旧版客户端不传这个字段，落库为 null —— 这类客户端仍然按「一个账号一条」处理，
     * 免得老版本之间互相顶号的行为突然变化。
     */
    @Column(name = "device_id", length = 64)
    private String deviceId;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "expires_at", nullable = false)
    private Long expiresAt;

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

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public Long getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Long expiresAt) {
        this.expiresAt = expiresAt;
    }
}
