package com.jzteam.ledger.server.auth;

/**
 * 短信验证码通道。当前默认实现未接入供应商，因此找回密码仍走「用户名 + 手机号」
 * 兜底；接入真实短信后只需替换这个 Bean，不用改 AuthService 的流程。
 */
public interface SmsVerifier {

    /** 是否已经配置可用的短信供应商。未配置时不接受验证码路径。 */
    boolean isConfigured();

    /** 发送验证码；成功返回 true。 */
    boolean sendCode(String phone);

    /** 校验验证码；验证码错误、过期或未配置都返回 false。 */
    boolean verify(String phone, String code);
}
