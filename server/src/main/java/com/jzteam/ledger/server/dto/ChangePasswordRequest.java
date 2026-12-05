package com.jzteam.ledger.server.dto;

/** 改密请求：必须带旧密码，不能只凭令牌就改 */
public class ChangePasswordRequest {

    public String oldPassword;
    public String newPassword;
}
