package com.jzteam.ledger.ui.stats

import android.content.Context
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.stats.StatsStore
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.DateFormat
import com.jzteam.ledger.util.Prefs

/** 一个分类当月的合计；图标走水彩贴纸那套，不能染色 */
data class CategoryStat(
    val category: String,
    val amountCents: Long,
    val icon: Int
)

/** 趋势柱的一根：近 6 月里的一个月 */
data class MonthPointUi(
    val ym: String,
    val label: String,
    val amountCents: Long
)

/** 后台统计服务算好的月度快照，没有就是 null（页面显示引导文案） */
data class ServiceSnapshot(
    val expenseCents: Long,
    val prevExpenseCents: Long,
    val incomeCents: Long,
    val prevIncomeCents: Long,
    val updatedAt: Long
)

data class StatsUiState(
    val ym: String,
    val monthLabel: String,
    /** Bill.TYPE_EXPENSE / TYPE_INCOME：决定环、排行、趋势看哪个维度 */
    val type: Int,
    val budgetCents: Long,
    /** 预算卡只认支出，切到收入维度也不变 */
    val monthExpenseCents: Long,
    val categories: List<CategoryStat>,
    val months: List<MonthPointUi>,
    val service: ServiceSnapshot?
) {
    /** 当前维度的分类合计，也是环心显示的总额 */
    val totalCents: Long get() = categories.sumOf { it.amountCents }

    val isExpense: Boolean get() = type == Bill.TYPE_EXPENSE
}

/**
 * 统计页数据源。
 *
 * 旧版 StatsFragment 在主线程直接查库（onResume 频繁调用、账单多时掉帧）；
 * 这里同样只做纯读，调用方（Activity）负责放到子线程。
 */
class StatsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = BillDao(appContext)
    private val prefs = Prefs(appContext)

    fun load(ym: String, type: Int): StatsUiState {
        val sums = dao.sumByCategory(ym, type)
        val categories = sums.map { sum ->
            CategoryStat(
                category = sum.category,
                amountCents = sum.amount,
                icon = Category.iconOf(type, sum.category)
            )
        }
        val months = dao.lastMonths(ym, 6, type).map { point ->
            MonthPointUi(
                ym = point.ym,
                label = DateFormat.shortMonth(appContext, point.ym),
                amountCents = point.amount
            )
        }
        val stats = StatsStore.load(appContext, ym)
        val service = stats?.let {
            ServiceSnapshot(
                expenseCents = it.expense,
                prevExpenseCents = it.prevExpense,
                incomeCents = it.income,
                prevIncomeCents = it.prevIncome,
                updatedAt = it.updatedAt
            )
        }
        return StatsUiState(
            ym = ym,
            monthLabel = DateFormat.month(appContext, ym),
            type = type,
            budgetCents = prefs.getBudget(ym),
            monthExpenseCents = dao.sumByMonth(ym, Bill.TYPE_EXPENSE),
            categories = categories,
            months = months,
            service = service
        )
    }
}
