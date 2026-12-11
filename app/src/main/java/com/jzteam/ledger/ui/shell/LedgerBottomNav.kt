package com.jzteam.ledger.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R
import com.jzteam.ledger.ui.theme.LedgerColors

/** 底部导航的四个 tab，顺序与 LedgerTab 一致 */
enum class LedgerTab(val title: String, val icon: Int) {
    HOME("首页", R.drawable.ic_piggy_bank),
    STATS("统计", R.drawable.ic_nav_stats_medal),
    BILLS("账单", R.drawable.lux_nav_list),
    PROFILE("我的", R.drawable.ic_nav_profile_medal)
}

/**
 * 四个页面共用的底部导航。
 *
 * 悬浮水彩胶囊：统一细描边 + 轻阴影；中间「记一笔」用矢量圆头十字与渐变光晕，
 * 未选中 tab 略降透明度，选中态配水彩淡底与短下划线。
 */
@Composable
fun LedgerBottomNav(
    selected: LedgerTab,
    onSelect: (LedgerTab) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = LedgerColors.isDarkTheme()
    val fabTop = if (dark) Color(0xFF8CC4E3) else LedgerColors.Sky
    val fabBottom = if (dark) Color(0xFF5A9BC3) else LedgerColors.SkyDeep
    val plusColor = MaterialTheme.colorScheme.onPrimary

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 10.dp,
        modifier = modifier
            .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavCell(LedgerTab.HOME, selected, Modifier.weight(1f)) { onSelect(LedgerTab.HOME) }
            NavCell(LedgerTab.STATS, selected, Modifier.weight(1f)) { onSelect(LedgerTab.STATS) }
            // 正中常驻「记一笔」，矢量圆头十字避免系统字体基线偏移
            Surface(
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .clickable { onAddClick() }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(fabTop, fabBottom))),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(20.dp)) {
                        val stroke = 2.6.dp.toPx()
                        val midX = size.width / 2f
                        val midY = size.height / 2f
                        drawLine(
                            color = plusColor,
                            start = Offset(2.dp.toPx(), midY),
                            end = Offset(size.width - 2.dp.toPx(), midY),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = plusColor,
                            start = Offset(midX, 2.dp.toPx()),
                            end = Offset(midX, size.height - 2.dp.toPx()),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
            NavCell(LedgerTab.BILLS, selected, Modifier.weight(1f)) { onSelect(LedgerTab.BILLS) }
            NavCell(LedgerTab.PROFILE, selected, Modifier.weight(1f)) { onSelect(LedgerTab.PROFILE) }
        }
    }
}

@Composable
private fun NavCell(
    tab: LedgerTab,
    selected: LedgerTab,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val active = tab == selected
    val iconAlpha by animateFloatAsState(
        targetValue = if (active) 1f else 0.62f,
        animationSpec = tween(durationMillis = 180)
    )
    val iconScale by animateFloatAsState(
        targetValue = if (active) 1.06f else 1f,
        animationSpec = tween(durationMillis = 180)
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(
                    if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    else Color.Transparent
                ),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(tab.icon),
                contentDescription = tab.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(22.dp)
                    .scale(iconScale)
                    .alpha(iconAlpha)
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = tab.title,
            fontSize = 10.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        // 无论选中与否都占 4dp，切换 tab 时文字不会上下跳
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .width(14.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
        )
    }
}
