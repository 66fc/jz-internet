package com.jzteam.ledger.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 水彩版设计规范（唯一色源）。
 *
 * XML 侧继续读 res/values 下的同名色值，两边必须保持一致；
 * 改色只改这里和 colors.xml，不要在页面里写死颜色。
 */
object LedgerColors {
    /** 天空蓝：主色，按钮与强调 */
    val Sky = Color(0xFF8CC4E3)
    val SkyDeep = Color(0xFF5FA3CC)

    /** 叶绿：收入与正向（装饰/图标用） */
    val Leaf = Color(0xFF8FCB8E)

    /** 收入金额文字：比 Leaf 更深，保证浅色纸底上的高可读性 */
    val IncomeText = Color(0xFF3D8B5B)
    val IncomeTextDark = Color(0xFF93C99A)

    /** 暖阳黄：预算与提醒 */
    val Sun = Color(0xFFF6C56B)

    /** 陶土红：支出与超支（装饰/图标用） */
    val Clay = Color(0xFFE88B6F)

    /** 支出金额文字：比 Clay 更深，保证浅色纸底上的可读性 */
    val ExpenseText = Color(0xFFC9563F)
    val ExpenseTextDark = Color(0xFFEE9A80)

    /** 统一金额语义色：自动区分深浅主题 */
    @Composable
    fun expenseInk(): Color = if (isDarkTheme()) ExpenseTextDark else ExpenseText

    @Composable
    fun incomeInk(): Color = if (isDarkTheme()) IncomeTextDark else IncomeText

    /** 统一纸片卡片细描边：让白卡与暖米纸底、深色夜底有清晰而不生硬的层次 */
    @Composable
    fun cardBorder(): BorderStroke = BorderStroke(
        width = 0.8.dp,
        color = if (isDarkTheme()) Color(0xFF334355) else Color(0xFFECE3D2)
    )

    /** 统一卡内发丝分隔线 */
    @Composable
    fun hairline(): Color = if (isDarkTheme()) Color(0xFF324052) else Color(0xFFF0E8DA)

    /** 卡片浅底槽（如首页底部状态轨） */
    @Composable
    fun railBg(): Color = if (isDarkTheme()) Color(0xFF202B38) else Color(0xFFFBF5E9)

    @Composable
    fun isDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
}

private val LightScheme = lightColorScheme(
    primary = LedgerColors.SkyDeep,
    onPrimary = Color.White,
    secondary = LedgerColors.Leaf,
    onSecondary = Color.White,
    tertiary = LedgerColors.Sun,
    onTertiary = Color(0xFF4A4038),
    background = Color(0xFFFCF8EF),
    onBackground = Color(0xFF4A4038),
    surface = Color.White,
    onSurface = Color(0xFF4A4038),
    surfaceVariant = Color(0xFFF4EEE0),
    onSurfaceVariant = Color(0xFF8C8075),
    outline = Color(0xFFEDE4D3),
    error = LedgerColors.Clay,
    onError = Color.White
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF7FB8DC),
    onPrimary = Color(0xFF10202C),
    secondary = Color(0xFF93C99A),
    onSecondary = Color(0xFF12210F),
    tertiary = Color(0xFFF2C879),
    onTertiary = Color(0xFF2A2008),
    background = Color(0xFF1B2430),
    onBackground = Color(0xFFEDE6DA),
    surface = Color(0xFF253140),
    onSurface = Color(0xFFEDE6DA),
    surfaceVariant = Color(0xFF2E3A4A),
    onSurfaceVariant = Color(0xFF9DA8B4),
    outline = Color(0xFF313E4E),
    error = Color(0xFFEE9A80),
    onError = Color(0xFF2A120C)
)

/** 间距 token：页面左右 16、卡片之间 12、列表项上下 10 */
@Immutable
data class LedgerSpacing(
    val page: Dp = 16.dp,
    val card: Dp = 12.dp,
    val item: Dp = 10.dp
)

val LocalSpacing = staticCompositionLocalOf { LedgerSpacing() }

/** 圆角：卡片 22、大卡 26、小元素 14 */
val LedgerShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp)
)

/** 等宽数字特性：账单金额、统计占比纵向对齐不晃眼 */
const val TABULAR_NUMS = "tnum"

/**
 * 字体层级：标题不加粗，靠字号与留白区分；
 * 金额用半粗，弱化金融感。
 */
val LedgerTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
)

@Composable
fun LedgerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalSpacing provides LedgerSpacing()) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = LedgerTypography,
            shapes = LedgerShapes,
            content = content
        )
    }
}
