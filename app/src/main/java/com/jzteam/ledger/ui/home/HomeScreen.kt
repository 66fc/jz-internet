package com.jzteam.ledger.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R
import com.jzteam.ledger.ui.mood.BehaviorMood
import com.jzteam.ledger.ui.mood.MascotPose
import com.jzteam.ledger.ui.mood.Mood
import com.jzteam.ledger.ui.mood.MoodEngine
import com.jzteam.ledger.ui.mood.TimeSlot
import com.jzteam.ledger.ui.mood.WeatherKind
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.LocalSpacing
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

data class BillRow(
    val category: String,
    val merchant: String,
    val source: String,
    val amountCents: Long,
    val icon: String
)

/**
 * 首页数据模型。
 *
 * 阶段 1 用假数据把版式与情境逻辑跑通；阶段 2 起由 [HomeRepository] 用真实数据填充。
 * 新增字段都带默认值，样板 Activity 不改也能继续编译。
 */
data class HomeUiState(
    val userName: String,
    val monthLabel: String,
    val expenseCents: Long,
    val incomeCents: Long,
    val budgetCents: Long,
    val streakDays: Int,
    val stage: Int,
    val mascotPose: MascotPose,
    val mascotLine: String,
    val hour: Int,
    val weather: WeatherKind,
    val dayLabel: String,
    val dayTotalCents: Long,
    val bills: List<BillRow>,
    val challenges: List<ChallengeUi> = emptyList(),
    val celebration: CelebrationUi? = null,
    val cityLabel: String = "",
    val billCount: Long = 0L,
    val nextStageCount: Long = -1L
) {
    /** 预算使用率；预算为 0 时按 0 处理，避免除零 */
    val budgetRatio: Double
        get() = if (budgetCents <= 0L) 0.0 else expenseCents.toDouble() / budgetCents.toDouble()

    val balanceCents: Long get() = incomeCents - expenseCents
}

private fun formatYuan(cents: Long): String {
    val sign = if (cents < 0) "-" else ""
    val value = abs(cents)
    return sign + "¥" + (value / 100) + "." + (value % 100).toString().padStart(2, '0')
}

/**
 * 头图选择：超支强制下雨（行为优先），其次才是真实天气与时段。
 * P0 只有晨/昏/夜/雨四张，白天暂用晨图，P1 补齐后再细分。
 */
private fun heroRes(mood: Mood): Int = when {
    mood.effectiveWeather == WeatherKind.RAIN -> R.drawable.hero_rain
    mood.timeSlot == TimeSlot.NIGHT -> R.drawable.hero_night
    mood.timeSlot == TimeSlot.DUSK -> R.drawable.hero_dusk
    else -> R.drawable.hero_morning
}

private fun mascotRes(pose: MascotPose): Int = when (pose) {
    MascotPose.HAPPY -> R.drawable.mascot_happy
    MascotPose.REMIND -> R.drawable.mascot_remind
    MascotPose.SLEEP -> R.drawable.mascot_sleep
    MascotPose.CHEER -> R.drawable.mascot_cheer
}

private fun stageRes(stage: Int): Int = when (stage.coerceIn(1, 4)) {
    1 -> R.drawable.stage_1_sprout
    2 -> R.drawable.stage_2_leaf
    3 -> R.drawable.stage_3_flower
    else -> R.drawable.stage_4_fruit
}

private fun stageName(stage: Int): String = when (stage.coerceIn(1, 4)) {
    1 -> "萌芽"
    2 -> "长叶"
    3 -> "开花"
    else -> "结果"
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    onAddClick: () -> Unit = {},
    onCityClick: () -> Unit = {},
    onMascotClick: () -> Unit = {},
    onNavClick: (Int) -> Unit = {},
    onChallengeClick: () -> Unit = {},
    onDismissCelebration: () -> Unit = {}
) {
    val spacing = LocalSpacing.current
    val mood = MoodEngine.of(state.hour, state.weather, state.budgetRatio, state.streakDays)

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.page)
        ) {
            Spacer(Modifier.height(12.dp))
            GreetingRow(state, mood)
            Spacer(Modifier.height(spacing.card))
            HeroCard(state, mood, onCityClick)
            Spacer(Modifier.height(spacing.card))
            MascotBubble(state, onMascotClick)
            Spacer(Modifier.height(spacing.card))
            BudgetCard(state)
            Spacer(Modifier.height(spacing.card))
            StreakCard(state)
            Spacer(Modifier.height(spacing.card))
            ChallengeCard(state.challenges, onChallengeClick)
            Spacer(Modifier.height(16.dp))
            if (state.bills.isEmpty()) {
                EmptyBills()
            } else {
                DayHeader(state)
                state.bills.forEach { BillRowItem(it) }
            }
            // 给底部导航留出空间，避免最后一条被压住
            Spacer(Modifier.height(96.dp))
        }
        BottomNav(
            modifier = Modifier.align(Alignment.BottomCenter),
            onAddClick = onAddClick,
            onNavClick = onNavClick
        )
        state.celebration?.let { celebration ->
            CelebrationOverlay(celebration, onDismissCelebration)
        }
    }
}

@Composable
private fun GreetingRow(state: HomeUiState, mood: Mood) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val greeting = MoodEngine.greeting(mood.timeSlot)
        Text(
            text = if (state.userName.isBlank()) greeting else greeting + "，" + state.userName,
            style = MaterialTheme.typography.titleLarge
        )
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 2.dp
        ) {
            Text(
                text = state.monthLabel + " ▾",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun HeroCard(state: HomeUiState, mood: Mood, onCityClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box {
                Image(
                    painter = painterResource(heroRes(mood)),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    // 深色模式不另出图：同一张图压暗，避免两套资源
                    colorFilter = if (dark) {
                        ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
                    } else {
                        null
                    }
                )
                // 城市入口：天气是手动选的，点这里去换城市
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clickable { onCityClick() }
                ) {
                    Text(
                        text = if (state.cityLabel.isBlank()) "选择城市" else "📍 " + state.cityLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Text(
                    text = "本月支出",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatYuan(state.expenseCents),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    SummaryCell("收入", formatYuan(state.incomeCents), LedgerColors.Leaf)
                    SummaryCell("结余", formatYuan(state.balanceCents), MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun SummaryCell(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = valueColor)
    }
}

/**
 * 小满冒泡：关掉开关或今天已经说完两句时整块隐藏。
 * 连点 5 次触发彩蛋（叶子抖动 + 一句话）。
 */
@Composable
private fun MascotBubble(state: HomeUiState, onMascotClick: () -> Unit) {
    if (state.mascotLine.isBlank()) {
        return
    }
    var taps by remember { mutableStateOf(0) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .clickable {
                    taps += 1
                    if (taps >= 5) {
                        taps = 0
                        onMascotClick()
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(mascotRes(state.mascotPose)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .rotate(if (taps > 0) taps * 4f else 0f)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = state.mascotLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BudgetCard(state: HomeUiState) {
    val ratio = state.budgetRatio
    val over = ratio > 1.0
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BudgetCup(
                ratio = ratio.toFloat(),
                over = over,
                modifier = Modifier.size(width = 64.dp, height = 72.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.budgetCents > 0) {
                        "本月预算 " + formatYuan(state.budgetCents)
                    } else {
                        "还没设预算"
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        state.budgetCents <= 0L -> "在「我的」里设一个吧"
                        over -> "已超支 " + formatYuan(state.expenseCents - state.budgetCents)
                        else -> "还剩 " + formatYuan(state.budgetCents - state.expenseCents)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = (ratio * 100).toInt().toString() + "%",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * 预算水杯：水位 = 已用比例，超支时水从杯口溢出。
 * 水位用 400ms 缓动，遵守动效 token。
 */
@Composable
private fun BudgetCup(ratio: Float, over: Boolean, modifier: Modifier = Modifier) {
    val level by animateFloatAsState(
        targetValue = ratio.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 400)
    )
    val water = if (over) LedgerColors.Clay else LedgerColors.Sky
    val wall = MaterialTheme.colorScheme.outline

    Canvas(modifier = modifier) {
        val cupWidth = size.width * 0.7f
        val cupHeight = size.height * 0.72f
        val left = (size.width - cupWidth) / 2f
        val top = size.height - cupHeight
        val radius = CornerRadius(12f, 12f)

        val waterTop = top + cupHeight * (1f - level)
        drawRoundRect(
            color = water.copy(alpha = 0.85f),
            topLeft = Offset(left, waterTop),
            size = Size(cupWidth, cupHeight - (waterTop - top)),
            cornerRadius = radius
        )
        drawRoundRect(
            color = wall,
            topLeft = Offset(left, top),
            size = Size(cupWidth, cupHeight),
            cornerRadius = radius,
            style = Stroke(width = 3f)
        )
        if (over) {
            // 溢出：杯口两侧各挂两滴水
            val dropY = top - 6f
            drawCircle(color = water, radius = 4f, center = Offset(left - 4f, dropY))
            drawCircle(color = water, radius = 3f, center = Offset(left + cupWidth + 4f, dropY + 6f))
            drawCircle(color = water, radius = 2.5f, center = Offset(left + cupWidth / 2f, dropY - 4f))
        }
    }
}

@Composable
private fun StreakCard(state: HomeUiState) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(stageRes(state.stage)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "连续记账 " + state.streakDays + " 天",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "小满 · " + stageName(state.stage) + stageHint(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "第 " + state.stage + " 阶段",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** 距离下一阶段还差多少笔；已满级不显示 */
private fun stageHint(state: HomeUiState): String {
    if (state.nextStageCount <= 0L) {
        return ""
    }
    val remain = (state.nextStageCount - state.billCount).coerceAtLeast(0L)
    return "，再记 " + remain + " 笔长大"

}

@Composable
private fun ChallengeCard(challenges: List<ChallengeUi>, onChallengeClick: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "小挑战", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = if (challenges.isEmpty()) "立一个 ›" else "管理 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onChallengeClick() }
                )
            }
            if (challenges.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "给自己立个小目标，比如「每天记 3 笔」",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                challenges.take(2).forEach { row ->
                    Spacer(Modifier.height(10.dp))
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = row.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = challengeValue(row, row.progress) + " / " +
                                    challengeValue(row, row.target) + " " + row.unit,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(row.ratio)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (row.done) LedgerColors.Leaf else MaterialTheme.colorScheme.primary
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 分类周限额的进度以「分」存，展示时换算成元 */
private fun challengeValue(row: ChallengeUi, value: Long): String {
    return if (row.unit == "元") (value / 100).toString() else value.toString()
}

@Composable
private fun DayHeader(state: HomeUiState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = state.dayLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "支出 " + formatYuan(state.dayTotalCents),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BillRowItem(row: BillRow) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = LocalSpacing.current.item),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(text = row.icon, fontSize = 19.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = row.category, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = if (row.merchant.isBlank()) row.source else row.merchant + " · " + row.source,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = formatYuan(-row.amountCents),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun EmptyBills() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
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
            text = "还没有账单，小满等你记第一笔～",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BottomNav(
    modifier: Modifier = Modifier,
    onAddClick: () -> Unit,
    onNavClick: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 10.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavItem("🏠", "首页", true) {}
            NavItem("📊", "统计", false) { onNavClick(1) }
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { onAddClick() },
                contentAlignment = Alignment.Center
            ) {
                Text(text = "＋", fontSize = 24.sp, color = MaterialTheme.colorScheme.onPrimary)
            }
            NavItem("📒", "账单", false) { onNavClick(2) }
            NavItem("🙂", "我的", false) { onNavClick(3) }
        }
    }
}

@Composable
private fun NavItem(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(text = icon, fontSize = 18.sp)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 成长庆祝动效：小满跳一下 + 飘叶 + 一句话。
 *
 * 动效遵守全局 token：入场 400ms 缩放，叶子匀速飘落、不闪烁；
 * 4.2 秒后自动收起，点一下也可以立刻关掉。
 */
@Composable
private fun CelebrationOverlay(celebration: CelebrationUi, onDismiss: () -> Unit) {
    LaunchedEffect(celebration) {
        delay(4200)
        onDismiss()
    }
    val transition = rememberInfiniteTransition()
    val fall by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 4200, easing = LinearEasing))
    )
    val pop by animateFloatAsState(targetValue = 1f, animationSpec = tween(durationMillis = 400))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val leafCount = 12
            for (i in 0 until leafCount) {
                val phase = (fall + i * 0.083f) % 1f
                val x = size.width * ((i * 0.137f + 0.05f) % 1f) + sin(phase * 6.28f + i) * 18f
                val y = size.height * phase
                rotate(degrees = phase * 360f + i * 30f, pivot = Offset(x, y)) {
                    drawOval(
                        color = LedgerColors.Leaf.copy(alpha = 0.85f),
                        topLeft = Offset(x - 9f, y - 5f),
                        size = Size(18f, 10f)
                    )
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp,
            modifier = Modifier.padding(32.dp).fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.mascot_cheer),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(120.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color.White)
                        .scale(pop)
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "小满长到「" + celebration.stageName + "」啦",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = celebration.line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (celebration.badges.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "新徽章：" + celebration.badges.joinToString("、"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "轻点任意处收起",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
