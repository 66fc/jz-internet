-- 记账本服务端建库脚本（宝塔里手动建库时用；不执行也行，JPA 会自动建表）
-- 字符集必须是 utf8mb4，否则中文备注会乱码

CREATE DATABASE IF NOT EXISTS ledger
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_general_ci;

CREATE USER IF NOT EXISTS 'ledger'@'%' IDENTIFIED BY '换成你的密码';
GRANT ALL PRIVILEGES ON ledger.* TO 'ledger'@'%';
FLUSH PRIVILEGES;

-- 以下表结构由 JPA (ddl-auto=update) 自动创建，列出来仅供核对：
--   app_user(id, username, password_hash, token, token_expires)
--   bill(id, user_id, uuid, type, category, amount, date, note, ext_id,
--        created_at, updated_at, deleted)          唯一键 (user_id, uuid)
--   category(id, user_id, type, name, updated_at, deleted)   唯一键 (user_id, type, name)
--   budget(id, user_id, ym, amount, updated_at)              唯一键 (user_id, ym)
--   app_setting(id, user_id, setting_key, setting_value, updated_at) 唯一键 (user_id, setting_key)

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

