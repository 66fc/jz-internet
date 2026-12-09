-- 记账本服务端 MySQL 8 建表脚本（新库 / 空库使用）
--
-- 注意：
-- 1. 生产环境已改为 spring.jpa.hibernate.ddl-auto=validate，JPA 不再自动建表；
--    新库必须先执行本脚本，否则服务端启动时会因为缺表而失败。
-- 2. 已有数据的库不要直接重跑本脚本，请先看同目录的 migration-2.0.7.sql。
-- 3. 字符集必须是 utf8mb4，否则中文备注会乱码。

CREATE DATABASE IF NOT EXISTS ledger
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_general_ci;

-- 把下面的密码换成你自己的；生产环境建议只授予 ledger.* 所需权限。
CREATE USER IF NOT EXISTS 'ledger'@'%' IDENTIFIED BY '换成你的密码';
GRANT ALL PRIVILEGES ON ledger.* TO 'ledger'@'%';
FLUSH PRIVILEGES;

USE ledger;

CREATE TABLE IF NOT EXISTS app_user (
  id BIGINT NOT NULL AUTO_INCREMENT,
  username VARCHAR(40) NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  token VARCHAR(64) NULL,
  token_expires BIGINT NULL,
  phone_enc VARCHAR(255) NULL,
  created_at BIGINT NULL,
  register_ip VARCHAR(45) NULL,
  last_login_ip VARCHAR(45) NULL,
  last_login_at BIGINT NULL,
  last_seen_ip VARCHAR(45) NULL,
  last_seen_at BIGINT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_app_user_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS user_token (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  token VARCHAR(64) NOT NULL,
  device_id VARCHAR(64) NULL,
  created_at BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_token_token (token),
  KEY idx_user_token_user (user_id),
  KEY idx_user_token_device (user_id, device_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS bill (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  uuid VARCHAR(40) NOT NULL,
  type INT NOT NULL,
  category VARCHAR(20) NOT NULL,
  amount BIGINT NOT NULL,
  `date` VARCHAR(10) NOT NULL,
  note VARCHAR(200) NULL,
  ext_id VARCHAR(60) NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted BIT(1) NOT NULL,
  source INT NOT NULL DEFAULT 0,
  kind INT NOT NULL DEFAULT 0,
  merchant VARCHAR(100) NULL,
  txn_time BIGINT NOT NULL DEFAULT 0,
  status INT NOT NULL DEFAULT 1,
  recon INT NOT NULL DEFAULT 0,
  refund_of VARCHAR(64) NULL,
  refunded_sum BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_bill_user_uuid (user_id, uuid),
  KEY idx_bill_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS category (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  type INT NOT NULL,
  name VARCHAR(20) NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted BIT(1) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_cat_user_type_name (user_id, type, name),
  KEY idx_cat_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS budget (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  ym VARCHAR(7) NOT NULL,
  amount BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_budget_user_ym (user_id, ym),
  KEY idx_budget_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS app_setting (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  setting_key VARCHAR(40) NOT NULL,
  setting_value VARCHAR(200) NULL,
  updated_at BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_setting_user_key (user_id, setting_key),
  KEY idx_setting_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
>
-- ============ v2.1 游戏化三表 ============
-- JPA 同样会自动建；如果你想在宝塔里手动建、或升级前先确认表结构，执行下面这段。
-- 三张表都按 (user_id, 业务键) 唯一，增量同步靠 updated_at 索引。

CREATE TABLE IF NOT EXISTS streak_day (
  id         BIGINT       NOT NULL AUTO_INCREMENT,
  user_id    BIGINT       NOT NULL,
  date       VARCHAR(10)  NOT NULL COMMENT 'yyyy-MM-dd，打卡日',
  updated_at BIGINT       NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY idx_streak_user_date (user_id, date),
  KEY idx_streak_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='打卡日：与账单解耦，删账单不会让打卡消失';

CREATE TABLE IF NOT EXISTS badge (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  user_id     BIGINT      NOT NULL,
  code        VARCHAR(40) NOT NULL COMMENT 'stage_2/stage_3/stage_4 或其它徽章 code',
  achieved_at BIGINT      NOT NULL COMMENT '达成时间（毫秒），多端合并取最早',
  updated_at  BIGINT      NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY idx_badge_user_code (user_id, code),
  KEY idx_badge_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='徽章与成长阶段：只升不降';

CREATE TABLE IF NOT EXISTS challenge (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  user_id    BIGINT      NOT NULL,
  uuid       VARCHAR(40) NOT NULL COMMENT '客户端生成的业务唯一键',
  code       VARCHAR(40) NOT NULL COMMENT '挑战类型，决定怎么算进度',
  title      VARCHAR(60) DEFAULT NULL,
  target     BIGINT      NOT NULL DEFAULT 0,
  progress   BIGINT      NOT NULL DEFAULT 0,
  status     INT         NOT NULL DEFAULT 0 COMMENT '0 进行中 1 已完成 2 已放弃',
  created_at BIGINT      NOT NULL,
  updated_at BIGINT      NOT NULL,
  deleted    BIT(1)      NOT NULL DEFAULT b'0' COMMENT '软删除墓碑',
  PRIMARY KEY (id),
  UNIQUE KEY idx_challenge_user_uuid (user_id, uuid),
  KEY idx_challenge_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='挑战：带进度的小目标';
