# CSV 导出 + 外币记账：实现说明与答辩要点

> 对应 Gitee 任务：`IL0NI5`（CSV 导出与系统分享）、`IL0NI8`（外币记账辅助：汇率接口 JSON 解析）
> 代码位置：`app/src/main/java/com/jzteam/ledger/export/CsvExporter.java`、`net/FxRateFetcher.java`、`util/FxRateStore.java`

---

## 一、CSV 导出（File 存储 + FileProvider + ACTION_SEND）

### 1.1 链路

```
统计页「导出本月 CSV」按钮
  → CsvExporter.export(context, ym)          ← 子线程：查库 + 拼 CSV + 写文件
      · BillDao.queryByMonth(ym, 支出/收入)   ← 复用现有口径，金额与页面一致
      · 按日期倒序、同日按创建时间倒序合并
      · 写到 getExternalFilesDir(DIRECTORY_DOCUMENTS)/bills-2026-12.csv
  → 回到主线程：CsvExporter.share()
      · FileProvider.getUriForFile() → content://com.jzteam.ledger.fileprovider/documents/bills-2026-12.csv
      · Intent.ACTION_SEND + type=text/csv + EXTRA_STREAM + FLAG_GRANT_READ_URI_PERMISSION
      · Intent.createChooser() 拉起微信/邮件/网盘
```

### 1.2 三个必须讲清的点

**① 为什么必须 FileProvider**
Android 7.0（API 24）起，把 `file://` URI 通过 Intent 交给别的应用会抛
`FileUriExposedException`（系统认为这泄露了私有路径）。FileProvider 是 ContentProvider 的子类，
把文件映射成 `content://` URI，接收方通过 ContentResolver 读，权限由 `grantUriPermissions` 控制。

- manifest：`androidx.core.content.FileProvider` + `authorities="${applicationId}.fileprovider"`
  + `android:grantUriPermissions="true"` + `meta-data` 指向 `res/xml/file_paths.xml`；
- `file_paths.xml` 只开放 `Documents/` 和内部兜底目录，**不给整个存储空间开口子**；
- 分享时必须 `FLAG_GRANT_READ_URI_PERMISSION`，否则对方拿到 URI 也读不了。

**② 为什么用 getExternalFilesDir 而不是 getExternalStorageDirectory**
`/sdcard` 根目录的读写从 Android 10 分区存储起就不再随便允许；`getExternalFilesDir()` 是
`Android/data/<包名>/files/` 下的应用专属目录，**不需要任何存储权限**，卸载即清理，也能被文件管理器看到。

**③ 中文乱码**
Excel 打开 UTF-8 无 BOM 的 CSV 会按 GBK 解释 → 乱码。写文件前先写 3 个字节 `EF BB BF`（BOM）。

### 1.3 转义

备注可能出现逗号、引号、换行。规则：字段含 `, " \n \r` 之一时整体加双引号，内部的双引号翻倍
（`他说"好"` → `"他说""好"""`）。不做这一步，Excel 会整行错列。

### 1.4 验收

1. 记几笔带逗号/引号的备注 → 导出 → 用 Excel 打开：中文正常、金额与页面一致、列不串；
2. 通过微信或邮件发出，对方能打开；
3. 本月无账单时提示「本月还没有账单可导出」，不生成空文件。

---

## 二、外币记账（HttpURLConnection + org.json）

### 2.1 链路（答辩按这个顺序讲）

```
AddBillActivity 选币种 USD
  → FxRateFetcher.fetchAsync()            ← 主线程调用，内部 new Thread
      new URL(https://open.er-api.com/v6/latest/CNY).openConnection()
      setConnectTimeout / setReadTimeout / Accept: application/json
      connect() → getResponseCode()==200 → getInputStream
      → BufferedReader(UTF-8) 读成字符串
      → new JSONObject(body) → optJSONObject("rates")
      → rates["USD"] 是「1 CNY = ? USD」，取倒数得「1 USD = ? CNY」
      → FxRateStore.save() 写 SharedPreferences 缓存
      → Handler(mainLooper).post(callback)   ← 切回主线程刷 UI
  → 输入 10 → 提示「≈ ¥66.81（1 USD = 6.6806 CNY · 12-05 17:55 更新）」
  → 保存时 amount = round(10 × 6.6806) 分，备注补「（USD 10.00）」
```

### 2.2 为什么取倒数

接口以 `CNY` 为 base，`rates.USD = 0.1497` 表示 **1 元人民币换 0.1497 美元**；
我们要的是「1 美元 = ? 人民币」，所以 `cnyPerUnit = 1 / rates.USD`。
缓存里直接存这个方向的数字，避免展示和入库两条路径各算一次倒数导致精度/取整不一致。

### 2.3 线程

- 网络请求放子线程，否则 `NetworkOnMainThreadException`；
- 回调统一 `post` 到主线程再动 View；
- 汇率请求做了「进行中不重复发」「本次已成功不重复发」两个去重。

### 2.4 失败兜底

`FxRateStore` 把上次成功的结果按币种存下来：

- 有缓存 → 直接显示「用上次汇率，xx 更新」；
- 没缓存且请求失败 → 提示「暂无 USD 汇率，保存时按原金额记账」，绝不崩溃；
- 断网场景下记账仍然可用，这是 issue 明确要求的验收点。

### 2.5 数据模型不变

数据库仍然只有 `amount`（人民币分）。外币只是「录入时的辅助」：
保存时折算成人民币，原币金额写进备注（`（USD 10.00）`，超过 20 字截断）。
**没有给 Bill 表加币种字段**，避免统计口径、CSV、预算三处都要跟着改。

### 2.6 验收

1. 选 USD 输入 10，能看到折算后人民币金额与汇率来源/更新时间；
2. 断网后再选一个没缓存过的币种：有兜底提示、App 不崩；
3. 保存后回列表，金额是人民币、备注带原币金额；
4. 能讲清「连接建立 → 读流 → JSON 解析 → 主线程刷新」整条链路。

---

## 三、可能需要追问的问题

1. **FileProvider 和 ContentProvider 什么关系？** FileProvider 是 ContentProvider 的一个现成实现，
   把「文件路径」包装成「URI」，用 `openFile` 返回 ParcelFileDescriptor。
2. **为什么不用 `File#toURI` 直接分享？** 7.0+ 会抛 `FileUriExposedException`，属于安全策略。
3. **CSV 里的金额为什么是元不是分？** 给人看/给 Excel 算的，`fen2yuan` 输出两位小数；数据库里仍是分。
4. **汇率多久更新？** 每次进「记一笔」选到外币、且本次会话还没成功过时请求一次；失败就用缓存。
5. **换币种会不会改已保存的账单？** 不会。保存那一刻折算定值，之后汇率变化不影响历史数据。
