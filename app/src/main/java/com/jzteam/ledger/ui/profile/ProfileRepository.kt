package com.jzteam.ledger.ui.profile

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.jzteam.ledger.BuildConfig
import com.jzteam.ledger.R
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.Prefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「我的」页要显示的全部状态。
 *
 * 旧版 bindProfile() 在主线程直接查库并写一堆 TextView；这里把「读」收进数据层，
 * 页面只负责画。开关类状态（提醒/月报/小满的话）由页面写回后调用 reload。
 */
data class ProfileUiState(
    val userName: String,
    val avatarChar: String,
    val monthExpenseCents: Long,
    val monthIncomeCents: Long,
    val budgetCents: Long,
    val budgetLabel: String,
    val categoryLabel: String,
    val cityLabel: String,
    val mascotTalkOn: Boolean,
    val notifyOn: Boolean,
    val autoState: String,
    val reminderLabel: String,
    val cloudState: String,
    val monthlyJobOn: Boolean,
    val versionName: String
) {
    val balanceCents: Long get() = monthIncomeCents - monthExpenseCents
}

class ProfileRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = BillDao(appContext)
    private val prefs = Prefs(appContext)

    fun load(ym: String): ProfileUiState {
        val user = prefs.getUsername()
        val expense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE)
        val income = dao.sumByMonth(ym, Bill.TYPE_INCOME)
        val budget = prefs.getBudget(ym)
        val customCount = Category.customOf(Bill.TYPE_EXPENSE).size +
            Category.customOf(Bill.TYPE_INCOME).size
        val city = prefs.weatherCityName
        val pending = dao.countByStatus(Bill.STATUS_PENDING)
        val unrecon = dao.countUnreconciled()
        val autoState = when {
            pending > 0 && unrecon > 0 ->
                appContext.getString(R.string.auto_status_both, pending, unrecon)
            pending > 0 ->
                appContext.getString(R.string.auto_status_pending_count, pending)
            unrecon > 0 ->
                appContext.getString(R.string.auto_status_unrecon_only, unrecon)
            else -> appContext.getString(R.string.auto_status_none)
        }
        val reminderLabel = if (prefs.isReminderEnabled) {
            appContext.getString(
                R.string.reminder_on,
                timeText(prefs.reminderHour, prefs.reminderMinute)
            )
        } else {
            appContext.getString(R.string.profile_notify_off)
        }
        return ProfileUiState(
            userName = user,
            avatarChar = if (user.isEmpty()) "U" else user.substring(0, 1).uppercase(Locale.ROOT),
            monthExpenseCents = expense,
            monthIncomeCents = income,
            budgetCents = budget,
            budgetLabel = if (budget > 0L) {
                com.jzteam.ledger.util.MoneyUtil.format(budget)
            } else {
                "未设置"
            },
            categoryLabel = if (customCount == 0) {
                appContext.getString(R.string.category_builtin_only)
            } else {
                appContext.getString(R.string.category_custom_count, customCount)
            },
            cityLabel = if (city.isNullOrEmpty()) "未设置" else city,
            mascotTalkOn = prefs.isMascotTalkEnabled,
            notifyOn = isNotificationListenerEnabled(),
            autoState = autoState,
            reminderLabel = reminderLabel,
            cloudState = cloudStateText(),
            monthlyJobOn = prefs.isMonthlyJobEnabled,
            versionName = BuildConfig.VERSION_NAME
        )
    }

    /** 云同步状态文案：口径与旧 cloudStateText() 一致 */
    fun cloudStateText(): String {
        if (!prefs.hasValidCloudToken()) {
            return appContext.getString(R.string.cloud_state_off)
        }
        val error = prefs.lastSyncError
        val at = prefs.lastSyncAt
        if (error.isNotEmpty() && at == 0L) {
            return appContext.getString(R.string.cloud_state_failed)
        }
        if (at <= 0L) {
            return appContext.getString(R.string.cloud_state_never)
        }
        val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(at))
        return if (error.isNotEmpty()) {
            appContext.getString(R.string.cloud_state_failed)
        } else {
            appContext.getString(R.string.cloud_state_done, time)
        }
    }

    /**
     * 通知使用权是否生效。
     *
     * 判定分两层，任一成立就算已开启：系统设置里勾选了本应用；或者监听服务真的连上过。
     * 只看第一层会出现「明明授权了却显示未开启」。
     */
    fun isNotificationListenerEnabled(): Boolean =
        isListenerEnabledInSettings() || prefs.isNotifyListenerConnected

    private fun isListenerEnabledInSettings(): Boolean {
        try {
            // androidx.core 1.9 的这个方法是静态的，Java 里能靠实例调用蒙混过去，Kotlin 不行
            val packages = NotificationManagerCompat.getEnabledListenerPackages(appContext)
            if (packages.contains(appContext.packageName)) {
                return true
            }
        } catch (ignored: Exception) {
            // 个别 ROM 上这个 API 本身会抛，继续走下面的兜底
        }
        try {
            val flat = Settings.Secure.getString(
                appContext.contentResolver,
                "enabled_notification_listeners"
            )
            if (!flat.isNullOrEmpty()) {
                val me = com.jzteam.ledger.service.PayNotificationService::class.java.name
                val pkg = appContext.packageName
                for (item in flat.split(":")) {
                    val trimmed = item.trim()
                    // 标准写法是「包名/服务全名」；有的 ROM 只写包名
                    if (trimmed == pkg || (trimmed.startsWith("$pkg/") && trimmed.contains(me))) {
                        return true
                    }
                }
            }
        } catch (ignored: Exception) {
        }
        return false
    }

    companion object {
        fun timeText(hour: Int, minute: Int): String =
            String.format(Locale.CHINA, "%02d:%02d", hour, minute)
    }
}

/** 打开「通知使用权」系统设置页：API 21 没有独立设置页，退回应用详情页 */
fun openNotificationListenerSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
        context.startActivity(android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } else {
        context.startActivity(
            android.content.Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + context.packageName)
            )
        )
    }
}
