package com.jzteam.ledger.ui.home

import android.content.Context
import com.jzteam.ledger.R
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.db.GameDao
import com.jzteam.ledger.gamify.GamifyEngine
import com.jzteam.ledger.net.WeatherFetcher
import com.jzteam.ledger.ui.mood.MascotBrain
import com.jzteam.ledger.ui.mood.MascotPose
import com.jzteam.ledger.ui.mood.MoodEngine
import com.jzteam.ledger.ui.mood.WeatherKind
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.DateUtil
import com.jzteam.ledger.util.Prefs
import java.util.Calendar

/** 首页挑战卡片的一行 */
data class ChallengeUi(
    val uuid: String,
    val code: String,
    val title: String,
    val target: Long,
    val progress: Long,
    val unit: String,
    val done: Boolean
) {
    val ratio: Float
        get() = if (target <= 0L) 0f else (progress.toFloat() / target.toFloat()).coerceIn(0f, 1f)
}

/** 成长庆祝：阶段提升 / 新徽章时在首页放一次 */
data class CelebrationUi(
    val stage: Int,
    val stageName: String,
    val line: String,
    val badges: List<String>
)

/**
 * 首页真实数据源。
 *
 * 样板阶段用的是写死的假数据，这里换成真读：账单汇总来自 BillDao，
 * 预算/城市/小满开关来自 Prefs，打卡与徽章来自 GameDao，天气来自 Open-Meteo。
 *
 * 所有方法都必须在子线程调用（DB 查询 + 天气请求）。
 */
class HomeRepository(private val context: Context) {

    fun load(): HomeUiState {
        val dao = BillDao(context)
        val game = GameDao(context)
        val prefs = Prefs(context)
        val today = DateUtil.today()
        val ym = DateUtil.currentMonth()
        // 分类表（含用户自定义分类）要先刷新，否则图标会落回默认
        Category.refresh(context)

        val expense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE)
        val income = dao.sumByMonth(ym, Bill.TYPE_INCOME)
        val budget = prefs.getBudget(ym)
        val streak = game.currentStreak(today)
        val stage = game.stage()
        val billCount = dao.count().toLong()

        // 天气：没选城市 / 没网 / 失败一律降级为「晴」，绝不影响记账
        val snapshot = WeatherFetcher.load(context)
        val weather = if (snapshot == null) WeatherKind.SUNNY else MoodEngine.weatherOf(snapshot.wmoCode)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val ratio = if (budget <= 0L) 0.0 else expense.toDouble() / budget.toDouble()
        val mood = MoodEngine.of(hour, weather, ratio, streak)

        // 挑战：先重算进度（跨天、换设备都要重算），再读出来展示
        GamifyEngine.refreshChallenges(context)
        val challenges = game.queryActiveChallenges().map { row ->
            ChallengeUi(
                uuid = row.uuid,
                code = row.code,
                title = row.title,
                target = row.target,
                progress = row.progress,
                unit = GamifyEngine.challengeUnit(row.code),
                done = row.status == GameDao.CHALLENGE_DONE
            )
        }

        // 最近有账单的那一天：首页只展示一天，避免长列表
        val monthExpense = dao.queryByMonth(ym, Bill.TYPE_EXPENSE).filter { it.countsInStats() }
        val latestDate = monthExpense.mapNotNull { it.date }.maxOrNull()
        val dayBills = if (latestDate == null) emptyList() else monthExpense.filter { it.date == latestDate }
        val rows = dayBills.take(6).map { bill ->
            BillRow(
                category = bill.category ?: "未分类",
                merchant = bill.merchant ?: bill.note ?: "",
                source = sourceLabel(bill.source),
                amountCents = bill.amount,
                icon = categoryIcon(bill.category),
                id = bill.id,
                isRefund = bill.kind == Bill.KIND_REFUND
            )
        }

        // 徽章：庆祝与头图贴纸共用这一份，按达成时间倒序
        val badgeCodes = game.queryBadges(true)
            .sortedByDescending { it.achievedAt }
            .map { it.code }
        // 庆祝：阶段涨了 / 徽章多了才放，放完把游标推上去，保证只庆祝一次
        val celebration = buildCelebration(prefs, badgeCodes, stage, today)

        // 小满姿态始终跟着情境走；主动冒泡每天最多 2 次，关掉开关后不再主动弹气泡
        val talkEnabled = prefs.isMascotTalkEnabled
        val shown = prefs.getBubbleCountToday(today)
        val moodLine = MascotBrain.line(mood, billCount, today.hashCode().toLong() + shown)
        val mascotPose = moodLine.pose
        var mascotLine = ""
        if (talkEnabled && shown < 2) {
            prefs.bumpBubbleCount(today)
            mascotLine = moodLine.text
        }

        return HomeUiState(
            userName = prefs.username ?: "",
            monthLabel = monthLabel(ym),
            expenseCents = expense,
            incomeCents = income,
            budgetCents = budget,
            streakDays = streak,
            stage = stage,
            mascotPose = mascotPose,
            mascotLine = mascotLine,
            hour = hour,
            weather = weather,
            dayLabel = dayLabel(latestDate, today),
            // 退款按负数抵消，与 BillDao.AMOUNT_SIGNED / 账单页日头口径保持一致
            dayTotalCents = dayBills.sumOf {
                if (it.kind == Bill.KIND_REFUND) -it.amount else it.amount
            },
            bills = rows,
            challenges = challenges,
            celebration = celebration,
            cityLabel = prefs.weatherCityName ?: "",
            billCount = billCount,
            nextStageCount = GamifyEngine.nextStageCount(stage),
            badgeCodes = badgeCodes
        )
    }

    /** 记一笔回来后用：只有小满被戳、或者挑战刚完成时才需要 */
    fun refreshChallengesOnly(): List<ChallengeUi> {
        val game = GameDao(context)
        GamifyEngine.refreshChallenges(context)
        return game.queryActiveChallenges().map { row ->
            ChallengeUi(
                row.uuid, row.code, row.title, row.target, row.progress,
                GamifyEngine.challengeUnit(row.code), row.status == GameDao.CHALLENGE_DONE
            )
        }
    }

    private fun buildCelebration(
        prefs: Prefs,
        badgeCodes: List<String>,
        stage: Int,
        today: String
    ): CelebrationUi? {
        val badgeCount = badgeCodes.size
        val lastStage = prefs.lastSeenStage
        val lastBadges = prefs.lastSeenBadgeCount
        val stageUp = stage > lastStage
        val newBadges = badgeCount - lastBadges
        if (!stageUp && newBadges <= 0) {
            // 首次进首页不庆祝，把游标对齐
            prefs.lastSeenStage = stage
            prefs.lastSeenBadgeCount = badgeCount
            return null
        }
        val names = if (newBadges > 0) {
            badgeCodes.take(newBadges).map { GamifyEngine.badgeName(it) }
        } else {
            emptyList()
        }
        prefs.lastSeenStage = stage
        prefs.lastSeenBadgeCount = badgeCount
        val line = if (stageUp) {
            MascotBrain.stageUp(today.hashCode().toLong()).text
        } else {
            MascotBrain.badge(today.hashCode().toLong()).text
        }
        return CelebrationUi(
            stage = stage,
            stageName = GamifyEngine.stageName(stage),
            line = line,
            badges = names
        )
    }

    private fun monthLabel(ym: String): String {
        val month = DateUtil.parseMonth(ym)
        return month.toString() + "月"
    }

    private fun dayLabel(date: String?, today: String): String {
        if (date == null) return ""
        if (date == today) return "今天"
        val yesterday = DateUtil.shiftDay(today, -1)
        if (date == yesterday) return "昨天"
        return try {
            val month = date.substring(5, 7).trimStart('0')
            val day = date.substring(8, 10).trimStart('0')
            month + "月" + day + "日"
        } catch (e: Exception) {
            date
        }
    }

    private fun sourceLabel(source: Int): String = when (source) {
        Bill.SOURCE_NOTIFY -> "通知"
        Bill.SOURCE_IMPORT -> "导入"
        Bill.SOURCE_SCREENSHOT -> "截图"
        Bill.SOURCE_A11Y -> "无障碍"
        else -> "手记"
    }

    /**
     * 分类图标：内置分类与「其他」细分直接走项目自带的水彩贴纸图标
     * （和记账页、统计页同一套）；自定义分类落不到就按关键字猜一个。
     */
    private fun categoryIcon(name: String?): Int {
        if (name.isNullOrBlank()) {
            return R.drawable.lux_cat_other
        }
        val known = Category.iconOf(Bill.TYPE_EXPENSE, name)
        if (known != R.drawable.lux_cat_other || name == "其他") {
            return known
        }
        val n = name
        return when {
            n.contains("餐") || n.contains("吃") || n.contains("奶茶") || n.contains("咖啡") -> R.drawable.lux_cat_food
            n.contains("交通") || n.contains("车") || n.contains("地铁") || n.contains("公交") -> R.drawable.lux_cat_transport
            n.contains("购") || n.contains("买") || n.contains("超市") -> R.drawable.lux_cat_shopping
            n.contains("娱乐") || n.contains("游戏") || n.contains("电影") -> R.drawable.lux_cat_fun
            n.contains("居家") || n.contains("房租") || n.contains("水电") || n.contains("日用") -> R.drawable.lux_cat_home
            n.contains("医") || n.contains("药") || n.contains("健康") -> R.drawable.lux_cat_medical
            n.contains("学") || n.contains("书") || n.contains("教育") -> R.drawable.lux_cat_study
            n.contains("人") || n.contains("礼") || n.contains("红包") -> R.drawable.lux_cat_gift
            n.contains("旅") || n.contains("酒店") -> R.drawable.lux_cat_transport
            n.contains("宠") -> R.drawable.lux_more_pet
            n.contains("数码") || n.contains("手机") || n.contains("话费") -> R.drawable.lux_more_phone
            n.contains("工资") || n.contains("收入") || n.contains("奖金") || n.contains("理财") -> R.drawable.lux_cat_salary
            else -> R.drawable.lux_cat_other
        }
    }
}
