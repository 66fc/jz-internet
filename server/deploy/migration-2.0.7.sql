-- 从旧版（ddl-auto=update 时代）升级到当前实体结构的迁移脚本
--
-- 使用前提：
--   * 已经备份数据库；
--   * 目标库就是当前连接的库（脚本里用 DATABASE() 判断列是否存在）；
--   * 在 MySQL 8 的命令行或支持 DELIMITER 的客户端执行。
--
-- 这个脚本只做“缺什么补什么”，不会删列、不会改已有数据。
-- 新库请直接执行 schema.sql，不需要跑这里。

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

DROP PROCEDURE IF EXISTS add_column_if_missing;
DELIMITER //
CREATE PROCEDURE add_column_if_missing(
    IN p_table VARCHAR(64),
    IN p_column VARCHAR(64),
    IN p_definition VARCHAR(255)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = p_table
          AND column_name = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END//
DELIMITER ;

-- app_user：旧版本只有 username/password_hash/token/token_expires
CALL add_column_if_missing('app_user', 'token', 'VARCHAR(64) NULL');
CALL add_column_if_missing('app_user', 'token_expires', 'BIGINT NULL');
CALL add_column_if_missing('app_user', 'phone_enc', 'VARCHAR(255) NULL');
CALL add_column_if_missing('app_user', 'created_at', 'BIGINT NULL');
CALL add_column_if_missing('app_user', 'register_ip', 'VARCHAR(45) NULL');
CALL add_column_if_missing('app_user', 'last_login_ip', 'VARCHAR(45) NULL');
CALL add_column_if_missing('app_user', 'last_login_at', 'BIGINT NULL');
CALL add_column_if_missing('app_user', 'last_seen_ip', 'VARCHAR(45) NULL');
CALL add_column_if_missing('app_user', 'last_seen_at', 'BIGINT NULL');

DROP PROCEDURE IF EXISTS add_column_if_missing;

-- 迁移完成后建议执行：
--   SELECT COUNT(*) FROM information_schema.columns
--    WHERE table_schema = DATABASE() AND table_name = 'app_user';
--   SHOW TABLES;
-- 然后用 SPRING_PROFILE=prod 启动服务端，确认 Hibernate validate 通过。
