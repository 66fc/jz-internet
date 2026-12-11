package com.jzteam.ledger.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R
import com.jzteam.ledger.gamify.GamifyEngine
import com.jzteam.ledger.ui.mood.MascotPose
import com.jzteam.ledger.ui.mood.Mood
import com.jzteam.ledger.ui.mood.MoodEngine
import com.jzteam.ledger.ui.mood.TimeSlot
import com.jzteam.ledger.ui.mood.WeatherKind
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.LocalSpacing
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

data class BillRow(
    val category: String,
    val merchant: String,
    val source: String,
    val amountCents: Long,
    /** 分类图标资源 id（水彩贴纸风位图），与记账页、统计页同一套 */
    val icon: Int,
    val id: Long = 0L,
    val isRefund: Boolean = false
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
    val nextStageCount: Long = -1L,
    /** 已获得的徽章 code，按达成时间倒序；成长阶段（stage_n）也算在内 */
    val badgeCodes: List<String> = emptyList()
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

/** 首页大金额：千分位；其它页面仍用 [formatYuan] 保持原格式 */
private fun formatYuanGrouped(cents: Long): String {
    val sign = if (cents < 0) "-" else ""
    val value = abs(cents)
    val yuan = String.format(Locale.CHINA, "%,d", value / 100)
    return sign + "¥" + yuan + "." + (value % 100).toString().padStart(2, '0')
}

/** 场景图比例 3:2；场景里所有叠层都按这个比例取分数定位 */
private const val SCENE_ASPECT = 1.5f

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

/** 场景里的小满用透明底抠图，站在账本上 */
private fun mascotCutRes(pose: MascotPose): Int = when (pose) {
    MascotPose.HAPPY -> R.drawable.mascot_happy_cut
    MascotPose.REMIND -> R.drawable.mascot_remind_cut
    MascotPose.SLEEP -> R.drawable.mascot_sleep_cut
    MascotPose.CHEER -> R.drawable.mascot_cheer_cut
}

/** 成长阶段 = 窗台盆栽：芽 / 叶 / 花 / 果 */
private fun plantRes(stage: Int): Int = when (stage.coerceIn(1, 4)) {
    1 -> R.drawable.plant_1
    2 -> R.drawable.plant_2
    3 -> R.drawable.plant_3
    else -> R.drawable.plant_4
}

/** 预算 = 桌上茶杯的水位：空杯 / 少 / 半 / 满 / 溢出；没设预算就是空杯 */
private fun cupRes(budgetCents: Long, ratio: Double): Int = when {
    budgetCents <= 0L -> R.drawable.cup_1
    ratio > 1.0 -> R.drawable.cup_5
    ratio >= 0.75 -> R.drawable.cup_4
    ratio >= 0.45 -> R.drawable.cup_3
    ratio > 0.0 -> R.drawable.cup_2
    else -> R.drawable.cup_1
}

private fun budgetTag(state: HomeUiState): String = when {
    state.budgetCents <= 0L -> "设个预算 ›"
    state.budgetRatio > 1.0 -> "超支 " + formatYuan(state.expenseCents - state.budgetCents)
    else -> "预算 " + (state.budgetRatio * 100).toInt().coerceAtLeast(0) + "%"
}

private fun plantTag(state: HomeUiState): String =
    "连续 " + state.streakDays + " 天 · 第 " + state.stage + " 阶段"

/** 徽章贴纸上的图形，与旧页面的 emoji 图标语言保持一致 */
internal fun badgeEmoji(code: String): String = when (code) {
    GamifyEngine.BADGE_FIRST_BILL -> "🧾"
    GamifyEngine.BADGE_STREAK_7 -> "📅"
    GamifyEngine.BADGE_STREAK_30 -> "🌙"
    GamifyEngine.BADGE_STREAK_100 -> "💯"
    GamifyEngine.BADGE_BUDGET_KEPT -> "🎯"
    GamifyEngine.BADGE_CATEGORY_MASTER -> "🗂"
    GamifyEngine.BADGE_FIRST_SCREENSHOT -> "📸"
    GamifyEngine.BADGE_EARLY_BIRD -> "🌅"
    GamifyEngine.BADGE_NIGHT_OWL -> "🦉"
    GamifyEngine.BADGE_FIRST_INCOME -> "💰"
    GamifyEngine.BADGE_FIRST_IMPORT -> "📥"
    GamifyEngine.BADGE_CHALLENGE_FIRST -> "🏅"
    else -> "🏅"
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    onMonthClick: () -> Unit = {},
    onCityClick: () -> Unit = {},
    onMascotClick: () -> Unit = {},
    onChallengeClick: () -> Unit = {},
    onBudgetClick: () -> Unit = {},
    onBadgeClick: () -> Unit = {},
    onBillClick: (Long) -> Unit = {},
    onSeeAllClick: () -> Unit = {},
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
            Spacer(Modifier.height(14.dp))
            GreetingRow(state, mood, onMonthClick)
            Spacer(Modifier.height(spacing.card))
            SceneHero(
                state = state,
                mood = mood,
                onCityClick = onCityClick,
                onMascotClick = onMascotClick,
                onBudgetClick = onBudgetClick,
                onChallengeClick = onChallengeClick,
                onBadgeClick = onBadgeClick
            )
            Spacer(Modifier.height(16.dp))
            if (state.bills.isEmpty()) {
                EmptyBills()
            } else {
                DayHeader(state, onSeeAllClick)
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = LedgerColors.cardBorder(),
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        state.bills.forEachIndexed { index, row ->
                            BillRowItem(row, onBillClick)
                            if (index != state.bills.lastIndex) {
                                Divider(
                                    modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                                    thickness = 0.6.dp,
                                    color = LedgerColors.hairline()
                                )
                            }
                        }
                    }
                }
            }
            // 给底部导航留出空间，避免最后一条被压住
            Spacer(Modifier.height(104.dp))
        }
        state.celebration?.let { celebration ->
            CelebrationOverlay(celebration, onDismissCelebration)
        }
    }
}

@Composable
private fun GreetingRow(state: HomeUiState, mood: Mood, onMonthClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val greeting = MoodEngine.greeting(mood.timeSlot)
        Text(
            text = if (state.userName.isBlank()) greeting else greeting + "，" + state.userName,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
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
                text = state.monthLabel + " ▾",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * 情境头图：三个模块直接画进场景里，首页不再堆卡片。
 *
 * - 预算 = 桌上茶杯的水位（空 / 少 / 半 / 满 / 溢出）
 * - 成长 = 窗台盆栽（芽 / 叶 / 花 / 果）
 * - 小满站在账本上说话，气泡就在它头顶
 * - 挑战便利贴贴在右下角，徽章贴纸贴在桌布左下角
 *
 * 点击行为沿用原来的入口：茶杯进预算设置，盆栽与小满进小满互动，
 * 便利贴开挑战弹层，徽章开徽章墙。
 */
@Composable
private fun SceneHero(
    state: HomeUiState,
    mood: Mood,
    onCityClick: () -> Unit,
    onMascotClick: () -> Unit,
    onBudgetClick: () -> Unit,
    onChallengeClick: () -> Unit,
    onBadgeClick: () -> Unit
) {
    val dark = LedgerColors.isDarkTheme()
    // 深色模式不另出图：同一套图压暗，避免两套资源
    val dim = if (dark) {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
    } else {
        null
    }
    val pillBorder = BorderStroke(
        width = 0.6.dp,
        color = if (dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.65f)
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().aspectRatio(SCENE_ASPECT)
            ) {
                val boxW = maxWidth
                val boxH = maxHeight

                Image(
                    painter = painterResource(heroRes(mood)),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    colorFilter = dim
                )

                // 顶部与底部极轻暗角：让角落胶囊更清晰，同时柔和衔接下方白卡
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.18f))
                            )
                        )
                )

                // 盆栽在窗台上，离镜头远，先画；茶杯在桌上，后画压住它
                SceneSprite(
                    res = plantRes(state.stage),
                    label = "小满成长",
                    boxW = boxW,
                    boxH = boxH,
                    widthFraction = 0.12f,
                    centerX = 0.70f,
                    baseY = 0.72f,
                    colorFilter = dim,
                    onClick = onMascotClick
                )

                SceneSprite(
                    res = cupRes(state.budgetCents, state.budgetRatio),
                    label = "本月预算",
                    boxW = boxW,
                    boxH = boxH,
                    widthFraction = 0.135f,
                    centerX = 0.66f,
                    baseY = 0.83f,
                    colorFilter = dim,
                    onClick = onBudgetClick
                )

                SceneSprite(
                    res = mascotCutRes(state.mascotPose),
                    label = "小满",
                    boxW = boxW,
                    boxH = boxH,
                    widthFraction = 0.17f,
                    centerX = 0.26f,
                    baseY = 0.74f,
                    colorFilter = dim,
                    onClick = onMascotClick
                )

                // 小满头顶气泡：开启「小满的话」或点小满互动时柔和浮现
                if (state.mascotLine.isNotBlank()) {
                    SceneBubble(
                        text = state.mascotLine,
                        boxW = boxW,
                        boxH = boxH,
                        leftFraction = 0.045f,
                        topFraction = 0.21f,
                        widthFraction = 0.56f,
                        tailFraction = 0.34f,
                        onClick = onMascotClick
                    )
                }

                // 连续天数：从场景里收回到左上角，避免和茶杯、小挑战标签打架
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                    border = pillBorder,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onMascotClick() }
                ) {
                    Text(
                        text = plantTag(state),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.5.dp)
                    )
                }

                // 城市入口：天气是手动选的，点这里去换城市
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    border = pillBorder,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onCityClick() }
                ) {
                    Text(
                        text = if (state.cityLabel.isBlank()) "选择城市" else state.cityLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.5.dp)
                    )
                }
            }

            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Text(
                    text = "本月支出",
                    fontSize = 11.sp,
                    letterSpacing = 1.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                AmountText(state.expenseCents)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    SummaryCell("收入", formatYuanGrouped(state.incomeCents), LedgerColors.incomeInk())
                    SummaryCell(
                        "结余",
                        formatYuanGrouped(state.balanceCents),
                        MaterialTheme.colorScheme.onSurface
                    )
                }
                if (state.budgetCents > 0L) {
                    Spacer(Modifier.height(10.dp))
                    MiniBudgetStrip(
                        ratio = state.budgetRatio.toFloat().coerceAtLeast(0f),
                        over = state.budgetRatio > 1.0
                    )
                }
            }

            Divider(
                thickness = 0.6.dp,
                color = LedgerColors.hairline()
            )
            HeroStatusRail(
                state = state,
                onBudgetClick = onBudgetClick,
                onChallengeClick = onChallengeClick,
                onBadgeClick = onBadgeClick
            )
        }
    }
}

/** 首页头图卡内的迷你预算水彩进度条 */
@Composable
private fun MiniBudgetStrip(ratio: Float, over: Boolean) {
    val barColor = if (over) LedgerColors.expenseInk() else MaterialTheme.colorScheme.primary
    val animated by animateFloatAsState(
        targetValue = ratio.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 450)
    )
    Canvas(modifier = Modifier.fillMaxWidth().height(4.dp)) {
        val r = size.height / 2f
        drawRoundRect(
            color = barColor.copy(alpha = 0.14f),
            cornerRadius = CornerRadius(r, r)
        )
        if (animated > 0.01f) {
            val w = (size.width * animated).coerceAtLeast(size.height)
            drawRoundRect(
                color = barColor.copy(alpha = 0.85f),
                size = Size(w, size.height),
                cornerRadius = CornerRadius(r, r)
            )
        }
    }
}

/**
 * 首页大金额：衬线数字 + 缩小的小数和货币符号。
 * 不使用全局 TextAppearance，避免影响记一笔、统计页的金额排版。
 */
@Composable
private fun AmountText(cents: Long) {
    val sign = if (cents < 0) "-" else ""
    val value = abs(cents)
    val yuan = String.format(Locale.CHINA, "%,d", value / 100)
    val fen = (value % 100).toString().padStart(2, '0')
    Text(
        text = buildAnnotatedString {
            withStyle(
                SpanStyle(
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Serif
                )
            ) {
                append(sign)
                append("¥")
            }
            withStyle(
                SpanStyle(
                    fontSize = 39.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                    letterSpacing = (-0.5).sp
                )
            ) {
                append(yuan)
            }
            withStyle(
                SpanStyle(
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Serif
                )
            ) {
                append(".")
                append(fen)
            }
        },
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = TABULAR_NUMS),
        lineHeight = 44.sp,
        maxLines = 1
    )
}

/** 头图底部三段状态栏：预算 / 小挑战 / 徽章，替代原来压在图片上的三个胶囊 */
@Composable
private fun HeroStatusRail(
    state: HomeUiState,
    onBudgetClick: () -> Unit,
    onChallengeClick: () -> Unit,
    onBadgeClick: () -> Unit
) {
    val badgeCount = state.badgeCodes.count { !it.startsWith("stage_") }
    val railBg = LedgerColors.railBg()
    val budgetColor = if (state.budgetCents > 0L && state.budgetRatio > 1.0) {
        LedgerColors.expenseInk()
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(railBg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeroRailItem(
            icon = R.drawable.ic_rail_budget,
            label = "预算",
            value = budgetTag(state),
            valueColor = budgetColor,
            modifier = Modifier.weight(1f),
            onClick = onBudgetClick
        )
        RailDivider()
        HeroRailItem(
            icon = R.drawable.ic_rail_challenge,
            label = "小挑战",
            value = state.challenges.firstOrNull()?.title ?: "去立一个",
            valueColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            onClick = onChallengeClick
        )
        RailDivider()
        HeroRailItem(
            icon = R.drawable.ic_rail_badge,
            label = "徽章",
            value = badgeCount.toString() + " 枚",
            valueColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            onClick = onBadgeClick
        )
    }
}

@Composable
private fun HeroRailItem(
    icon: Int,
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RailDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    )
}

@Composable
private fun SummaryCell(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = label,
            fontSize = 10.5.sp,
            letterSpacing = 0.6.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
            color = valueColor
        )
    }
}

/**
 * 场景里的一个物件：按宽度分数取尺寸，底边对齐 baseY、水平居中于 centerX。
 * 点按区域比图大一圈，小物件也点得中。
 */
@Composable
private fun SceneSprite(
    res: Int,
    label: String,
    boxW: Dp,
    boxH: Dp,
    widthFraction: Float,
    centerX: Float,
    baseY: Float,
    colorFilter: ColorFilter?,
    onClick: () -> Unit
) {
    val painter = painterResource(res)
    val intrinsic = painter.intrinsicSize
    val aspect = if (intrinsic.width > 0f) intrinsic.height / intrinsic.width else 1f
    val width = boxW * widthFraction
    val height = width * aspect
    val hitW = width + 18.dp
    val hitH = height + 18.dp
    Box(
        modifier = Modifier
            .offset(x = boxW * centerX - hitW / 2, y = boxH * baseY - hitH)
            .size(width = hitW, height = hitH)
            .clickable { onClick() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Image(
            painter = painter,
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(width).height(height),
            colorFilter = colorFilter
        )
    }
}

/** 场景里的小标签：半透明胶囊，跟在物件旁边把数字说清楚 */
@Composable
private fun SceneTag(
    text: String,
    boxW: Dp,
    boxH: Dp,
    centerX: Float,
    topY: Float,
    maxWidthFraction: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .offset(x = boxW * centerX - boxW * maxWidthFraction / 2, y = boxH * topY)
            .width(boxW * maxWidthFraction),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
            modifier = Modifier.clickable { onClick() }
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}

/** 小满的话：头顶的气泡，尾巴指向小满 */
@Composable
private fun SceneBubble(
    text: String,
    boxW: Dp,
    boxH: Dp,
    leftFraction: Float,
    topFraction: Float,
    widthFraction: Float,
    tailFraction: Float,
    onClick: () -> Unit
) {
    val bubbleColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
    Box(
        modifier = Modifier
            .offset(x = boxW * leftFraction, y = boxH * topFraction)
            .width(boxW * widthFraction)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = boxW * widthFraction * tailFraction, y = 4.dp)
                .size(10.dp)
                .rotate(45f)
                .background(bubbleColor)
        )
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = bubbleColor,
            border = LedgerColors.cardBorder(),
            shadowElevation = 3.dp,
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable { onClick() }
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

/** 徽章贴纸：最多贴三枚，多了给个 +N */
@Composable
private fun SceneBadges(
    codes: List<String>,
    boxW: Dp,
    boxH: Dp,
    onClick: () -> Unit
) {
    val earned = codes.filterNot { it.startsWith("stage_") }
    Box(
        modifier = Modifier
            .offset(x = boxW * 0.03f, y = boxH * 0.855f)
            .clickable { onClick() }
    ) {
        if (earned.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
            ) {
                Text(
                    text = "🏅 还没有徽章",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                earned.take(3).forEach { code ->
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFFF3D6)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = badgeEmoji(code), fontSize = 13.sp)
                    }
                }
                if (earned.size > 3) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
                    ) {
                        Text(
                            text = "+" + (earned.size - 3),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 挑战便利贴：钉在场景右下角，写着当前挑战与进度 */
@Composable
private fun SceneNote(
    challenges: List<ChallengeUi>,
    boxW: Dp,
    boxH: Dp,
    onClick: () -> Unit
) {
    val first = challenges.firstOrNull()
    // 便利贴是纸，深色下换一套暗纸色，不然会亮得刺眼
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val paper = if (dark) Color(0xFF3B3324) else Color(0xFFFFF6DC)
    val titleInk = if (dark) Color(0xFFC9B88E) else Color(0xFF9A7B3F)
    val ink = if (dark) Color(0xFFEDE3CC) else Color(0xFF4A3F33)
    val subInk = if (dark) Color(0xFFB9AC93) else Color(0xFF8A7B66)
    val track = if (dark) Color(0xFF54493A) else Color(0xFFEADFC4)
    val pin = if (dark) Color(0xFFB5452F) else Color(0xFFD4503C)
    Box(
        modifier = Modifier
            .offset(x = boxW * 0.715f, y = boxH * 0.66f)
            .width(boxW * 0.265f)
            .rotate(-3f)
            .clip(RoundedCornerShape(6.dp))
            .background(paper)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 7.dp)
    ) {
        Column {
            Text(text = "小挑战", fontSize = 9.sp, color = titleInk)
            Spacer(Modifier.height(2.dp))
            if (first == null) {
                Text(text = "去立一个", fontSize = 11.sp, color = ink)
            } else {
                Text(
                    text = first.title,
                    fontSize = 11.sp,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(track)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(first.ratio)
                            .height(4.dp)
                            .background(if (first.done) LedgerColors.Leaf else LedgerColors.Clay)
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = challengeValue(first, first.progress) + " / " +
                        challengeValue(first, first.target) + " " + first.unit,
                    fontSize = 9.sp,
                    color = subInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        // 图钉
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-3).dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(pin)
        )
    }
}

/** 分类周限额的进度以「分」存，展示时换算成元 */
private fun challengeValue(row: ChallengeUi, value: Long): String {
    return if (row.unit == "元") (value / 100).toString() else value.toString()
}

@Composable
private fun DayHeader(state: HomeUiState, onSeeAllClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 2.dp, top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = state.dayLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.6.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "支出 " + formatYuan(state.dayTotalCents),
                fontSize = 11.5.sp,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = "全部账单 ›",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable { onSeeAllClick() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun BillRowItem(row: BillRow, onBillClick: (Long) -> Unit) {
    val subText = buildString {
        if (row.merchant.isNotBlank()) {
            append(row.merchant)
            append(" · ")
        }
        append(row.source)
        if (row.isRefund) {
            append(" · 退款")
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clickable(enabled = row.id > 0L) { onBillClick(row.id) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                modifier = Modifier.size(29.dp)
            )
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
            Spacer(Modifier.height(1.dp))
            Text(
                text = subText,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (row.isRefund) "+" + formatYuan(row.amountCents) else formatYuan(-row.amountCents),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR_NUMS),
            color = if (row.isRefund) LedgerColors.incomeInk() else LedgerColors.expenseInk()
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
