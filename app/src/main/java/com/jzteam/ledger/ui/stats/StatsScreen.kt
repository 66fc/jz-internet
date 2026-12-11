package com.jzteam.ledger.ui.stats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
import com.jzteam.ledger.util.MoneyUtil

/**
 * 统计页（水彩版）。
 *
 * 图表全部用 Canvas 画成水彩笔触——圆头描边、竖向渐变、外圈晕染；
 * 所有卡片统一纸片细描边与轻阴影，金额使用等宽数字对齐。
 */
@Composable
fun StatsScreen(
    state: StatsUiState,
    onTypeChange: (Int) -> Unit,
    onBudgetClick: () -> Unit,
    onCategoryClick: (String) -> Unit,
    onMonthClick: () -> Unit,
    onRunService: () -> Unit,
    serviceRunning: Boolean,
    modifier: Modifier = Modifier
) {
    val dark = LedgerColors.isDarkTheme()
    val ramp = if (state.isExpense) expenseRamp(dark) else incomeRamp(dark)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        StatsHeader(
            monthLabel = state.monthLabel,
            isExpense = state.isExpense,
            onTypeChange = onTypeChange,
            onMonthClick = onMonthClick
        )
        Spacer(Modifier.height(12.dp))
        BudgetCard(state = state, onClick = onBudgetClick)
        Spacer(Modifier.height(12.dp))
        RingCard(state = state, ramp = ramp)
        Spacer(Modifier.height(12.dp))
        RankCard(state = state, ramp = ramp, onCategoryClick = onCategoryClick)
        Spacer(Modifier.height(12.dp))
        TrendCard(state = state, dark = dark)
        Spacer(Modifier.height(12.dp))
        ServiceCard(state = state, onRun = onRunService, running = serviceRunning)
        Spacer(Modifier.height(104.dp))
    }
}

/** 支出分类配色：五支水彩颜料（天蓝 / 陶土 / 叶绿 / 姜黄 / 藕紫） */
private fun expenseRamp(dark: Boolean): List<Color> = if (dark) {
    listOf(
        Color(0xFF8CC4E3), Color(0xFFE8A177), Color(0xFF8FCB8E),
        Color(0xFFF6C56B), Color(0xFFB7A6D9)
    )
} else {
    listOf(
        Color(0xFF5B93BC), Color(0xFFD98E5F), Color(0xFF6E9E6B),
        Color(0xFFD9AE4E), Color(0xFF9B86BE)
    )
}

/** 收入分类配色：同一套颜料，叶绿打头（收入的本色） */
private fun incomeRamp(dark: Boolean): List<Color> = if (dark) {
    listOf(
        Color(0xFF8FCB8E), Color(0xFF8CC4E3), Color(0xFFF6C56B),
        Color(0xFFE8A177), Color(0xFFB7A6D9)
    )
} else {
    listOf(
        Color(0xFF4E9C6B), Color(0xFF5B93BC), Color(0xFFD9AE4E),
        Color(0xFFD98E5F), Color(0xFF9B86BE)
    )
}

@Composable
private fun StatsHeader(
    monthLabel: String,
    isExpense: Boolean,
    onTypeChange: (Int) -> Unit,
    onMonthClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "统计",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.width(10.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surface,
                border = LedgerColors.cardBorder(),
                shadowElevation = 1.dp,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onMonthClick() }
            ) {
                Text(
                    text = monthLabel + " ▾",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(3.dp)
        ) {
            DimensionPill("支出", isExpense) { onTypeChange(Bill.TYPE_EXPENSE) }
            DimensionPill("收入", !isExpense) { onTypeChange(Bill.TYPE_INCOME) }
        }
    }
}

@Composable
private fun DimensionPill(label: String, selected: Boolean, onClick: () -> Unit) {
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

/** 预算微卡：与首页茶杯同一个数据源，点它改预算 */
@Composable
private fun BudgetCard(state: StatsUiState, onClick: () -> Unit) {
    val budget = state.budgetCents
    val spent = state.monthExpenseCents
    val over = budget > 0L && spent > budget
    val pct = if (budget <= 0L) 0 else (spent * 100L / budget).coerceIn(0L, 999L).toInt()
    val accent = if (over) LedgerColors.expenseInk() else MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "本月预算",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (budget <= 0L) {
                            "未设置，点击此处快速设定"
                        } else {
                            val remain = budget - spent
                            (if (over) "超支 " else "剩余 ") +
                                MoneyUtil.format(kotlin.math.abs(remain)) +
                                " / " + MoneyUtil.format(budget)
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = TABULAR_NUMS
                        ),
                        color = if (over) LedgerColors.expenseInk() else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (budget <= 0L) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        accent
                    }
                ) {
                    Text(
                        text = if (budget <= 0L) "设 置" else "$pct%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = TABULAR_NUMS
                        ),
                        color = if (budget <= 0L) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
            if (budget > 0L) {
                Spacer(Modifier.height(11.dp))
                WashBar(
                    ratio = (spent.toFloat() / budget.toFloat()).coerceAtLeast(0f),
                    color = accent
                )
            }
        }
    }
}

/** 水彩笔触条：圆头 + 竖向渐变，底槽用极淡的同色 */
@Composable
private fun WashBar(ratio: Float, color: Color, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(
        targetValue = ratio.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 500)
    )
    Canvas(modifier = modifier.fillMaxWidth().height(9.dp)) {
        val radius = size.height / 2f
        drawRoundRect(
            color = color.copy(alpha = 0.14f),
            cornerRadius = CornerRadius(radius, radius)
        )
        if (animated > 0.01f) {
            val width = (size.width * animated).coerceAtLeast(size.height)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.72f))
                ),
                size = Size(width, size.height),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

/** 分类占比环 + 右侧图例 */
@Composable
private fun RingCard(state: StatsUiState, ramp: List<Color>) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (state.categories.isEmpty()) {
            Text(
                text = if (state.isExpense) "本月还没有支出" else "本月还没有收入",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp)
            )
            return@Surface
        }
        val positiveValues = state.categories.map { it.amountCents.coerceAtLeast(0L) }
        val positiveTotal = positiveValues.sum()
        val totalText = MoneyUtil.format(state.totalCents)
        val centerAmountSize = when {
            totalText.length <= 8 -> 16.sp
            totalText.length <= 10 -> 13.5.sp
            else -> 11.5.sp
        }
        val centerColor = if (state.isExpense) LedgerColors.expenseInk() else LedgerColors.incomeInk()

        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(134.dp), contentAlignment = Alignment.Center) {
                WatercolorRing(
                    values = positiveValues.map { it.toFloat() },
                    colors = state.categories.indices.map { ramp[it % ramp.size] }
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {
                    Text(
                        text = if (state.isExpense) "总支出" else "总收入",
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = totalText,
                        fontSize = centerAmountSize,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                        color = centerColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                for (index in 0 until minOf(state.categories.size, 5)) {
                    val item = state.categories[index]
                    val pct = if (positiveTotal <= 0L) {
                        0
                    } else {
                        Math.round(item.amountCents.coerceAtLeast(0L) * 100.0 / positiveTotal).toInt()
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(ramp[index % ramp.size])
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.category,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = TABULAR_NUMS
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 水彩环：圆头描边 + 扇区之间留 2° 缝，外圈再叠一圈极淡的同色晕染。
 */
@Composable
private fun WatercolorRing(values: List<Float>, colors: List<Color>) {
    val safeValues = values.map { it.coerceAtLeast(0f) }
    val total = safeValues.sum()
    val sweep by animateFloatAsState(
        targetValue = if (total > 0f) 1f else 0f,
        animationSpec = tween(durationMillis = 500)
    )
    Canvas(modifier = Modifier.fillMaxWidth().height(134.dp)) {
        val stroke = 13.dp.toPx()
        val diameter = minOf(size.width, size.height) - stroke - 4.dp.toPx()
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        val arcSize = Size(diameter, diameter)
        drawArc(
            color = colors.firstOrNull()?.copy(alpha = 0.12f) ?: Color.Transparent,
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        if (total <= 0f) {
            return@Canvas
        }
        val gap = if (safeValues.count { it > 0f } > 1) 2.5f else 0f
        var start = -90f
        safeValues.forEachIndexed { index, value ->
            val portion = value / total * 360f * sweep
            if (portion > gap) {
                drawArc(
                    color = colors[index],
                    startAngle = start + gap / 2f,
                    sweepAngle = portion - gap,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = colors[index].copy(alpha = 0.14f),
                    startAngle = start + gap / 2f,
                    sweepAngle = portion - gap,
                    useCenter = false,
                    topLeft = Offset(topLeft.x - 3.dp.toPx(), topLeft.y - 3.dp.toPx()),
                    size = Size(arcSize.width + 6.dp.toPx(), arcSize.height + 6.dp.toPx()),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            start += portion
        }
    }
}

/** 分类排行：每行水彩图标 + 名称 + 金额·占比 + 水彩条，点行进分类账单 */
@Composable
private fun RankCard(
    state: StatsUiState,
    ramp: List<Color>,
    onCategoryClick: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "分类排行",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (state.categories.isNotEmpty()) {
                    Text(
                        text = "点分类查明细",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (state.categories.isEmpty()) {
                Text(
                    text = if (state.isExpense) "本月还没有支出" else "本月还没有收入",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }
            val positiveTotal = state.categories.sumOf { it.amountCents.coerceAtLeast(0L) }
            state.categories.forEachIndexed { index, item ->
                val safeAmt = item.amountCents.coerceAtLeast(0L)
                val pct = if (positiveTotal <= 0L) 0 else Math.round(safeAmt * 100.0 / positiveTotal).toInt()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onCategoryClick(item.category) }
                        .padding(horizontal = 4.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(item.icon),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.category,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = MoneyUtil.format(item.amountCents) + " · " + pct + "%",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        WashBar(
                            ratio = if (positiveTotal <= 0L) 0f else safeAmt.toFloat() / positiveTotal.toFloat(),
                            color = ramp[index % ramp.size]
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "›",
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
                if (index != state.categories.lastIndex) {
                    Divider(
                        modifier = Modifier.padding(start = 52.dp),
                        thickness = 0.6.dp,
                        color = LedgerColors.hairline()
                    )
                }
            }
        }
    }
}

/** 近 6 月趋势：水彩圆角柱，支出用暖陶土、收入用叶绿，当月高亮、往月变淡 */
@Composable
private fun TrendCard(state: StatsUiState, dark: Boolean) {
    val barColor = if (state.isExpense) {
        if (dark) Color(0xFFE8A177) else Color(0xFFD9845B)
    } else {
        if (dark) Color(0xFF8FCB8E) else Color(0xFF4E9C6B)
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "近 6 月" + (if (state.isExpense) "支出" else "收入"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            if (state.months.isEmpty()) {
                Text(
                    text = "还没有可以对比的月份",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }
            val max = state.months.maxOf { it.amountCents.coerceAtLeast(0L) }.coerceAtLeast(1L)
            Row(
                modifier = Modifier.fillMaxWidth().height(138.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                state.months.forEachIndexed { index, point ->
                    val isCurrent = index == state.months.lastIndex
                    val safeAmt = point.amountCents.coerceAtLeast(0L)
                    val ratio = safeAmt.toFloat() / max.toFloat()
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Text(
                            text = compactYuan(safeAmt),
                            fontSize = 10.5.sp,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                            color = if (isCurrent) barColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                        Spacer(Modifier.height(4.dp))
                        WashColumn(
                            ratio = ratio,
                            color = if (isCurrent) barColor else barColor.copy(alpha = 0.36f),
                            modifier = Modifier.height(88.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = point.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 柱顶简洁数字：万元以上简写 1.2w，避免折行挤压柱体 */
private fun compactYuan(cents: Long): String {
    val yuan = cents / 100L
    return when {
        yuan <= 0L -> ""
        yuan >= 10000L -> String.format(java.util.Locale.CHINA, "%.1fw", yuan / 10000.0)
        else -> yuan.toString()
    }
}

/** 单根水彩柱：竖向渐变 + 圆角；没数据的月份也留一条极淡的底座 */
@Composable
private fun WashColumn(ratio: Float, color: Color, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(
        targetValue = ratio.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 500)
    )
    Canvas(modifier = modifier.width(22.dp)) {
        val radius = 7.dp.toPx()
        if (animated <= 0f) {
            drawRoundRect(
                color = color.copy(alpha = 0.22f),
                topLeft = Offset(0f, size.height - 3.dp.toPx()),
                size = Size(size.width, 3.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
            return@Canvas
        }
        val height = (size.height * animated).coerceAtLeast(radius * 2f)
        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.62f)),
                startY = size.height - height,
                endY = size.height
            ),
            topLeft = Offset(0f, size.height - height),
            size = Size(size.width, height),
            cornerRadius = CornerRadius(radius, radius)
        )
    }
}

/** 后台统计服务卡：跑一次后台重算，并显示与上月的对比 */
@Composable
private fun ServiceCard(state: StatsUiState, onRun: () -> Unit, running: Boolean) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "后台统计",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = state.service?.let { "更新于 " + timeOf(it.updatedAt) } ?: "还没算过",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !running) { onRun() }
                ) {
                    Text(
                        text = if (running) "计算中…" else "立即重算",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            val service = state.service
            if (service == null) {
                Text(
                    text = "点「立即重算」，在后台算本月与上月的收支对比",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }
            Text(
                text = compareText(service),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = LedgerColors.railBg(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
                    CompareCell("本月支出", MoneyUtil.format(service.expenseCents), Modifier.weight(1f))
                    CompareCell("上月支出", MoneyUtil.format(service.prevExpenseCents), Modifier.weight(1f))
                    CompareCell("本月收入", MoneyUtil.format(service.incomeCents), Modifier.weight(1f))
                    CompareCell("上月收入", MoneyUtil.format(service.prevIncomeCents), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CompareCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(horizontal = 2.dp)) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 与上月支出的对比文案，口径与旧 StatsFragment 一致 */
private fun compareText(service: ServiceSnapshot): String {
    if (service.prevExpenseCents <= 0L) {
        return "上月无支出记录，暂无可比基数"
    }
    val pct = (service.expenseCents - service.prevExpenseCents).toDouble() /
        service.prevExpenseCents.toDouble() * 100.0
    if (kotlin.math.abs(pct) < 0.05) {
        return "与上月支出持平"
    }
    val value = String.format(java.util.Locale.CHINA, "%.1f%%", kotlin.math.abs(pct))
    return if (pct > 0) "较上月支出 ↑ $value" else "较上月支出 ↓ $value"
}

private fun timeOf(millis: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(millis))

/** 月份选择弹层：年份左右翻 + 12 个月宫格，选中态高亮 initialYm，当前日历月带轻描边 */
@Composable
fun MonthPickerDialog(
    initialYm: String,
    currentYm: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var year by remember {
        mutableStateOf(initialYm.take(4).toIntOrNull() ?: 2026)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = LedgerColors.cardBorder()
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(
                    text = "选择月份",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "‹",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { year -= 1 }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "$year 年",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "›",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { year += 1 }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                for (row in 0 until 4) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (col in 0 until 3) {
                            val m = row * 3 + col + 1
                            val ym = String.format(java.util.Locale.ROOT, "%04d-%02d", year, m)
                            val selected = ym == initialYm
                            val isToday = ym == currentYm
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = if (!selected && isToday) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onPick(ym) }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "$m 月",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (selected || isToday) FontWeight.Medium else FontWeight.Normal
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else if (isToday) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "回到本月",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.End)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onPick(currentYm) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** 统计页空态占位：数据还没加载出来时用 */
@Composable
fun StatsLoading(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 40.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "小满正在翻账本…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
