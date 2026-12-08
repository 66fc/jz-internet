package com.jzteam.ledger.server.security;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 在 Spring 已解析完运行环境后再次校验生产密钥，覆盖通过命令行参数激活 prod 的部署方式。
 * SecretBox 自身也会做早期校验；这里是针对 Spring Profile 的最终启动保护。
 */
@Component
public class SecretBoxProductionGuard implements ApplicationRunner {

    private final Environment environment;

    public SecretBoxProductionGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean production = false;
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile)) {
                production = true;
                break;
            }
        }
        String secret = System.getenv("LEDGER_SECRET");
        if (production && (secret == null || secret.trim().isEmpty())) {
            throw new IllegalStateException("生产环境必须配置 LEDGER_SECRET，拒绝启动");
        }
    }
}
