# 小账本（jz-internet）· 后台统计 + 每日提醒

本仓库是「小账本」Android 记账 App（Java + SQLite + 原生 View）。在原有功能之上补了两个后台模块：

| 模块 | 技术点 | 入口 |
|---|---|---|
| 月度统计后台计算 | started service + 前台服务通知 + SharedPreferences | 首页右上角「⋮」→ 立即统计 |
| 每日记账提醒 | Notification（渠道）+ AlarmManager + 开机恢复 | 首页右上角「⋮」→ 提醒时间 |
| 每月 1 号自动统计（进阶） | JobScheduler（一次性 Job 链式重排） | 首页右上角「⋮」→ 每月 1 号自动统计 |
| CSV 导出与分享 | File 存储 + FileProvider + ACTION_SEND | 统计页底部「导出本月 CSV」 |
| 外币记账辅助 | HttpURLConnection + org.json + 主线程回刷 + 缓存兜底 | 记一笔 → 币种 Spinner |

包名 `com.jzteam.ledger`，`compileSdk/targetSdk 32`、`minSdk 21`、AGP 7.1.3 / Gradle 7.2。

## 构建（本机已实测通过）

```bash
# JDK 必须用 11：Gradle 7.2 不支持 JDK 17+，官方 AGP 7.1 也要求 JDK 11
export JAVA_HOME=/path/to/jdk-11
export ANDROID_HOME=/path/to/android-sdk      # 需要 platforms;android-32 + build-tools;32.0.0

# 项目根的 local.properties（已被 .gitignore 忽略）：
#   sdk.dir=D:/path/to/android-sdk

./gradlew --no-daemon assembleDebug     # BUILD SUCCESSFUL → app/build/outputs/apk/debug/app-debug.apk
./gradlew --no-daemon lintDebug         # 静态检查
```

Android Studio 打开时注意：**Settings → Build Tools → Gradle → Gradle JDK 选 11**
（新版 Studio 自带 JBR 是 17/21/25，直接 Sync 会在 Gradle 7.2 上失败）。
缺 SDK 时用 SDK Manager 装 `Android 12.0 (API 32)` 与 `Build-Tools 32.0.0`。

## 演示路径

1. 登录页随便输用户名 + 4 位以上密码进入首页；
2. 记两笔支出、一笔收入；
3. 「⋮」→ **立即统计** → Toast「统计完成」，切到「统计」Tab，「后台统计（Service 计算）」卡片出现本月收支与环比；
4. 「⋮」→ **提醒时间** → 选 1 分钟后 → 到点收通知（文案带本月预算剩余）→ 点通知回首页；
5. 「⋮」→ 每月 1 号自动统计（可选，用 `dumpsys jobscheduler` 验证）。

## 关键文件

```
app/src/main/java/com/jzteam/ledger/
├── service/StatsService.java         started service、START_STICKY、前台通知、onDestroy 清理
├── service/StatsJobService.java      JobScheduler 执行体（每月 1 号）
├── service/StatsJobScheduler.java    一次性 Job + 链式重排
├── stats/StatsCalculator.java        统计口径唯一实现（Service 与页面共用）
├── stats/StatsStore.java             SharedPreferences 读写，key = last_stats_yyyy-MM
├── stats/MonthStats.java             统计快照 + 环比
├── reminder/ReminderScheduler.java   每日闹钟注册/取消/精确权限降级
├── reminder/ReminderReceiver.java    收广播 → 发通知 → 排明天
├── reminder/BootReceiver.java        开机/升级后恢复
├── export/CsvExporter.java           CSV 生成 + FileProvider 分享
├── net/FxRateFetcher.java            汇率请求与 JSON 解析（子线程 + 主线程回调）
├── util/FxRateStore.java             汇率缓存（断网兜底）
└── util/Notifications.java           通知渠道 + 通知构建
docs/后台任务-实现与答辩说明.md        原理、验收步骤、排错清单、答辩问答
docs/CSV导出与外币折算-实现说明.md     FileProvider、UTF-8 BOM、汇率换算方向与线程
```

详细设计（started vs bound、Android 8.0 限制、通知渠道、闹钟类型、精确闹钟权限、重启恢复、口径一致性校验）
见 `docs/后台任务-实现与答辩说明.md`。
