package com.jzteam.ledger.server.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 三个跟手机号有关的请求体合成一个类：
 * <ul>
 *   <li>未登录重置：username + phone + newPassword</li>
 *   <li>登录态重置：phone + newPassword（用户名从令牌取）</li>
 *   <li>绑定/换绑：phone + password（用登录密码确认是本人）</li>
 * </ul>
 *
 * <p>拆三个类也行，但字段就这么几个，合成一个省得 Controller 里一堆 import。
 * 各接口只读自己需要的字段，多余的忽略。
 */
public class PhoneRequest {

    @JsonProperty("username")
    public String username;

    @JsonProperty("phone")
    public String phone;

    @JsonProperty("newPassword")
    public String newPassword;

    /** 绑定手机号时用来确认本人，重置时不需要 */
    @JsonProperty("password")
    public String password;

    /** 已接入短信通道时使用；为空时走「用户名 + 手机号」兜底 */
    @JsonProperty("code")
    public String code;

    /**
     * 响应里永远不回传这些字段。
     * 用 @JsonIgnore 而不是不加注解——万一哪天有人把请求对象直接当响应返回，
     * 手机会跟着漏出去。
     */
    @JsonIgnore
    public String getPhoneEcho() {
        return phone;
    }
}
