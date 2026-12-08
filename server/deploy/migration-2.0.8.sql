-- 2.0.8：同步协议 v2，补齐自动记账/对账字段
--
-- 使用前提：
--   * 已经备份数据库；
--   * 目标库就是当前连接的库（脚本里用 DATABASE() 判断列是否存在）；
--   * 在 MySQL 8 的命令行或支持 DELIMITER 的客户端执行。
--
-- 这个脚本只做“缺什么补什么”，不会删列、不会改已有数据。
-- 新库请直接执行 schema.sql，不需要跑这里。

USE ledger;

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

DROP PROCEDURE IF EXISTS add_bill_sync_v2_columns;

DELIMITER //
CREATE PROCEDURE add_bill_sync_v2_columns()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'source') THEN
    ALTER TABLE bill ADD COLUMN source INT NOT NULL DEFAULT 0 AFTER deleted;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'kind') THEN
    ALTER TABLE bill ADD COLUMN kind INT NOT NULL DEFAULT 0 AFTER source;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'merchant') THEN
    ALTER TABLE bill ADD COLUMN merchant VARCHAR(100) NULL AFTER kind;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'txn_time') THEN
    ALTER TABLE bill ADD COLUMN txn_time BIGINT NOT NULL DEFAULT 0 AFTER merchant;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'status') THEN
    ALTER TABLE bill ADD COLUMN status INT NOT NULL DEFAULT 1 AFTER txn_time;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'recon') THEN
    ALTER TABLE bill ADD COLUMN recon INT NOT NULL DEFAULT 0 AFTER status;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'refund_of') THEN
    ALTER TABLE bill ADD COLUMN refund_of VARCHAR(64) NULL AFTER recon;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'bill' AND column_name = 'refunded_sum') THEN
    ALTER TABLE bill ADD COLUMN refunded_sum BIGINT NOT NULL DEFAULT 0 AFTER refund_of;
  END IF;
END//
DELIMITER ;

CALL add_bill_sync_v2_columns();
DROP PROCEDURE add_bill_sync_v2_columns;
