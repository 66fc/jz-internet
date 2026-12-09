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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.util.DateFormat

data class AllBillsUi(
    val ym: String,
    val monthLabel: String,
    /** true=只看本月；false=全部月份 */
    val monthOnly: Boolean,
    val order: Int,
    val type: Int,
    val rows: List<BillListRow>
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
            dao.queryAll().filter { it.type == type }
                .let { list ->
                    when (order) {
                        BillDao.ORDER_DATE_ASC -> list.sortedBy { it.date }
                        BillDao.ORDER_AMOUNT_DESC -> list.sortedByDescending { it.amount }
                        BillDao.ORDER_AMOUNT_ASC -> list.sortedBy { it.amount }
                        else -> list.sortedByDescending { it.date }
                    }
                }
        }
        val grouped = order == BillDao.ORDER_DATE_DESC || order == BillDao.ORDER_DATE_ASC
        return AllBillsUi(
            ym = ym,
            monthLabel = DateFormat.month(appContext, ym),
            monthOnly = monthOnly,
            order = order,
            type = type,
            rows = buildBillRows(appContext, bills, grouped)
        )
    }
}

/**
 * 「账单」tab：范围（本月/全部）+ 维度（支出/收入）+ 排序 + 列表。
 *
 * 布局沿用旧首页列表的读法：日期头 + 当日小计，组内发丝线分隔。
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
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.clickable { onMonthClick() }
            ) {
                Text(
                    text = state.monthLabel + "  ▾",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(3.dp)
            ) {
                BillsPill("支出", state.type == Bill.TYPE_EXPENSE) { onTypeChange(Bill.TYPE_EXPENSE) }
                BillsPill("收入", state.type == Bill.TYPE_INCOME) { onTypeChange(Bill.TYPE_INCOME) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(3.dp)
            ) {
                BillsPill("本月", state.monthOnly) { onScopeChange(true) }
                BillsPill("全部", !state.monthOnly) { onScopeChange(false) }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.clickable { onSortClick() }
            ) {
                Text(
                    text = "⇅  " + sortLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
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
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun BillsPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}
