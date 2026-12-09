package com.jzteam.ledger.ui.shell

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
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
 * 中间的「记一笔」不属于任何 tab：统计页/我的页里它没有归属，
 * 而且会压住排行金额，所以只在首页显示。
 */
@Composable
fun LedgerBottomNav(
    selected: LedgerTab,
    showAdd: Boolean,
    onSelect: (LedgerTab) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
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
            NavCell(LedgerTab.HOME, selected) { onSelect(LedgerTab.HOME) }
            NavCell(LedgerTab.STATS, selected) { onSelect(LedgerTab.STATS) }
            // 占位：让「记一笔」永远在正中，隐藏时也占住位置，tab 不会左右跳
            Box(modifier = Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                if (showAdd) {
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
                }
            }
            NavCell(LedgerTab.BILLS, selected) { onSelect(LedgerTab.BILLS) }
            NavCell(LedgerTab.PROFILE, selected) { onSelect(LedgerTab.PROFILE) }
        }
    }
}

@Composable
private fun NavCell(tab: LedgerTab, selected: LedgerTab, onClick: () -> Unit) {
    val active = tab == selected
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }
    ) {
        Image(
            painter = painterResource(tab.icon),
            contentDescription = tab.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(26.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = tab.title,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
