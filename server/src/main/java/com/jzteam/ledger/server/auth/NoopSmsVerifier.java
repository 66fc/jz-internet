package com.jzteam.ledger.server.auth;

import org.springframework.stereotype.Component;

/**
 * 未接入短信供应商时的默认实现：明确返回未配置，不假装发送成功。
 *
 * <p>这样 2.0.9 可以先上线接口和手机号核对兜底；接入真实短信时新增一个
 * SmsVerifier 实现并让 Spring 注入它即可。</p>
 */
@Component
public class NoopSmsVerifier implements SmsVerifier {

    @Override
    public boolean isConfigured() {
        return false;
    }

    @Override
    public boolean sendCode(String phone) {
        return false;
    }

    @Override
    public boolean verify(String phone, String code) {
        return false;
    }
}
