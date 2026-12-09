package com.jzteam.ledger.ui.bills

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jzteam.ledger.R
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.DateFormat
import com.jzteam.ledger.util.MoneyUtil

/** 一条账单在列表里要显示的东西；图标是水彩贴纸位图，不能染色 */
data class BillRowUi(
    val id: Long,
    val type: Int,
    val category: String,
    val note: String,
    val amountCents: Long,
    val date: String,
    val icon: Int,
    /** 来源角标：待确认 / 通知 / 导入 / 截图，手动账为 null */
    val srcTag: String?
)

sealed class BillListRow {
    data class DayHeader(val title: String, val sumCents: Long, val billType: Int) : BillListRow()

    data class Item(
        val row: BillRowUi,
        val lastInGroup: Boolean,
        /** 平铺排序（按金额）时没有日期头，日期挪到副标题 */
        val showDate: Boolean
    ) : BillListRow()
}

/** 口径与旧 BillAdapter 完全一致：待确认/已忽略/转账红包不计，退款按负数抵消 */
private fun daySumOf(bills: List<Bill>): Long {
    var sum = 0L
    for (bill in bills) {
        if (!bill.countsInStats()) {
            continue
        }
        sum += if (bill.kind == Bill.KIND_REFUND) -bill.amount else bill.amount
    }
    return sum
}

private fun srcTagOf(context: Context, bill: Bill): String? = when {
    bill.status == Bill.STATUS_PENDING -> context.getString(R.string.auto_pending_title)
    bill.source == Bill.SOURCE_NOTIFY -> context.getString(R.string.auto_source_notify)
    bill.source == Bill.SOURCE_IMPORT -> context.getString(R.string.auto_source_import)
    bill.source == Bill.SOURCE_SCREENSHOT -> context.getString(R.string.auto_source_screenshot)
    else -> null
}

fun toRowUi(context: Context, bill: Bill): BillRowUi = BillRowUi(
    id = bill.id,
    type = bill.type,
    category = bill.category,
    note = bill.note?.trim() ?: "",
    amountCents = bill.amount,
    date = bill.date ?: "",
    icon = Category.iconOf(bill.type, bill.category),
    srcTag = srcTagOf(context, bill)
)

/**
 * 把账单列表铺成可渲染的行。
 *
 * groupByDay=false 时平铺（按金额排序时用）：金额顺序和日期顺序本来就不一致，
 * 再插日期头会出现「12月06日」下面跟着 12月02日 的账。
 */
fun buildBillRows(context: Context, bills: List<Bill>, groupByDay: Boolean): List<BillListRow> {
    if (bills.isEmpty()) {
        return emptyList()
    }
    if (!groupByDay) {
        return bills.mapIndexed { index, bill ->
            BillListRow.Item(toRowUi(context, bill), index == bills.lastIndex, true)
        }
    }
    val rows = mutableListOf<BillListRow>()
    val grouped = LinkedHashMap<String, MutableList<Bill>>()
    for (bill in bills) {
        val key = bill.date ?: ""
        grouped.getOrPut(key) { mutableListOf() }.add(bill)
    }
    for ((day, dayBills) in grouped) {
        rows.add(
            BillListRow.DayHeader(
                title = DateFormat.day(context, day),
                sumCents = daySumOf(dayBills),
                billType = dayBills.first().type
            )
        )
        dayBills.forEachIndexed { index, bill ->
            rows.add(BillListRow.Item(toRowUi(context, bill), index == dayBills.lastIndex, false))
        }
    }
    return rows
}

@Composable
fun BillList(
    rows: List<BillListRow>,
    onBillClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        items(rows) { row ->
            when (row) {
                is BillListRow.DayHeader -> DayHeaderRow(row)
                is BillListRow.Item -> BillRowItem(row, onBillClick)
            }
        }
    }
}

@Composable
private fun DayHeaderRow(header: BillListRow.DayHeader) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = header.title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = MoneyUtil.format(header.sumCents),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BillRowItem(item: BillListRow.Item, onBillClick: (Long) -> Unit) {
    val row = item.row
    Column(modifier = Modifier.fillMaxWidth().clickable { onBillClick(row.id) }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(row.icon),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.category,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val tail = subtitleOf(row, item.showDate)
                if (tail.isNotEmpty()) {
                    Text(
                        text = tail,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = MoneyUtil.formatWithSign(row.amountCents, row.type),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (row.type == Bill.TYPE_EXPENSE) {
                    LedgerColors.Clay
                } else {
                    LedgerColors.Leaf
                }
            )
        }
        if (!item.lastInGroup) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 52.dp)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            )
        }
    }
}

/** 副标题：备注 · 来源；平铺模式下前面补日期 */
private fun subtitleOf(row: BillRowUi, showDate: Boolean): String {
    val tail = when {
        row.srcTag == null -> row.note
        row.note.isEmpty() -> row.srcTag
        else -> row.note + " · " + row.srcTag
    }
    if (!showDate) {
        return tail
    }
    // 日期已经在别处格式化成「12月09日」了；这里只有原始 yyyy-MM-dd，够用
    val day = row.date
    return if (tail.isEmpty()) day else day + " · " + tail
}

/** 列表空态：小满睡觉 + 一句话 */
@Composable
fun BillEmptyState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(R.drawable.mascot_sleep),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
