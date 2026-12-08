# Phase 2：本地多账号、配置同步与令牌安全

> 分支：`feature/optimization-phase2`  
> 基线：`feature/sync-v2-fields` / `f9fdada`  
> 提交：`747dff8 feat(phase2): isolate local accounts and harden sync/token`；真机测试 `861c718 test(device): verify local account isolation and keystore`  
> 日期：2026-12-08  
> 范围：A01 本地分库 + 账号级 Prefs、A09 分类/预算/设置同步、A11 服务端令牌哈希 + 客户端 Keystore、A10 短信验证接口与手机号兜底。

## 1. 本地多账号（A01）

### 数据库

- 新增 `LedgerDbScope`：用户名 trim + 小写后 SHA-256，取前 24 位作为稳定作用域 `u_<24hex>`；数据库文件名用作用域的 16 位短哈希。
- `DbHelper.get()`：
  - 未登录：`xiaozhangben_<guest hash>.db`，不碰旧库；
  - 旧库 `xiaozhangben.db` 由升级后第一个合法账号领取，记录 `db_primary_scope`；
  - 其他账号：`xiaozhangben_<16hex>.db`。
- 旧库已有 `local_ledger_owner_name/uid` 时，其他账号不能认领旧库；`DbHelper` 和 `Prefs.ensureDbScope()` 都做了拦截。

### 账号级 SharedPreferences

- 全局文件 `xiaozhangben_prefs` 只保留：注册账号、当前用户名、云端令牌、设备号、旧库归属、旧库作用域标记。
- 账号数据文件 `xiaozhangben_prefs_<16hex>` 保存：预算、自定义分类及元数据、提醒/排序/截图/月度统计设置、同步游标、`last_stats_*`、通知监听连接状态、截图游标、账号级旧库归属。
- 首次升级迁移：
  - 旧全局文件里的数据键搬到旧库归属账号；
  - 如果旧库明确属于 A，B 首次登录**不会**继承 A 的预算/分类/设置；
  - 旧版本只写 uid 没有用户名时，只有当前在线 uid 对得上才迁移。
- `StatsStore` 改用 `Prefs.dataPrefs()`；`FxRateStore` 的汇率缓存仍全局（非账号敏感数据）。

## 2. 分类 / 预算 / 设置同步（A09）

- 分类：`setCustomCategories()` 做 diff，删除写墓碑，新增/重命名写时间；`getCategorySyncEntries()` 连同墓碑一起推送；`applyRemoteCategories()` 按 `updatedAt` 应用并刷新 `Category` 缓存。
- 预算：`setBudget()` 写 `budget_ts_<ym>`；金额 0 表示清除；`getBudgetSyncEntries()` / `applyRemoteBudgets()` 按月份合并。
- 设置白名单：`reminder_enabled`、`reminder_hour`、`reminder_minute`、`bill_order`、`screenshot_enabled`、`monthly_stats_job`。通知监听连接状态、截图扫描游标、设备标识不同步。
- 服务端 `SyncService` 校验分类类型/名称/长度、预算月份/金额、设置 key/value 长度，并按 `updatedAt` 最后写入优先。
- 客户端在分类保存/删除、预算保存/清除、排序、提醒、截图开关处触发 `SyncManager.requestSync()`；同步应用远端设置后恢复提醒、月度统计 Job、截图监听。

## 3. 登录令牌（A11）

- 服务端 `TokenHash`：SHA-256 输出 64 位 hex；`user_token.token` 只存摘要，响应返回原始 32 位令牌。
- `AuthService.require()/logout()` 先算摘要再查表，移除了 `app_user.token` 明文兜底。
- `migration-2.0.9.sql` 清空 `user_token` 和 `app_user.token/token_expires`，升级后所有设备重新登录。
- 客户端 `SecureTokenStore`：
  - API 23+：AndroidKeyStore AES/GCM，前缀 `v1:`；
  - API 21~22：AndroidKeyStore RSA/PKCS1，前缀 `v1r:`；
  - API 23 专用类隔离在嵌套 `Api23`，避免老系统类校验失败；
  - 加密失败回退明文；解密失败按未登录处理。
- `Prefs` 保存/读取令牌时自动加解密；读到旧明文令牌会原地尝试加密。

## 4. 短信验证接口（A10）

- 服务端新增 `SmsVerifier` 接口、`NoopSmsVerifier` 默认实现、`POST /api/auth/sms-code`。
- 未配置供应商时返回 503，并明确提示使用「用户名 + 手机号」找回；`reset-by-phone` 带 `code` 时先验证码，空 `code` 继续走手机号兜底。
- 当前未接真实供应商，客户端也还没有验证码输入 UI；不应对外宣称验证码已发送。

## 5. 验证结果

| 项目 | 结果 |
|---|---|
| Android `:app:testDebugUnitTest` | 181 个用例，0 失败（新增 `LedgerDbScopeTest` 4 例） |
| Android `:app:assembleDebug` | 成功，版本 2.0.8（versionCode 23） |
| Android `:app:lintDebug` | 成功；修复了 `SecureTokenStore` NewApi、`requestPermissions`、`String.join`、`List.sort`、vector path、`app:tint` |
| 服务端 `gradlew -p server build` | 成功 |
| H2 dev 接口 smoke | 注册/登录、token 401、短信 503、分类墓碑、预算 0 清除、旧版本不覆盖新版本均符合预期 |
| MySQL 8.0.26 schema | `schema.sql` 建表成功；`user_token.token` 为 `VARCHAR(64)` |
| MySQL `migration-2.0.9.sql` | 旧 token 行删除、`app_user.token/token_expires` 置空 |
| MySQL prod `ddl-auto=validate` | 服务端启动成功，`/api/health` 返回 ok |
| MySQL Token 哈希 | 登录响应原始令牌 32 位；库中 `user_token.token` 为 64 位 SHA-256，PowerShell 复算一致 |
| 真机 vivo V2055A / Android 14 | 2.0.8 APK 安装、登录、进入首页成功；`cloud_token` 实测为 `v1:` Keystore 密文；`LocalAccountIsolationInstrumentedTest` 2/2 通过：A/B 账单与预算互不可见、令牌加密落盘 |
| 干净补丁 | `security-fixes-review.patch` 已覆盖到 Phase 2，在 `C:\Temp\jz-apply-phase2` 的干净 `main` 克隆上应用成功，服务端与 Android 均编译通过 |

## 6. 部署顺序

1. 备份 MySQL。
2. 已有库依次执行 `migration-2.0.7.sql`、`migration-2.0.8.sql`、`migration-2.0.9.sql`；新库执行 `schema.sql`。
3. 上传新 `ledger-server.jar`，设置 `SPRING_PROFILE=prod`、`LEDGER_SECRET`、`DB_URL/DB_USER/DB_PASS`，启动并检查 `/api/health`。
4. 发布 2.0.8 客户端。
5. 所有设备会因 2.0.9 重新登录一次，这是预期行为。

## 7. 尚未完成 / 风险

- 没有真机：账号 A/B 切换、Keystore、通知、OCR、截图监听未做 UI 实测；`adb devices` 为空。
- API 21/22 只做了 lint/编译隔离，没有真实老系统 Keystore 验证。
- 短信供应商未确定，客户端无验证码输入 UI。
- A07/A08（`changeSequence`、分页、批量 upsert、幂等键）、A12 大文件拆分、A13 服务端/数据库集成测试仍未开始。
- `schema.sql` / 迁移脚本仍硬编码 `USE ledger;`，生产库名必须为 `ledger`。
- 旧版全局设置在没有旧库归属信息时（从未云同步、且已退出登录）仍无法百分百判断属于谁；当前策略是首个登录账号继承，建议升级前让主账号先登录一次完成迁移。
