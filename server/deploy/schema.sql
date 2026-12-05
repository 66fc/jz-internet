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
