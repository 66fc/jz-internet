# 小账本 · jz-internet

一个轻量的 Android 记账 App（课程项目，两人协作），当前版本 **v2.0.7**。

定位很简单：**三秒记一笔，一眼看清这个月花在哪。**

## 已实现功能

- 账号登录 / 注册：服务端账号，支持用户名或手机号登录；密码 BCrypt 哈希，登录态使用 Bearer Token
- 云同步：账单增删改自动上传，换设备登录自动拉回；支持手动同步和后台周期同步
- 账号安全：修改密码、手机号绑定 / 找回，重置后旧令牌全部失效
- 首页：本月支出 / 收入 / 结余汇总卡 + 预算进度 + 快切月份胶囊
- 底部三模块导航：首页 / 统计 / 我的
- 收支两个列表页（长按弹出上下文菜单，可编辑、删除）
- 记一笔：收入/支出切换、**4 列分类图标网格**、金额输入、日期选择、备注（≤20 字）、外币折算
- 预算设置：「我的」页弹窗设置当月预算（不在记一笔页）
- 分类管理：内置分类只读，自定义分类可新增 / 重命名（同步迁移历史账单）/ 删除
- 统计页：分类占比环形图（中心显示总额）、图例带百分比、分类排行条、近 6 个月趋势柱状图、预算超支变红
- 分类账单：点统计页分类排行的任意一行，弹出该分类账单，可切「本月 / 全部」、可直接点进编辑
- 账单排序：日期倒序 / 正序、金额从高到低 / 从低到高，首页列表与分类账单共用，选择本地记住
- 账单搜索：按分类、商户、备注搜索，支持全部月份
- 账单导入：支付宝 / 微信 CSV、xlsx，银行流水 PDF（有文字层），按交易单号 / 银行日志号去重
- 后台月度统计：统计页「立即重算」（前台 Service 计算，结果写 SharedPreferences，页面读快照）
- 每月 1 号自动统计：「我的」页开关（JobScheduler 一次性 Job 链式重排）
- 每日记账提醒：「我的」页设置时间（NotificationChannel + AlarmManager，开机/升级后自动恢复）
- 自动记账：监听微信 / 支付宝支付通知（需授予通知使用权），按置信度自动入账；低置信度进入待确认，另有「未对账」清单供核对
- 截图记账：监听相册新截图，本机 ML Kit OCR 识别支付 / 转账 / 收款页面；截图不上传
- CSV 导出与分享：「我的」页「导出账单 CSV」，可选保存到手机或直接分享（FileProvider + ACTION_SEND，UTF-8 BOM）
- 外币记账辅助：记一笔选币种 → 按接口汇率折成人民币入库，原币金额写进备注（缓存 7 天过期）
- 深色模式：跟随系统（不再提供手动开关）
- 应用内更新：冷启动检查 `latest.json`，关于页可手动检查；下载后调系统安装器
- 打赏入口：「我的」页展示两位开发者的微信收款码，金额随意，不影响任何功能
- 隐私政策页

## 技术栈

| 项 | 选型 |
|---|---|
| 语言 | Java |
| 构建 | AGP 7.1.3 / Gradle 7.2（wrapper，腾讯镜像） |
| SDK | compileSdk 33 / targetSdk 32 / minSdk 21 |
| 数据 | SQLite（`DbHelper` + `BillDao`，WAL 模式，含云同步与自动记账字段）、SharedPreferences（`Prefs`） |
| UI | ViewPager2 + TabLayout、ListView、ConstraintLayout、CardView、Material Components |
| 图表 | MPAndroidChart 3.1.0 |
| 识别 | ML Kit 中文文字识别 16.0.1（本机 OCR）、PDFBox-Android 2.0.27.0（PDF 文字层） |
| 网络 | HttpURLConnection + org.json（账号、同步、汇率、更新） |
| 服务端 | Spring Boot 2.7.18 + Spring Data JPA + H2（开发）/ MySQL 8（生产） |

> `compileSdk 33` 已满足当前构建；`targetSdk 32` 低于 Google Play 当前门槛（需 34+），**上架前必须升级**。

## 目录结构

```
app/src/main/java/com/jzteam/ledger/
├── LoginActivity.java          登录 / 注册 / 找回密码
├── MainActivity.java           首页、底部导航、云同步入口
├── AddBillActivity.java        记一笔 / 编辑（含外币折算）
├── CategoryActivity.java       分类管理
├── AutoAccountingActivity.java 自动记账状态、截图开关、待确认
├── UnreconciledActivity.java   未对账清单
├── adapter/                    BillAdapter
├── db/                         Bill、DbHelper、BillDao（含同步 / 自动记账字段）
├── fragment/                   BillListFragment、StatsFragment
├── stats/                      StatsCalculator（统计口径唯一实现）、MonthStats、StatsStore
├── auto/                       通知解析、金额 / 商户提取、AutoPoster、对账
├── screenshot/                 本机 OCR、支付 / 转账截图解析、截图处理链
├── sync/                       SyncManager（触发、节流、并发控制）
├── update/                     latest.json 检查、下载与安装
├── service/                    StatsService、JobService/Scheduler、PayNotificationService、
│                               ScreenshotWatcher、SyncJobService、PresenceReporter
├── reminder/                   ReminderScheduler、ReminderReceiver、BootReceiver
├── net/                        AuthClient、SyncClient、FxRateFetcher
├── export/                     CsvExporter（CSV 导出与分享，含注入防护）
└── util/                       Category、MoneyUtil、DateUtil、Prefs、PasswordUtils、
                                BillImporter、BankPdfTextExtractor、FxRateStore、Notifications
```

服务端在独立目录 `server/`：

```
server/src/main/java/com/jzteam/ledger/server/
├── auth/                       注册登录、改密 / 找回、令牌
├── sync/                       账单推拉
├── admin/                      统计与用户管理
├── entity/ repo/ dto/          JPA 实体、仓库、请求 / 响应
├── security/ web/              密钥、限流、异常处理
└── LedgerServerApplication.java
```

**包名统一为 `com.jzteam.ledger`**（2026-12-05 由模板默认的 `com.example.myapplication` 迁移而来，PR #2）。新增文件请放在这个包下，不要再用 `com.example.*`。

## 本地构建

需要：**JDK 11**、**Android SDK Platform 33**。Gradle 版本由 wrapper 管理，无需单独安装。

1. 克隆仓库
   ```bash
   git clone https://gitee.com/jz-team-dev/jz-internet.git
   ```
2. 在仓库根目录创建 `local.properties`（已被 `.gitignore` 排除，不要提交）
   ```properties
   sdk.dir=D:\\your\\path\\to\\Android\\Sdk
   ```
3. 编译
   ```bash
   # Windows
   gradlew.bat :app:assembleDebug
   # macOS / Linux
   ./gradlew :app:assembleDebug
   ```
4. 产物：`app/build/outputs/apk/debug/app-debug.apk`

Gradle 依赖走腾讯镜像（已在 `settings.gradle` 与 wrapper 配置中），国内网络无需额外代理。

## 服务端

`server/` 是独立的 Spring Boot 工程，提供账号、账单同步、找回密码等接口；开发环境默认 H2，生产使用 MySQL 8。构建与宝塔部署步骤见 `server/deploy/宝塔部署步骤.md`。

## 协作约定

- `main` 为稳定分支：功能改动走 Pull Request，文档、发布等维护性提交可由维护者直接推送
- 分支命名：`feature/xxx`、`fix/xxx`、`docs/xxx`，一个分支只做一件事
- PR 标题前缀：`feat:` / `fix:` / `refactor:` / `docs:` / `chore:`
- PR 描述里写 `closes #编号`，合并时自动关闭对应 Issue
- 功能 PR 建议评审 1 人 + 测试 1 人，且作者不能审自己的 PR
- 提交前本地必须跑通 `assembleDebug`；测试通过指的是装到真机能跑，不只是能编译

## 当前分工

任务看板：https://gitee.com/jz-team-dev/jz-internet/board

| 成员 | 近期主要负责 |
|---|---|
| Leoplod | Android 客户端、服务端 / 部署、打包发布 |
| xjr22929-coder | Android 客户端功能与测试 |

具体任务以看板和提交记录为准。

## 数据设计要点

表 `bill`：

| 字段 | 类型 | 说明 |
|---|---|---|
| id | INTEGER PK | 自增 |
| type | INTEGER | 0 支出，1 收入 |
| category | TEXT | 分类名 |
| amount | INTEGER | **金额，单位：分** |
| date | TEXT | `yyyy-MM-dd`，便于按月/按日查询 |
| note | TEXT | 备注，可空（手记与导入统一 ≤20 字） |
| created_at | INTEGER | 创建时间戳，同日排序用 |
| ext_id | TEXT | 外部交易单号（导入去重用，手记为 NULL；有唯一部分索引） |

金额一律以「分」存整数，显示时除以 100。浮点数累加会出现 `0.1 + 0.2 != 0.3`，这点在答辩时需要能讲清。

索引：`(date, type)` 复合索引覆盖全部按月查询；`ext_id` 唯一部分索引给导入去重兜底。
数据库启用 WAL，主线程读与后台线程写可以并发。

> 数据库当前为 v9：v6 起增加 `sync_uuid` / `updated_at` / `dirty` 云同步列；v8 补建删除墓碑表 `bill_tombstone`；v9 起增加 `source` / `kind` / `merchant` / `txn_time` / `status` / `recon` / `refund_of` / `refunded_sum` 自动记账列，并新增 `notify_event`、`merchant_rule` 两张表。完整建表与迁移见 `db/DbHelper.java`。

## 待补技术点

- `targetSdk` 升到 34+（上架前置条件；`compileSdk` 已到 33）
- 补齐服务端接口、自动记账与 UI 流程的集成测试（已有纯逻辑单元测试）
- CI 流水线（当前无自动化构建，PR 门禁靠人工）

## 后台模块：技术点与入口

| 模块 | 技术点 | 入口 |
|---|---|---|
| 月度统计后台计算 | started service + 前台通知 + SharedPreferences 落盘 | 统计页「立即重算」 |
| 每月 1 号自动统计 | JobScheduler（一次性 Job、链式重排） | 「我的」→ 每月自动统计 |
| 每日记账提醒 | NotificationChannel + AlarmManager + 开机恢复 + 精确闹钟降级 | 「我的」→ 每日提醒 |
| 自动记账（通知 / 截图） | NotificationListenerService + 截图监听 + ML Kit OCR + AutoPoster 置信度门槛 | 「我的」→ 自动记账 |
| 云同步 | SyncManager 1.5 秒防抖 + 前台 5 分钟节流 + JobScheduler 2 小时周期 | 「我的」→ 云同步 |
| 应用内更新 | 拉取 `latest.json` + 下载 + 系统安装器 | 冷启动 / 「关于小账本」 |
| CSV 导出与分享 | FileProvider + ACTION_SEND + UTF-8 BOM + CSV 注入防护 | 「我的」→ 导出账单 CSV |
| 账单导入 | CSV / xlsx 表头定位 + PDFBox 文字层 + 事务批量写入 | 「我的」→ 导入账单 |
| 外币记账辅助 | HttpURLConnection + org.json + 本地汇率缓存（7 天过期） | 记一笔 → 币种下拉 |

实现细节与答辩要点见 `docs/后台任务-实现与答辩说明.md`、`docs/CSV导出与外币折算-实现说明.md`。

## 找回密码（手机号核对）

账号没有短信通道，找回走「核对注册手机号」而不是验证码：

| 场景 | 入口 | 接口 |
|---|---|---|
| 已登录且知道旧密码 | 我的 → 修改密码 | `POST /api/auth/change-password`（Bearer + 旧密码 + 新密码） |
| 已登录但忘了旧密码 | 我的 → 修改密码 → 忘记当前密码 | `POST /api/auth/reset-password`（Bearer + 手机号 + 新密码） |
| 完全退出登录后忘了密码 | 登录页 → 忘记密码？ | `POST /api/auth/reset-by-phone`（用户名 + 手机号 + 新密码） |
| 老账号补绑 / 换绑 | 我的 → 找回手机号 | `POST /api/auth/bind-phone`（Bearer + 手机号 + 登录密码） |
| 查询绑定状态 | 打开绑定面板时 | `GET /api/auth/me` → `{userId, username, phoneBound}` |

隐私与安全约定：

- 服务端只保存 BCrypt 密码哈希，不保存明文密码；
- 手机号用 AES/GCM 加密后存 `app_user.phone_enc`，库里没有明文；
- 任何响应都不回传号码，界面只显示「已设置 / 未设置」；
- 未登录重置的失败一律「用户名或手机号不对」，不区分账号是否存在；
- 重置成功作废该账号全部令牌，所有设备都要用新密码重新登录；
- 服务端部署时必须设置环境变量 `LEDGER_SECRET`（任意长随机串），否则会用内置开发密钥并在启动日志告警。

## 打赏

小账本由两位开发者一起维护，服务器、域名和每次更新都是一起扛。如果它帮你省下了一点记账时间，可以扫码请我们喝杯咖啡，两个码任选一个，金额随意。打赏完全自愿，不影响任何功能。

<table>
  <tr>
    <td align="center">
      <img src="app/src/main/res/drawable-nodpi/tip_qr.png" width="240" alt="开发者 A 微信收款码"><br>
      开发者 A
    </td>
    <td align="center">
      <img src="app/src/main/res/drawable-nodpi/tip_qr2.png" width="240" alt="开发者 B 微信收款码"><br>
      开发者 B
    </td>
  </tr>
</table>

有问题欢迎在 [Gitee Issues](https://gitee.com/jz-team-dev/jz-internet/issues) 里提，我们会看。

## 常见问题

- **编译报找不到 SDK**：需要 Android SDK Platform 33；`local.properties` 里的 `sdk.dir` 路径写错了，注意 Windows 用双反斜杠转义
- **依赖拉不下来**：检查是否被本地代理劫持，仓库已配腾讯镜像，通常不需要代理
- **登录提示连不上服务器**：确认网络能访问 `https://ledger.leoplod.fun`，并检查服务端 `/api/health`
- **截图记账没反应**：确认已授予相册权限，并在「我的 → 自动记账」里打开截图开关；回到 App 会补扫最近一小时的截图
- **换行符到处变红**：`.gitattributes` 已统一为 LF，`.bat`/`.cmd`/`.ps1` 为 CRLF，不要手动改
- **装了新包但旧数据没了**：包名变更后新旧是两个独立应用，数据不互通
- **git push 报代理错误**：仓库里配的 socks5 代理可能已失效，用 `git -c http.proxy= -c https.proxy= push` 临时绕过
