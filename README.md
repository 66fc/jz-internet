# 小账本 · jz-internet

一个面向大学生日常小额消费的 Android 记账 App（课程项目，两人协作）。

定位很简单：**三秒记一笔，一眼看清这个月花在哪。**

## 已实现功能

- 登录 / 注册（本机账号，密码随机盐 + PBKDF2 哈希，SharedPreferences 记住登录态）
- 首页：本月支出 / 收入 / 结余汇总卡 + 预算进度 + 快切月份胶囊
- 底部三模块导航：首页 / 统计 / 我的
- 收支两个列表页（长按弹出上下文菜单，可编辑、删除）
- 记一笔：收入/支出切换、**4 列分类图标网格**、金额输入、日期选择、备注（≤20 字）、外币折算
- 预算设置：「我的」页弹窗设置当月预算（不在记一笔页）
- 分类管理：内置分类只读，自定义分类可新增 / 重命名（同步迁移历史账单）/ 删除
- 统计页：分类占比环形图（中心显示总额）、图例带百分比、分类排行条、近 6 个月趋势柱状图、预算超支变红
- 分类账单：点统计页分类排行的任意一行，弹出该分类账单，可切「本月 / 全部」、可直接点进编辑
- 账单排序：日期倒序 / 正序、金额从高到低 / 从低到高，首页列表与分类账单共用，选择本地记住
- 账单导入：支持支付宝 / 微信 / 小账本导出的 CSV，按交易单号去重，批量事务写入
- 后台月度统计：统计页「立即重算」（前台 Service 计算，结果写 SharedPreferences，页面读快照）
- 每月 1 号自动统计：「我的」页开关（JobScheduler 一次性 Job 链式重排）
- 每日记账提醒：「我的」页设置时间（NotificationChannel + AlarmManager，开机/升级后自动恢复）
- 支付通知自动记账提醒：监听微信 / 支付宝支付通知，弹「记一笔」提醒（需授予通知使用权）
- CSV 导出与分享：「我的」页「导出账单 CSV」，可选保存到手机或直接分享（FileProvider + ACTION_SEND，UTF-8 BOM）
- 外币记账辅助：记一笔选币种 → 按接口汇率折成人民币入库，原币金额写进备注（缓存 7 天过期）
- 深色模式：跟随系统 / 手动切换（「我的」页开关）
- 打赏入口：「我的」页展示两位开发者的微信收款码，金额随意，不影响任何功能
- 隐私政策页

## 技术栈

| 项 | 选型 |
|---|---|
| 语言 | Java |
| 构建 | AGP 7.1.3 / Gradle 7.2（wrapper，腾讯镜像） |
| SDK | compileSdk 32 / targetSdk 32 / minSdk 21 |
| 数据 | SQLite（`DbHelper` + `BillDao`，WAL 模式）、SharedPreferences（`Prefs`） |
| UI | ViewPager2 + TabLayout、ListView、ConstraintLayout、CardView、Material Components |
| 图表 | MPAndroidChart 3.1.0 |
| 网络 | HttpURLConnection + org.json（汇率接口） |

> `targetSdk 32` 低于 Google Play 当前门槛（需 34+）。课程项目可接受，但**上架前必须升级**。

## 目录结构

```
app/src/main/java/com/jzteam/ledger/
├── LoginActivity.java        登录 / 注册
├── MainActivity.java         首页：汇总卡 + 底部导航 + 各页容器
├── AddBillActivity.java      记一笔 / 编辑（含外币折算）
├── CategoryActivity.java     分类管理
├── adapter/BillAdapter.java
├── db/                       Bill 实体、DbHelper 建表与升级、BillDao 增删改查与聚合
├── fragment/                 BillListFragment、StatsFragment
├── stats/                    StatsCalculator（统计口径唯一实现）、MonthStats、StatsStore
├── service/                  StatsService、StatsJobService/Scheduler、PayNotificationService
├── reminder/                 ReminderScheduler、ReminderReceiver、BootReceiver
├── net/                      FxRateFetcher（汇率拉取）
├── export/                   CsvExporter（CSV 导出与分享，含注入防护）
└── util/                     Category、MoneyUtil、DateUtil、Prefs、PasswordUtils、
                              BillImporter、FxRateStore、Notifications
```

**包名统一为 `com.jzteam.ledger`**（2026-12-05 由模板默认的 `com.example.myapplication` 迁移而来，PR #2）。新增文件请放在这个包下，不要再用 `com.example.*`。

## 本地构建

需要：**JDK 11**、**Android SDK Platform 32**。Gradle 版本由 wrapper 管理，无需单独安装。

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

## 协作约定

- `main` 是保护分支，**任何人不能直接 push**，只能通过 Pull Request 合并
- 分支命名：`feature/xxx`、`fix/xxx`、`docs/xxx`，一个分支只做一件事
- PR 标题前缀：`feat:` / `fix:` / `refactor:` / `docs:` / `chore:`
- PR 描述里写 `closes #编号`，合并时自动关闭对应 Issue
- 每个 PR 需要 **评审 1 人 + 测试 1 人**（代码审查规则已配好，两人自动被指派），且**作者不能审自己的 PR**，所以必须互相审
- 提交前本地必须跑通 `assembleDebug`；测试通过指的是装到真机能跑，不只是能编译

## 当前分工

任务看板：https://gitee.com/jz-team-dev/jz-internet/board

| 负责人 | Issue | 内容 |
|---|---|---|
| Leoplod | #IL0NI5 | CSV 导出与系统分享（FileProvider） |
| Leoplod | #IL0NI8 | 外币记账辅助：汇率 JSON 解析 |
| xjr22929-coder | #IL0NHY | 每日记账提醒（Notification + AlarmManager） |
| xjr22929-coder | #IL0NI2 | 后台服务定时统计月度支出（Service） |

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

## 待补技术点

- `targetSdk` 升到 34+（上架前置条件）
- 单元测试覆盖（`MoneyUtil` / `StatsCalculator` / `MonthStats` / `BillImporter` 等纯逻辑类）
- CI 流水线（当前无自动化构建，PR 门禁靠人工）

## 后台模块：技术点与入口

| 模块 | 技术点 | 入口 |
|---|---|---|
| 月度统计后台计算 | started service + 前台通知 + SharedPreferences 落盘 | 统计页「立即重算」 |
| 每月 1 号自动统计 | JobScheduler（一次性 Job、链式重排） | 「我的」→ 每月自动统计 |
| 每日记账提醒 | NotificationChannel + AlarmManager + 开机恢复 + 精确闹钟降级 | 「我的」→ 每日提醒 |
| 支付通知自动记账 | NotificationListenerService + 正则提取金额 | 「我的」→ 自动记账提醒 |
| CSV 导出与分享 | FileProvider + ACTION_SEND + UTF-8 BOM + CSV 注入防护 | 「我的」→ 导出账单 CSV |
| 账单导入 | 表头关键字定位列 + GBK/UTF-8 自适应 + 事务批量写入 | 「我的」→ 导入账单 |
| 外币记账辅助 | HttpURLConnection + org.json + 本地汇率缓存（7 天过期） | 记一笔 → 币种下拉 |

实现细节与答辩要点见 `docs/后台任务-实现与答辩说明.md`、`docs/CSV导出与外币折算-实现说明.md`。

## 找回密码（手机号核对）

账号没有短信通道，找回走「核对注册手机号」而不是验证码：

| 场景 | 入口 | 接口 |
|---|---|---|
| 已登录但忘了旧密码 | 我的 → 修改密码 → 忘记当前密码 | `POST /api/auth/reset-password`（Bearer + 手机号 + 新密码） |
| 完全退出登录后忘了密码 | 登录页 → 忘记密码？ | `POST /api/auth/reset-by-phone`（用户名 + 手机号 + 新密码） |
| 老账号补绑 / 换绑 | 我的 → 找回手机号 | `POST /api/auth/bind-phone`（Bearer + 手机号 + 登录密码） |
| 查询绑定状态 | 打开绑定面板时 | `GET /api/auth/me` → `{userId, username, phoneBound}` |

隐私与安全约定：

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

- **编译报找不到 SDK**：`local.properties` 里的 `sdk.dir` 路径写错了，注意 Windows 用双反斜杠转义
- **依赖拉不下来**：检查是否被本地代理劫持，仓库已配腾讯镜像，通常不需要代理
- **换行符到处变红**：`.gitattributes` 已统一为 LF，`.bat`/`.cmd`/`.ps1` 为 CRLF，不要手动改
- **装了新包但旧数据没了**：包名变更后新旧是两个独立应用，数据不互通
- **git push 报代理错误**：仓库里配的 socks5 代理可能已失效，用 `git -c http.proxy= -c https.proxy= push` 临时绕过
