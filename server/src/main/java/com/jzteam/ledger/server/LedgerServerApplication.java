package com.jzteam.ledger.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 记账本服务端：账号 + 多端同步。
 *
 * 只做两件事：
 * 1. 本地账号可注册/登录，换设备能拿回同一份数据；
 * 2. 账单 / 分类 / 预算 / 设置的全量增量同步（since + updatedAt 的最后写入优先）。
 */
@SpringBootApplication
public class LedgerServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(LedgerServerApplication.class, args);
    }
}
