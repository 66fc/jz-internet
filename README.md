# 小账本 · jz-internet

一个面向大学生日常小额消费的 Android 记账 App（课程项目，两人协作）。

定位很简单：**三秒记一笔，一眼看清这个月花在哪。**

## 已实现功能

- 登录（SharedPreferences 记住登录态）
- 首页：本月支出 / 收入 / 结余汇总卡 + 预算进度
- 收支两个列表页（长按弹出上下文菜单，可编辑、删除）
- 记一笔：收入/支出切换、Spinner 选分类、金额输入、日期选择、SeekBar 调预算
- 统计页：分类占比饼图、近 6 个月趋势柱状图、分类排行、预算超支变红

## 技术栈

| 项 | 选型 |
|---|---|
| 语言 | Java |
| 构建 | AGP 7.1.3 / Gradle 7.2（wrapper，腾讯镜像） |
| SDK | compileSdk 32 / targetSdk 32 / minSdk 21 |
| 数据 | SQLite（`DbHelper` + `BillDao`）、SharedPreferences（`Prefs`） |
| UI | ViewPager2 + TabLayout、ListView、ConstraintLayout、CardView |
| 图表 | MPAndroidChart 3.1.0 |

## 目录结构

```
app/src/main/java/com/jzteam/ledger/
├── LoginActivity.java        登录
├── MainActivity.java         首页：汇总卡 + TabLayout + ViewPager2 + FAB
├── AddBillActivity.java      记一笔 / 编辑
├── adapter/BillAdapter.java
├── db/                       Bill 实体、DbHelper 建表、BillDao 增删改查与聚合
├── fragment/                 BillListFragment、StatsFragment
└── util/                     Category 分类常量、MoneyUtil、DateUtil、Prefs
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
| note | TEXT | 备注，可空 |
| created_at | INTEGER | 创建时间戳，同日排序用 |

金额一律以「分」存整数，显示时除以 100。浮点数累加会出现 `0.1 + 0.2 != 0.3`，这点在答辩时需要能讲清。

## 待补技术点

- 每日提醒（#IL0NHY）
- 后台月度统计 Service（#IL0NI2）
- CSV 导出与分享（#IL0NI5）
- 汇率 JSON 解析（#IL0NI8）
- 深色模式的真实适配（当前 `values-night` 与浅色一致，属于临时规避）

## 常见问题

- **编译报找不到 SDK**：`local.properties` 里的 `sdk.dir` 路径写错了，注意 Windows 用双反斜杠转义
- **依赖拉不下来**：检查是否被本地代理劫持，仓库已配腾讯镜像，通常不需要代理
- **换行符到处变红**：`.gitattributes` 已统一为 LF，`.bat`/`.cmd`/`.ps1` 为 CRLF，不要手动改
- **装了新包但旧数据没了**：包名变更后新旧是两个独立应用，数据不互通
