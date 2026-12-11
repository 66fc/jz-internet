package com.jzteam.ledger.ui.bills

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.ExperimentalComposeUiApi
import com.jzteam.ledger.R
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.db.BillDao
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.DateFormat
import com.jzteam.ledger.util.MoneyUtil
import com.jzteam.ledger.util.SortSheet

data class CategoryBillsUi(
    val type: Int,
    val category: String,
    val icon: Int,
    /** true=只看本月；false=全部月份 */
    val monthOnly: Boolean,
    val meta: String,
    val totalCents: Long,
    /** 占本月支出/收入的百分比；全部月份时为 -1（没有「占本月」这个概念） */
    val sharePercent: Int,
    val order: Int,
    val rows: List<BillListRow>
) {
    val isEmpty: Boolean get() = rows.isEmpty()
}

/**
 * 分类账单数据源。
 *
 * 口径照抄旧 MainActivity.loadCategoryBills()：本月/全部两个范围共用同一套排序，
 * 排序跟着 Prefs 走（首页列表和这里共用同一个键）。
 */
class CategoryBillsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = BillDao(appContext)

    fun load(ym: String, monthOnly: Boolean, type: Int, category: String, order: Int): CategoryBillsUi {
        val scopeYm = if (monthOnly) ym else null
        val bills = dao.queryByCategory(scopeYm, type, category, order)
        val monthTotal = if (monthOnly) dao.sumByMonth(ym, type) else 0L
        var total = 0L
        for (bill in bills) {
            if (!bill.countsInStats()) continue
            total += if (bill.kind == Bill.KIND_REFUND) -bill.amount else bill.amount
        }
        val meta = if (monthOnly) {
            appContext.getString(R.string.cat_bills_meta_month, DateFormat.month(appContext, ym), bills.size)
        } else {
            appContext.getString(R.string.cat_bills_meta_all, bills.size)
        }
        val share = if (!monthOnly || monthTotal <= 0L) {
            -1
        } else {
            Math.round(total * 100.0 / monthTotal).toInt()
        }
        // 按日期排序才按日分组；按金额排序时平铺，否则日期头会和金额顺序打架
        val grouped = order == BillDao.ORDER_DATE_DESC || order == BillDao.ORDER_DATE_ASC
        return CategoryBillsUi(
            type = type,
            category = category,
            icon = Category.iconOf(type, category),
            monthOnly = monthOnly,
            meta = meta,
            totalCents = total,
            sharePercent = share,
            order = order,
            rows = buildBillRows(appContext, bills, grouped)
        )
    }
}

/** 排序胶囊上的文字：与旧 SortSheet 同一套文案 */
fun sortLabelOf(context: Context, order: Int): String = SortSheet.label(context, order)

/** 排序选项：顺序与 BillDao.ORDER_* 常量一一对应，不要单独改一边 */
val SORT_ORDERS = listOf(
    BillDao.ORDER_DATE_DESC,
    BillDao.ORDER_DATE_ASC,
    BillDao.ORDER_AMOUNT_DESC,
    BillDao.ORDER_AMOUNT_ASC
)

/**
 * 分类账单弹层。
 *
 * 固定占 92% 屏高：旧版靠 BottomSheetBehavior 撑开并关掉拖拽，
 * 这里直接用 Dialog + 底部对齐的 Surface，列表自己滚。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CategoryBillsSheet(
    state: CategoryBillsUi,
    sortLabel: String,
    onClose: () -> Unit,
    onScopeChange: (Boolean) -> Unit,
    onSortClick: () -> Unit,
    onBillClick: (Long) -> Unit
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(38.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.outline)
                    )
                    Spacer(Modifier.height(14.dp))

                    // 头部：水彩分类图标（不染色）+ 分类名 + 范围/笔数
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(state.icon),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.category,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = state.meta,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "✕",
                            fontSize = 20.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onClose() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    // 合计卡
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = LedgerColors.cardBorder(),
                        shadowElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "本分类合计",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = MoneyUtil.format(state.totalCents),
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = TABULAR_NUMS
                                    ),
                                    color = if (state.type == Bill.TYPE_EXPENSE) {
                                        LedgerColors.expenseInk()
                                    } else {
                                        LedgerColors.incomeInk()
                                    }
                                )
                            }
                            if (state.sharePercent >= 0) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primary
                                ) {
                                    Text(
                                        text = shareLabelOf(state),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    // 范围胶囊 + 排序胶囊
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
                            ScopePill("本月", state.monthOnly) { onScopeChange(true) }
                            ScopePill("全部", !state.monthOnly) { onScopeChange(false) }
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
                        BillEmptyState(text = "这个分类下还没有账单")
                    } else {
                        BillList(
                            rows = state.rows,
                            onBillClick = onBillClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

/** 占比胶囊文案：与旧版 R.string.cat_bills_share_* 同义 */
private fun shareLabelOf(state: CategoryBillsUi): String =
    if (state.type == Bill.TYPE_EXPENSE) {
        "占支出 " + state.sharePercent + "%"
    } else {
        "占收入 " + state.sharePercent + "%"
    }

@Composable
private fun ScopePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        modifier = Modifier.clickable { onClick() }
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

/** 排序选择弹层：四个选项，顺序与 SORT_ORDERS 一致 */
@Composable
fun SortDialog(
    current: Int,
    labelOf: (Int) -> String,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(
                    text = "排序方式",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(10.dp))
                for (order in SORT_ORDERS) {
                    val checked = order == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onPick(order) }
                            .padding(horizontal = 4.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = labelOf(order),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal
                            ),
                            color = if (checked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (checked) {
                            Text(
                                text = "✓",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}
