-- 2.0.9 登录令牌哈希化
--
-- 旧版 user_token.token / app_user.token 存的是可直接使用的明文令牌。
-- 新版本只存 SHA-256，无法从明文反推出原始令牌，因此旧令牌不能平滑迁移：
-- 这里清空旧令牌，所有设备升级后需要重新登录一次。
--
-- 执行前请备份数据库；执行后确认服务端与客户端都已升级到 2.0.9。

USE ledger;

DELETE FROM user_token;

UPDATE app_user
SET token = NULL,
    token_expires = NULL
WHERE token IS NOT NULL OR token_expires IS NOT NULL;
