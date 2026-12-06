package com.jzteam.ledger.server.dto;

public class AuthRequest {

    /**
     * 登录标识：用户名或注册手机号。注册时仍然只写用户名。
     */
    public String username;
    public String password;

    /**
     * 设备标识，客户端首次启动生成一个 UUID 存在本地，登录时带上。
     * 服务端按它区分设备，一个账号可以有多台设备同时在线。
     * 不传（旧版客户端）时仍按单槽位轮换，行为和之前一样。
     */
    public String deviceId;

    /**
     * 找回手机号，注册时可选。
     *
     * <p>没填也能注册（老版本客户端根本不传），但那种账号忘记密码只能找管理员。
     * 服务端加密入库，任何响应都不回显。
     */
    public String phone;
}
