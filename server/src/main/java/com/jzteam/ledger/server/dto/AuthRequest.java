package com.jzteam.ledger.server.dto;

public class AuthRequest {

    public String username;
    public String password;

    /**
     * 设备标识，客户端首次启动生成一个 UUID 存在本地，登录时带上。
     * 服务端按它区分设备，一个账号可以有多台设备同时在线。
     * 不传（旧版客户端）时仍按单槽位轮换，行为和之前一样。
     */
    public String deviceId;
}
