package com.jzteam.ledger.ui.bills

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
import com.jzteam.ledger.util.DateFormat
import com.jzteam.ledger.util.MoneyUtil

data class AllBillsUi(
    val ym: String,
    val monthLabel: String,
    /** true=只看本月；false=全部月份 */
    val monthOnly: Boolean,
    val order: Int,
    val type: Int,
    val rows: List<BillListRow>,
    val billCount: Int = 0,
    val totalCents: Long = 0L
) {
    val isEmpty: Boolean get() = rows.isEmpty()
}

/**
 * 「账单」tab 数据源：整月（或全部）账单，按当前排序铺开。
 *
 * 口径与分类账单一致：按日期排序才按日分组，按金额排序时平铺。
 */
class AllBillsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = BillDao(appContext)

    fun load(ym: String, monthOnly: Boolean, type: Int, order: Int): AllBillsUi {
        val bills: List<Bill> = if (monthOnly) {
            dao.queryByMonth(ym, type, order)
        } else {
            dao.queryAll()
                .filter { it.type == type && it.status != Bill.STATUS_IGNORED }
                .let { list ->
                    when (order) {
                        BillDao.ORDER_DATE_ASC -> list.sortedWith(compareBy<Bill>({ it.date }, { it.createdAt }))
                        BillDao.ORDER_AMOUNT_DESC -> list.sortedByDescending { it.amount }
                        BillDao.ORDER_AMOUNT_ASC -> list.sortedBy { it.amount }
                        else -> list.sortedWith(compareByDescending<Bill>({ it.date }).thenByDescending { it.createdAt })
                    }
                }
        }
        val grouped = order == BillDao.ORDER_DATE_DESC || order == BillDao.ORDER_DATE_ASC
        var total = 0L
        for (bill in bills) {
            if (!bill.countsInStats()) continue
            total += if (bill.kind == Bill.KIND_REFUND) -bill.amount else bill.amount
        }
        return AllBillsUi(
            ym = ym,
            monthLabel = DateFormat.month(appContext, ym),
            monthOnly = monthOnly,
            order = order,
            type = type,
            rows = buildBillRows(appContext, bills, grouped),
            billCount = bills.size,
            totalCents = total
        )
    }
}

/**
 * 「账单」tab：标题 + 月份/收支控制条 + 当期小计卡片条 + 按日白卡列表。
 */
@Composable
fun AllBillsScreen(
    state: AllBillsUi,
    sortLabel: String,
    onScopeChange: (Boolean) -> Unit,
    onTypeChange: (Int) -> Unit,
    onSortClick: () -> Unit,
    onMonthClick: () -> Unit,
    onBillClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val isExpense = state.type == Bill.TYPE_EXPENSE
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(14.dp))
        // 顶栏：与首页一致的标题呼吸感 + 右侧支出/收入切换
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "账单",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(3.dp)
            ) {
                BillsPill("支出", isExpense) { onTypeChange(Bill.TYPE_EXPENSE) }
                BillsPill("收入", !isExpense) { onTypeChange(Bill.TYPE_INCOME) }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 轻量筛选与当期汇总条：把月份/范围/排序收束成干净的一条轻卡
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = LedgerColors.cardBorder(),
            shadowElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(2.dp)
                        ) {
                            CompactPill("本月", state.monthOnly) { onScopeChange(true) }
                            CompactPill("全部", !state.monthOnly) { onScopeChange(false) }
                        }
                        if (state.monthOnly) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onMonthClick() }
                            ) {
                                Text(
                                    text = state.monthLabel + " ▾",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSortClick() }
                    ) {
                        Text(
                            text = "⇅ " + sortLabel,
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (state.billCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = (if (state.monthOnly) state.monthLabel else "全部月份") +
                                " · 共 ${state.billCount} 笔",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = (if (isExpense) "支出 " else "收入 ") + MoneyUtil.format(state.totalCents),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                            color = if (isExpense) LedgerColors.expenseInk() else LedgerColors.incomeInk()
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (state.isEmpty) {
            BillEmptyState(
                text = if (state.monthOnly) "这个月还没有账单，小满等你记第一笔～" else "还没有任何账单"
            )
        } else {
            BillList(
                rows = state.rows,
                onBillClick = onBillClick,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun BillsPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
            ),
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun CompactPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
