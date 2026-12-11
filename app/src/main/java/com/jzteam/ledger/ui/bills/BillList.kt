package com.jzteam.ledger.ui.bills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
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
    /** 来源角标：待确认 / 通知 / 导入 / 截图 / 无障碍，手动账为 null */
    val srcTag: String?,
    /** 展示文案在数据层算好，避免每次滚入一行都在 UI 线程拼字符串/格式化金额 */
    val subtitle: String,
    val amountText: String,
    val isRefund: Boolean = false
)

sealed class BillListRow {
    data class DayHeader(
        val date: String,
        val title: String,
        val sumCents: Long,
        val billType: Int,
        val sumText: String
    ) : BillListRow()

    data class Item(
        val row: BillRowUi,
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
        /** 已按排序模式补好日期（按金额平铺时） */
        val displaySubtitle: String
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
    bill.source == Bill.SOURCE_A11Y -> context.getString(R.string.auto_source_a11y)
    else -> null
}

fun toRowUi(context: Context, bill: Bill): BillRowUi {
    val note = bill.note?.trim() ?: ""
    val srcTag = srcTagOf(context, bill)
    val isRefund = bill.kind == Bill.KIND_REFUND
    val parts = buildList {
        if (note.isNotEmpty()) add(note)
        if (srcTag != null) add(srcTag)
        if (isRefund) add("退款")
    }
    val subtitle = parts.joinToString(" · ")
    val amountText = if (isRefund) {
        "+" + MoneyUtil.format(bill.amount)
    } else {
        MoneyUtil.formatWithSign(bill.amount, bill.type)
    }
    return BillRowUi(
        id = bill.id,
        type = bill.type,
        category = bill.category ?: "",
        note = note,
        amountCents = bill.amount,
        date = bill.date ?: "",
        icon = Category.iconOf(bill.type, bill.category),
        srcTag = srcTag,
        subtitle = subtitle,
        amountText = amountText,
        isRefund = isRefund
    )
}

/** 按金额平铺时没有日期头，把日期补进副标题 */
private fun flatSubtitle(row: BillRowUi): String = when {
    row.date.isEmpty() -> row.subtitle
    row.subtitle.isEmpty() -> row.date
    else -> row.date + " · " + row.subtitle
}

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
            val row = toRowUi(context, bill)
            BillListRow.Item(
                row = row,
                firstInGroup = index == 0,
                lastInGroup = index == bills.lastIndex,
                displaySubtitle = flatSubtitle(row)
            )
        }
    }
    val rows = mutableListOf<BillListRow>()
    val grouped = LinkedHashMap<String, MutableList<Bill>>()
    for (bill in bills) {
        val key = bill.date ?: ""
        grouped.getOrPut(key) { mutableListOf() }.add(bill)
    }
    for ((day, dayBills) in grouped) {
        val sum = daySumOf(dayBills)
        val billType = dayBills.first().type
        val prefix = if (billType == Bill.TYPE_EXPENSE) "支出 " else "收入 "
        rows.add(
            BillListRow.DayHeader(
                date = day,
                title = DateFormat.day(context, day),
                sumCents = sum,
                billType = billType,
                sumText = prefix + MoneyUtil.format(sum)
            )
        )
        dayBills.forEachIndexed { index, bill ->
            val row = toRowUi(context, bill)
            rows.add(
                BillListRow.Item(
                    row = row,
                    firstInGroup = index == 0,
                    lastInGroup = index == dayBills.lastIndex,
                    displaySubtitle = row.subtitle
                )
            )
        }
    }
    return rows
}

/**
 * 账单列表的分类图标缓存。
 *
 * 图标是 512×512 的水彩位图，账单页一屏十几行；LazyColumn 回收 item 时
 * 如果每行都重新 decode，会在滑动时反复分配 1MB 左右的 Bitmap，造成掉帧。
 * 这里按资源 id 缓存，并降采样到 192px（实际显示 28dp，足够清晰）。
 */
private const val BILL_ICON_PX = 192

private object BillIconCache {
    private val cache = object : LruCache<Int, ImageBitmap>(24) {}

    fun get(context: Context, res: Int): ImageBitmap {
        cache.get(res)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, res, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= BILL_ICON_PX) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeResource(context.resources, res, opts)
            ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val bitmap = if (decoded.width > BILL_ICON_PX) {
            Bitmap.createScaledBitmap(decoded, BILL_ICON_PX, BILL_ICON_PX, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        return bitmap.asImageBitmap().also { cache.put(res, it) }
    }
}

@Composable
private fun BillIcon(res: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val image = remember(res) { BillIconCache.get(context.applicationContext, res) }
    Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier
    )
}

@Composable
fun BillList(
    rows: List<BillListRow>,
    onBillClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(top = 4.dp, bottom = 104.dp)
    ) {
        items(
            items = rows,
            key = { row ->
                when (row) {
                    is BillListRow.DayHeader -> "day:" + row.date
                    is BillListRow.Item -> row.row.id
                }
            },
            contentType = { row ->
                if (row is BillListRow.DayHeader) 0 else 1
            }
        ) { row ->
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
            .padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = header.title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = header.sumText,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 按日白卡里的单行账单：
 * 组内首尾行带 20dp 圆角，中间行平接，组内发丝线缩进到文字起点，
 * 同时保留标准点击涟漪反馈与高可读语义金额色。
 */
@Composable
private fun BillRowItem(item: BillListRow.Item, onBillClick: (Long) -> Unit) {
    val row = item.row
    val hairline = LedgerColors.hairline()
    val cardShape = RoundedCornerShape(
        topStart = if (item.firstInGroup) 20.dp else 0.dp,
        topEnd = if (item.firstInGroup) 20.dp else 0.dp,
        bottomStart = if (item.lastInGroup) 20.dp else 0.dp,
        bottomEnd = if (item.lastInGroup) 20.dp else 0.dp
    )
    val amountColor = when {
        row.isRefund -> LedgerColors.incomeInk()
        row.type == Bill.TYPE_EXPENSE -> LedgerColors.expenseInk()
        else -> LedgerColors.incomeInk()
    }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 0.5.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = if (item.lastInGroup) 4.dp else 0.dp)
            .clip(cardShape)
            .clickable { onBillClick(row.id) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .drawBehind {
                    if (!item.lastInGroup) {
                        val stroke = 0.6.dp.toPx()
                        val y = size.height - stroke / 2f
                        drawLine(
                            color = hairline,
                            start = Offset(66.dp.toPx(), y),
                            end = Offset(size.width - 14.dp.toPx(), y),
                            strokeWidth = stroke
                        )
                    }
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                BillIcon(row.icon, Modifier.size(28.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.category,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.displaySubtitle.isNotEmpty()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = item.displaySubtitle,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = row.amountText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR_NUMS),
                color = amountColor
            )
        }
    }
}

/** 列表空态：小满睡觉 + 一句话 */
@Composable
fun BillEmptyState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 36.dp),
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
        Spacer(Modifier.height(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
