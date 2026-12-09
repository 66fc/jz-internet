package com.jzteam.ledger.ui.profile

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jzteam.ledger.AutoAccountingActivity
import com.jzteam.ledger.BuildConfig
import com.jzteam.ledger.CategoryActivity
import com.jzteam.ledger.LoginActivity
import com.jzteam.ledger.R
import com.jzteam.ledger.auto.BillEvents
import com.jzteam.ledger.auto.Reconciler
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.export.CsvExporter
import com.jzteam.ledger.net.AuthClient
import com.jzteam.ledger.reminder.ReminderScheduler
import com.jzteam.ledger.service.StatsJobScheduler
import com.jzteam.ledger.service.SyncJobScheduler
import com.jzteam.ledger.sync.SyncManager
import com.jzteam.ledger.ui.city.CityPickerActivity
import com.jzteam.ledger.update.UpdatePrompt
import com.jzteam.ledger.util.BankPdfTextExtractor
import com.jzteam.ledger.util.BillImporter
import com.jzteam.ledger.util.DateUtil
import com.jzteam.ledger.util.PasswordPolicy
import com.jzteam.ledger.util.PhoneUtil
import com.jzteam.ledger.util.Prefs
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** 导入预览弹层要显示的内容；确认后按 plan 落库 */
private class PendingImport(
    val source: String,
    val expenseSum: Long,
    val incomeSum: Long,
    val expenseCount: Int,
    val incomeCount: Int,
    val skippedLine: String,
    // 对账预判在构造时就拼成文案：lint 解析不了在 Composable 里对私有类取字段做格式化参数
    val reconLine: String?,
    val plan: Reconciler.Plan
)

/**
 * 「我的」页的全部动作。
 *
 * 页面（ProfileScreen）只管画，弹层（ProfileDialogs）只管输入；
 * 网络、SAF、调度器、退出登录的顺序都在这里。旧 MainActivity 里对应的
 * show*Sheet() 已全部搬过来，错误分支与顺序保持一致。
 */
class ProfileController(private val activity: ComponentActivity) {

    private val io = Executors.newSingleThreadExecutor()
    private val appContext = activity.applicationContext
    private val prefs = Prefs(appContext)
    private val dao = BillDao(appContext)
    private val auth = AuthClient(AuthClient.DEFAULT_BASE_URL)

    var state by mutableStateOf<ProfileUiState?>(null)
        private set

    // 弹层开关
    var showChangePassword by mutableStateOf(false)
    var showResetPassword by mutableStateOf(false)
    var showBindPhone by mutableStateOf(false)
    var showReminder by mutableStateOf(false)
    var showExport by mutableStateOf(false)
    var showTip by mutableStateOf(false)
    var showAbout by mutableStateOf(false)
    var showPrivacy by mutableStateOf(false)
    var showNotify by mutableStateOf(false)
    var showClearConfirm by mutableStateOf(false)
    var showLogoutConfirm by mutableStateOf(false)

    /** 表单提交中 + 各字段的报错（来自本地校验或服务端） */
    var submitting by mutableStateOf(false)
    var errors by mutableStateOf<Map<String, String>>(emptyMap())
    var phoneBound by mutableStateOf<Boolean?>(null)
    var exportMonth by mutableStateOf(DateUtil.currentMonth())

    private var pendingImport by mutableStateOf<PendingImport?>(null)

    // SAF：必须在 onCreate 里构造本控制器，launcher 才注册得上
    private val createCsv = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) exportToUri(uri) }

    private val openDoc = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) handleImport(uri) }

    fun reload() {
        io.execute {
            val loaded = try {
                ProfileRepository(appContext).load(DateUtil.currentMonth())
            } catch (t: Throwable) {
                android.util.Log.e("ProfileController", "reload failed", t)
                null
            }
            if (loaded != null) {
                activity.runOnUiThread { state = loaded }
            }
        }
    }

    fun shutdown() = io.shutdown()

    // ---------------- 简单跳转 ----------------

    fun openCategory() =
        activity.startActivity(Intent(activity, CategoryActivity::class.java))

    fun openAutoAccounting() =
        activity.startActivity(Intent(activity, AutoAccountingActivity::class.java))

    fun openCityPicker() =
        activity.startActivity(Intent(activity, CityPickerActivity::class.java))

    // ---------------- 云同步 ----------------

    fun syncNow() {
        say(appContext.getString(R.string.cloud_sync_running))
        SyncManager.get(appContext).syncNow { result ->
            val text = if (result.ok) {
                if (result.applied > 0) {
                    appContext.getString(R.string.cloud_sync_done, result.pushed, result.applied)
                } else {
                    appContext.getString(R.string.cloud_sync_up_to_date, result.pushed)
                }
            } else {
                appContext.getString(
                    R.string.cloud_sync_failed,
                    result.message ?: ""
                )
            }
            activity.runOnUiThread {
                say(text)
                reload()
            }
        }
    }

    // ---------------- 开关类 ----------------

    fun setMascotTalk(on: Boolean) {
        prefs.isMascotTalkEnabled = on
        SyncManager.get(appContext).requestSync()
        say(if (on) "小满会继续和你说话" else "小满先安静一会儿")
        reload()
    }

    fun setMonthlyJob(on: Boolean) {
        prefs.setMonthlyJobEnabled(on)
        SyncManager.get(appContext).requestSync()
        if (on) {
            StatsJobScheduler.scheduleMonthly(appContext)
            say(appContext.getString(R.string.stats_service_scheduled))
        } else {
            StatsJobScheduler.cancel(appContext)
            say(appContext.getString(R.string.stats_service_unscheduled))
        }
        reload()
    }

    // ---------------- 通知使用权 ----------------

    fun openNotifyDialog() {
        showNotify = true
    }

    fun requestListenerRebind() {
        try {
            // requestRebind 是 API 24 才有的静态方法，minSdk 21 必须先判版本
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                android.service.notification.NotificationListenerService.requestRebind(
                    android.content.ComponentName(
                        appContext,
                        com.jzteam.ledger.service.PayNotificationService::class.java
                    )
                )
            }
        } catch (ignored: Exception) {
            // 个别 ROM 上这个调用会抛，忽略即可，不影响手动去设置里授权
        }
    }

    // ---------------- 修改密码 ----------------

    fun openChangePassword() {
        if (!prefs.hasValidCloudToken()) {
            say(appContext.getString(R.string.pwd_need_login))
            return
        }
        errors = emptyMap()
        showChangePassword = true
    }

    fun submitChangePassword(oldPwd: String, newPwd: String, confirmPwd: String) {
        val local = validateWithOld(oldPwd, newPwd, confirmPwd)
        if (local != null) {
            errors = local
            return
        }
        val token = prefs.cloudToken ?: ""
        submitting = true
        errors = emptyMap()
        io.execute {
            try {
                val r = auth.changePassword(token, oldPwd, newPwd)
                // 服务端改密会作废该账号所有旧令牌、只补发一枚，必须换掉本地这枚，
                // 否则下一次同步就是 401 被迫登出。
                prefs.saveCloudSession(r.userId, r.username, r.token, r.expiresAt)
                activity.runOnUiThread {
                    submitting = false
                    showChangePassword = false
                    say(appContext.getString(R.string.pwd_changed_note))
                    reload()
                }
            } catch (e: AuthClient.AuthException) {
                activity.runOnUiThread {
                    submitting = false
                    val msg = e.message ?: ""
                    when {
                        e.isNetworkError -> {
                            errors = mapOf(Field.NEW to appContext.getString(R.string.login_error_network))
                            showChangePassword = true
                        }
                        e.status == 401 && msg.contains("旧密码") -> {
                            errors = mapOf(Field.OLD to msg)
                            showChangePassword = true
                        }
                        e.status == 401 -> {
                            // 令牌已失效：本地登录态作废，回登录页
                            say(msg.ifEmpty { appContext.getString(R.string.pwd_need_login) })
                            prefs.logout()
                            showChangePassword = false
                            toLogin()
                        }
                        e.status == 400 -> {
                            errors = mapOf(Field.NEW to msg)
                            showChangePassword = true
                        }
                        else -> {
                            say(appContext.getString(R.string.pwd_fail, msg))
                            showChangePassword = false
                        }
                    }
                }
            }
        }
    }

    // ---------------- 重置密码 ----------------

    fun openResetPassword() {
        showChangePassword = false
        errors = emptyMap()
        showResetPassword = true
    }

    fun submitResetPassword(rawPhone: String, newPwd: String, confirmPwd: String) {
        val phone = PhoneUtil.normalize(rawPhone)
        if (phone.isEmpty()) {
            errors = mapOf(Field.PHONE to appContext.getString(R.string.phone_empty))
            return
        }
        if (!PhoneUtil.isValid(phone)) {
            errors = mapOf(Field.PHONE to appContext.getString(R.string.phone_invalid))
            return
        }
        val local = validateNewOnly(newPwd, confirmPwd)
        if (local != null) {
            errors = local
            return
        }
        val token = prefs.cloudToken ?: ""
        submitting = true
        errors = emptyMap()
        io.execute {
            try {
                auth.resetWithToken(token, phone, newPwd)
                activity.runOnUiThread {
                    submitting = false
                    showResetPassword = false
                    // 重置成功会作废所有令牌，本地登录态直接作废，退回登录页
                    prefs.logout()
                    toLogin()
                }
            } catch (e: AuthClient.AuthException) {
                activity.runOnUiThread {
                    submitting = false
                    val msg = e.message ?: ""
                    when {
                        e.isNetworkError -> {
                            errors = mapOf(Field.NEW to appContext.getString(R.string.login_error_network))
                            showResetPassword = true
                        }
                        e.status == 401 && msg.contains("手机号") -> {
                            errors = mapOf(Field.PHONE to msg)
                            showResetPassword = true
                        }
                        e.status == 401 -> {
                            say(msg.ifEmpty { appContext.getString(R.string.pwd_need_login) })
                            prefs.logout()
                            showResetPassword = false
                            toLogin()
                        }
                        msg.contains("手机号") || msg.contains("绑定") -> {
                            errors = mapOf(Field.PHONE to msg)
                            showResetPassword = true
                        }
                        msg.contains("密码") -> {
                            errors = mapOf(Field.NEW to msg)
                            showResetPassword = true
                        }
                        else -> {
                            say(appContext.getString(R.string.pwd_old_forgot_fail, msg))
                            showResetPassword = false
                        }
                    }
                }
            }
        }
    }

    // ---------------- 绑定手机 ----------------

    fun openBindPhone() {
        if (!prefs.hasValidCloudToken()) {
            say(appContext.getString(R.string.pwd_need_login))
            return
        }
        errors = emptyMap()
        phoneBound = null
        showBindPhone = true
        val token = prefs.cloudToken ?: ""
        io.execute {
            try {
                val bound = auth.isPhoneBound(token)
                activity.runOnUiThread { phoneBound = bound }
            } catch (ignored: Exception) {
                // 状态问不到就保持默认文案，不打断用户操作
            }
        }
    }

    fun submitBindPhone(rawPhone: String, pwd: String) {
        val phone = PhoneUtil.normalize(rawPhone)
        if (phone.isEmpty()) {
            errors = mapOf(Field.PHONE to appContext.getString(R.string.phone_empty))
            return
        }
        if (!PhoneUtil.isValid(phone)) {
            errors = mapOf(Field.PHONE to appContext.getString(R.string.phone_invalid))
            return
        }
        if (pwd.isEmpty()) {
            errors = mapOf(Field.PWD to appContext.getString(R.string.login_error_password_empty))
            return
        }
        val token = prefs.cloudToken ?: ""
        submitting = true
        errors = emptyMap()
        io.execute {
            try {
                auth.bindPhone(token, phone, pwd)
                activity.runOnUiThread {
                    submitting = false
                    showBindPhone = false
                    phoneBound = true
                    say(appContext.getString(R.string.bind_ok))
                    reload()
                }
            } catch (e: AuthClient.AuthException) {
                activity.runOnUiThread {
                    submitting = false
                    val msg = e.message ?: ""
                    when {
                        e.isNetworkError -> {
                            errors = mapOf(Field.PWD to appContext.getString(R.string.login_error_network))
                            showBindPhone = true
                        }
                        e.status == 401 && msg.contains("密码") -> {
                            errors = mapOf(Field.PWD to msg)
                            showBindPhone = true
                        }
                        e.status == 401 -> {
                            say(msg.ifEmpty { appContext.getString(R.string.pwd_need_login) })
                            prefs.logout()
                            showBindPhone = false
                            toLogin()
                        }
                        msg.contains("手机号") -> {
                            errors = mapOf(Field.PHONE to msg)
                            showBindPhone = true
                        }
                        else -> {
                            say(appContext.getString(R.string.bind_fail, msg))
                            showBindPhone = false
                        }
                    }
                }
            }
        }
    }

    /** 改密：旧密码 + 新密码 + 确认，依次判空 → 策略 → 不能与旧密码相同 → 两次一致 */
    private fun validateWithOld(
        oldPwd: String,
        newPwd: String,
        confirmPwd: String
    ): Map<String, String>? {
        if (oldPwd.isEmpty()) {
            return mapOf(Field.OLD to appContext.getString(R.string.pwd_empty_old))
        }
        if (newPwd.isEmpty() || confirmPwd.isEmpty()) {
            return mapOf(Field.NEW to appContext.getString(R.string.pwd_empty_new))
        }
        val policy = policyError(newPwd)
        if (policy != null) return mapOf(Field.NEW to policy)
        if (newPwd == oldPwd) {
            return mapOf(Field.NEW to appContext.getString(R.string.pwd_same))
        }
        if (newPwd != confirmPwd) {
            return mapOf(Field.CONFIRM to appContext.getString(R.string.pwd_mismatch))
        }
        return null
    }

    /** 重置：没有旧密码，只判策略与两次一致 */
    private fun validateNewOnly(newPwd: String, confirmPwd: String): Map<String, String>? {
        if (newPwd.isEmpty() || confirmPwd.isEmpty()) {
            return mapOf(Field.NEW to appContext.getString(R.string.pwd_empty_new))
        }
        val policy = policyError(newPwd)
        if (policy != null) return mapOf(Field.NEW to policy)
        if (newPwd != confirmPwd) {
            return mapOf(Field.CONFIRM to appContext.getString(R.string.pwd_mismatch))
        }
        return null
    }

    private fun policyError(newPwd: String): String? {
        val problems = PasswordPolicy.check(newPwd, prefs.username ?: "")
        return if (problems.isEmpty()) null else problems.joinToString("\n")
    }

    // ---------------- 记账提醒 ----------------

    fun openReminder() {
        showReminder = true
    }

    fun saveReminder(enabled: Boolean, hour: Int, minute: Int) {
        showReminder = false
        if (enabled) {
            val ok = ReminderScheduler.setReminder(appContext, hour, minute)
            prefs.setReminder(true, hour, minute)
            say(
                appContext.getString(
                    if (ok) R.string.reminder_saved else R.string.reminder_no_exact
                )
            )
        } else {
            ReminderScheduler.disable(appContext)
            prefs.setReminder(false, hour, minute)
            say("提醒已关闭")
        }
        SyncManager.get(appContext).requestSync()
        reload()
    }

    // ---------------- 导出 / 分享 ----------------

    fun openExport() {
        exportMonth = DateUtil.currentMonth()
        showExport = true
    }

    fun shareCsv() {
        showExport = false
        val ym = exportMonth
        io.execute {
            try {
                val file = CsvExporter.export(appContext, ym)
                activity.runOnUiThread { CsvExporter.share(activity, ym, file) }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.profile_export_fail))
                }
            }
        }
    }

    fun saveCsv() {
        showExport = false
        val ym = exportMonth
        io.execute {
            if (dao.count() == 0) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.profile_export_empty))
                }
                return@execute
            }
            activity.runOnUiThread {
                createCsv.launch("小账本账单_" + ym + ".csv")
            }
        }
    }

    private fun exportToUri(uri: Uri) {
        io.execute {
            try {
                val bills = dao.queryAll()
                val csv = CsvExporter.buildCsv(appContext, bills)
                appContext.contentResolver.openOutputStream(uri).use { out ->
                    if (out != null) {
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    }
                }
                activity.runOnUiThread {
                    say(appContext.getString(R.string.profile_export_done, bills.size))
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.profile_export_fail))
                }
            }
        }
    }

    // ---------------- 导入 ----------------

    fun openImport() {
        // 文件选择器按 MIME 过滤会漏掉「.csv 但被系统认成别的类型」的文件，
        // 所以放开成一串常见类型，再按文件头分流 PDF / xlsx / 文本。
        openDoc.launch(
            arrayOf(
                "text/csv",
                "text/comma-separated-values",
                "text/plain",
                "application/csv",
                "application/vnd.ms-excel",
                "application/octet-stream",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
        )
    }

    private fun handleImport(uri: Uri) {
        say(appContext.getString(R.string.import_parsing))
        io.execute {
            val data: ByteArray
            try {
                data = readAll(uri) ?: throw IllegalStateException("no stream")
            } catch (tooBig: TooLargeException) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.import_too_large))
                }
                return@execute
            } catch (e: Exception) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.import_fail))
                }
                return@execute
            }

            val existing = dao.allExtIds()
            val result: BillImporter.Result
            try {
                result = when {
                    BillImporter.isPdf(data) -> {
                        val text = BankPdfTextExtractor.extract(appContext, data)
                        BillImporter.parseBankText(text, existing)
                    }
                    // 微信新版账单是 xlsx（zip 包），按文件头判断，不依赖后缀和 MIME——
                    // 用户从邮箱下载时文件名经常被改成 download、download(1) 这种
                    BillImporter.isXlsx(data) -> BillImporter.parseXlsx(data, existing)
                    else -> BillImporter.parse(BillImporter.decode(data), existing)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    say(appContext.getString(R.string.import_fail))
                }
                return@execute
            }

            if (result.bills.isEmpty()) {
                activity.runOnUiThread {
                    val msg = when {
                        result.duplicates > 0 -> R.string.import_all_dup
                        result.error == "pdf_empty" -> R.string.import_pdf_empty
                        result.error == "no_bank_rows" -> R.string.import_bank_none
                        else -> R.string.import_none
                    }
                    say(
                        if (result.duplicates > 0) {
                            appContext.getString(msg, result.duplicates)
                        } else {
                            appContext.getString(msg)
                        }
                    )
                }
                return@execute
            }

            // 先只读地算一遍对账：预览里要能看出「其中多少笔其实已经记过了」
            val plan = Reconciler.plan(dao, result.bills, result.dateFrom, result.dateTo)
            val skipped = when {
                result.duplicates + result.skipped == 0 && result.internalTransfers == 0 ->
                    appContext.getString(R.string.import_clean_line)
                result.internalTransfers > 0 -> appContext.getString(
                    R.string.import_skipped_line_internal,
                    result.duplicates,
                    result.skipped,
                    result.internalTransfers
                )
                else -> appContext.getString(
                    R.string.import_skipped_line,
                    result.duplicates,
                    result.skipped
                )
            }
            activity.runOnUiThread {
                pendingImport = PendingImport(
                    source = result.source,
                    expenseSum = result.expenseSum,
                    incomeSum = result.incomeSum,
                    expenseCount = result.expenseCount,
                    incomeCount = result.incomeCount,
                    skippedLine = skipped,
                    reconLine = if (plan.total() == 0) {
                        null
                    } else {
                        appContext.getString(
                            R.string.import_recon_preview,
                            plan.matched,
                            plan.inserted,
                            plan.conflicts
                        )
                    },
                    plan = plan
                )
            }
        }
    }

    private class TooLargeException : Exception()

    /**
     * 读入全部字节。超过上限直接报错，绝不截断后照常解析——
     * 那会让用户以为「已导入 N 笔」是完整结果。
     */
    private fun readAll(uri: Uri): ByteArray? {
        appContext.contentResolver.openInputStream(uri).use { input ->
            if (input == null) return null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > IMPORT_MAX_BYTES) {
                    throw TooLargeException()
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    fun confirmImport() {
        val pending = pendingImport ?: return
        pendingImport = null
        io.execute {
            // 批量写库放子线程 + 单事务：要么全成功，要么一条不写
            val r = Reconciler.apply(dao, pending.plan)
            activity.runOnUiThread {
                say(
                    appContext.getString(
                        R.string.import_done_recon,
                        r.inserted,
                        r.matched,
                        r.conflicts + r.notifyOnly
                    )
                )
                BillEvents.notifyChanged()
                // 导入的几十上百条不该等用户手动同步
                SyncManager.get(appContext).requestSync()
                reload()
            }
        }
    }

    fun dismissImport() {
        pendingImport = null
    }

    // ---------------- 关于 / 隐私 / 打赏 / 清数据 / 退出 ----------------

    fun openAbout() {
        showAbout = true
    }

    fun checkUpdate() {
        showAbout = false
        UpdatePrompt.check(activity, true)
    }

    fun openPrivacy() {
        showPrivacy = true
    }

    fun openTip() {
        showTip = true
    }

    fun openIssue() {
        showTip = false
        try {
            activity.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://gitee.com/jz-team-dev/jz-internet/issues")
                )
            )
        } catch (e: Exception) {
            say(appContext.getString(R.string.tip_sheet_issue_error))
        }
    }

    fun openClearConfirm() {
        showClearConfirm = true
    }

    fun clearAll() {
        showClearConfirm = false
        io.execute {
            val count = dao.deleteAll()
            activity.runOnUiThread {
                say(appContext.getString(R.string.profile_cleared) + " · " + count)
                BillEvents.notifyChanged()
                // 清空也要同步：deleteAll 记的是墓碑，推上去云端才会一起清掉
                SyncManager.get(appContext).requestSync()
                reload()
            }
        }
    }

    fun openLogoutConfirm() {
        showLogoutConfirm = true
    }

    /**
     * 退出登录。顺序敏感：令牌要在 prefs.logout() 清掉之前取出来；
     * 提醒闹钟和月度统计 Job 认的是开关不是登录态，不取消的话之后每天仍会
     * 把「本月还剩 ¥xxx」推到锁屏——多用户共用设备时等于泄露账单金额。
     */
    fun logout() {
        showLogoutConfirm = false
        val token = prefs.cloudToken ?: ""
        ReminderScheduler.disable(appContext)
        prefs.setMonthlyJobEnabled(false)
        SyncManager.get(appContext).requestSync()
        StatsJobScheduler.cancel(appContext)
        // 云同步的周期任务也要停：没令牌时它每次都会立刻失败，白唤醒
        SyncJobScheduler.cancel(appContext)
        prefs.logout()
        if (token.isNotEmpty()) {
            // 顺带把服务端这条令牌作废：只删本地的话，令牌还能用满 30 天。
            // 异步执行，失败也不拦退出流程。
            io.execute {
                try {
                    auth.logout(token)
                } catch (ignored: Exception) {
                }
            }
        }
        toLogin()
    }

    private fun toLogin() {
        val intent = Intent(activity, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        activity.startActivity(intent)
        activity.finish()
    }

    private fun say(text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    }

    // ---------------- 弹层渲染 ----------------

    @Composable
    fun Dialogs() {
        val current = state
        if (showChangePassword) {
            ChangePasswordDialog(
                submitting = submitting,
                errors = errors,
                onDismiss = { showChangePassword = false },
                onSubmit = { old, next, again -> submitChangePassword(old, next, again) },
                onForgot = { openResetPassword() }
            )
        }
        if (showResetPassword) {
            ResetPasswordDialog(
                username = prefs.username ?: "",
                submitting = submitting,
                errors = errors,
                onDismiss = { showResetPassword = false },
                onSubmit = { phone, next, again -> submitResetPassword(phone, next, again) }
            )
        }
        if (showBindPhone) {
            BindPhoneDialog(
                bound = phoneBound,
                submitting = submitting,
                errors = errors,
                onDismiss = { showBindPhone = false },
                onSubmit = { phone, pwd -> submitBindPhone(phone, pwd) }
            )
        }
        if (showReminder) {
            ReminderDialog(
                initialEnabled = prefs.isReminderEnabled,
                initialHour = prefs.reminderHour,
                initialMinute = prefs.reminderMinute,
                onDismiss = { showReminder = false },
                onSave = { enabled, h, m -> saveReminder(enabled, h, m) }
            )
        }
        if (showExport) {
            InfoDialog(
                title = appContext.getString(R.string.export_sheet_title, exportMonth),
                body = appContext.getString(R.string.export_sheet_desc),
                primaryText = appContext.getString(R.string.export_save),
                onPrimary = { saveCsv() },
                secondaryText = appContext.getString(R.string.export_share),
                onSecondary = { shareCsv() },
                onDismiss = { showExport = false }
            )
        }
        if (showAbout) {
            InfoDialog(
                title = appContext.getString(R.string.profile_about),
                body = appContext.getString(
                    R.string.profile_about_message,
                    BuildConfig.VERSION_NAME
                ),
                primaryText = appContext.getString(R.string.notify_dialog_ok),
                onPrimary = { showAbout = false },
                secondaryText = appContext.getString(R.string.check_update),
                onSecondary = { checkUpdate() },
                onDismiss = { showAbout = false }
            )
        }
        if (showPrivacy) {
            InfoDialog(
                title = appContext.getString(R.string.privacy_title),
                body = appContext.getString(R.string.privacy_body),
                primaryText = appContext.getString(R.string.notify_dialog_ok),
                onPrimary = { showPrivacy = false },
                onDismiss = { showPrivacy = false }
            )
        }
        if (showNotify) {
            val on = current?.notifyOn
                ?: ProfileRepository(appContext).isNotificationListenerEnabled()
            InfoDialog(
                title = appContext.getString(R.string.notify_dialog_title),
                body = appContext.getString(R.string.notify_dialog_desc) + "\n\n" +
                    appContext.getString(
                        R.string.notify_dialog_status,
                        appContext.getString(
                            if (on) R.string.profile_notify_on else R.string.profile_notify_off
                        )
                    ) + "\n\n" + appContext.getString(R.string.notify_dialog_path),
                primaryText = appContext.getString(
                    if (on) R.string.notify_dialog_disable else R.string.notify_dialog_open
                ),
                onPrimary = {
                    showNotify = false
                    requestListenerRebind()
                    openNotificationListenerSettings(activity)
                },
                secondaryText = appContext.getString(R.string.notify_dialog_cancel),
                onSecondary = { showNotify = false },
                onDismiss = { showNotify = false }
            )
        }
        if (showTip) {
            TipDialog(onDismiss = { showTip = false }, onIssueClick = { openIssue() })
        }
        if (showClearConfirm) {
            ConfirmDialog(
                title = appContext.getString(R.string.profile_clear_data),
                message = appContext.getString(R.string.profile_clear_confirm),
                okText = appContext.getString(R.string.delete_confirm_yes),
                danger = true,
                onConfirm = { clearAll() },
                onDismiss = { showClearConfirm = false }
            )
        }
        if (showLogoutConfirm) {
            ConfirmDialog(
                title = appContext.getString(R.string.account_logout),
                message = appContext.getString(R.string.account_logout_confirm),
                okText = appContext.getString(R.string.account_logout_yes),
                danger = true,
                onConfirm = { logout() },
                onDismiss = { showLogoutConfirm = false }
            )
        }
        pendingImport?.let { pending ->
            ImportPreviewDialog(
                source = pending.source,
                expenseSum = pending.expenseSum,
                incomeSum = pending.incomeSum,
                expenseCount = pending.expenseCount,
                incomeCount = pending.incomeCount,
                skippedLine = pending.skippedLine,
                reconLine = pending.reconLine,
                onConfirm = { confirmImport() },
                onDismiss = { dismissImport() }
            )
        }
    }

    companion object {
        private const val IMPORT_MAX_BYTES = 8 * 1024 * 1024
    }
}
