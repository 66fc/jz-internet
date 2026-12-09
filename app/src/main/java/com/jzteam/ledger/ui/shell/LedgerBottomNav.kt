package com.jzteam.ledger.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R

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
 * v2.2：从贴底的整条栏改成悬浮胶囊 —— 左右留 12dp、底部留 10dp，
 * 当前 tab 用短下划线标记；中间的「记一笔」仍是全局入口。
 */
@Composable
fun LedgerBottomNav(
    selected: LedgerTab,
    onSelect: (LedgerTab) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 12.dp,
        modifier = modifier
            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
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
            // 正中常驻「记一笔」，四个页面一致
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .size(54.dp)
                    .clickable { onAddClick() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "＋",
                        fontSize = 24.sp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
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
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clickable { onClick() }
    ) {
        Image(
            painter = painterResource(tab.icon),
            contentDescription = tab.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(23.dp)
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = tab.title,
            fontSize = 9.5.sp,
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
                .width(13.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
        )
    }
}
