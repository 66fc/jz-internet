package com.jzteam.ledger.server.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

@Entity
@Table(name = "app_user")
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 40)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    /** 单设备令牌，登录时轮换，避免长期停用后仍能访问 */
    @Column(length = 64)
    private String token;

    @Column(name = "token_expires")
    private Long tokenExpires;

    /** 找回手机号，AES/GCM 加密后存这里，库里看不到明文。 */
    @Column(name = "phone_enc", length = 255)
    private String phoneEnc;

    /** 注册时间；老数据没有这一列，升级后为 null，后台显示“—”而不是编造时间 */
    @Column(name = "created_at")
    private Long createdAt;

    /** 注册来源 IP（IPv4/IPv6，后台管理员可见） */
    @Column(name = "register_ip", length = 45)
    private String registerIp;

    /** 最后一次登录 IP 与时间；用于排查异常登录/多账号 */
    @Column(name = "last_login_ip", length = 45)
    private String lastLoginIp;

    @Column(name = "last_login_at")
    private Long lastLoginAt;

    /** App 前台心跳上报的出口 IP；与 last_login_ip 分开，登录后换网络也能看到当前 IP */
    @Column(name = "last_seen_ip", length = 45)
    private String lastSeenIp;

    /** 最后一次心跳时间；管理后台按 90 秒阈值判断在线 */
    @Column(name = "last_seen_at")
    private Long lastSeenAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public Long getTokenExpires() {
        return tokenExpires;
    }

    public void setTokenExpires(Long tokenExpires) {
        this.tokenExpires = tokenExpires;
    }

    public String getPhoneEnc() {
        return phoneEnc;
    }

    public void setPhoneEnc(String phoneEnc) {
        this.phoneEnc = phoneEnc;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public String getRegisterIp() {
        return registerIp;
    }

    public void setRegisterIp(String registerIp) {
        this.registerIp = registerIp;
    }

    public String getLastLoginIp() {
        return lastLoginIp;
    }

    public void setLastLoginIp(String lastLoginIp) {
        this.lastLoginIp = lastLoginIp;
    }

    public Long getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(Long lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    public String getLastSeenIp() {
        return lastSeenIp;
    }

    public void setLastSeenIp(String lastSeenIp) {
        this.lastSeenIp = lastSeenIp;
    }

    public Long getLastSeenAt() {
        return lastSeenAt;
    }

    public void setLastSeenAt(Long lastSeenAt) {
        this.lastSeenAt = lastSeenAt;
    }
}
