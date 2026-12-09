-- 修复：bill 表缺少同步 v2 的 8 个字段（source/kind/merchant/txn_time/status/recon/refund_of/refunded_sum）
--
-- 背景：migration-2.0.8.sql 里的存储过程依赖 DELIMITER，
--       用宝塔 phpMyAdmin「导入」执行时 CREATE PROCEDURE 会失败，结果一个字段都没补上，
--       服务端启动时 Hibernate validate 报 missing column [kind] in table [bill]。
--
-- 这个脚本不依赖 DELIMITER / 存储过程，可直接整段粘贴到 phpMyAdmin 的 SQL 框执行。
-- 只补缺失的列，已存在的列会跳过，可重复执行，不删列、不改数据。

USE ledger;

SET @cols = (
  SELECT GROUP_CONCAT(d.col_def SEPARATOR ', ')
  FROM (
    SELECT 'source' AS col_name, 'ADD COLUMN `source` INT NOT NULL DEFAULT 0' AS col_def
    UNION ALL SELECT 'kind', 'ADD COLUMN `kind` INT NOT NULL DEFAULT 0'
    UNION ALL SELECT 'merchant', 'ADD COLUMN `merchant` VARCHAR(100) NULL'
    UNION ALL SELECT 'txn_time', 'ADD COLUMN `txn_time` BIGINT NOT NULL DEFAULT 0'
    UNION ALL SELECT 'status', 'ADD COLUMN `status` INT NOT NULL DEFAULT 1'
    UNION ALL SELECT 'recon', 'ADD COLUMN `recon` INT NOT NULL DEFAULT 0'
    UNION ALL SELECT 'refund_of', 'ADD COLUMN `refund_of` VARCHAR(64) NULL'
    UNION ALL SELECT 'refunded_sum', 'ADD COLUMN `refunded_sum` BIGINT NOT NULL DEFAULT 0'
  ) d
  WHERE NOT EXISTS (
    SELECT 1 FROM information_schema.columns c
    WHERE c.table_schema = DATABASE()
      AND c.table_name = 'bill'
      AND c.column_name = d.col_name
  )
);

SET @sql = IF(@cols IS NULL OR @cols = '', 'SELECT ''bill 已包含全部 v2 字段，无需修复'' AS result',
              CONCAT('ALTER TABLE `bill` ', @cols));

PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 执行后用这条确认 8 个字段都在：
-- SHOW COLUMNS FROM bill;
