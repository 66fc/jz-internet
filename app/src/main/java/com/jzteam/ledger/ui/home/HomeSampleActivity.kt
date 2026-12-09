package com.jzteam.ledger.ui.home

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.jzteam.ledger.R
import com.jzteam.ledger.ui.mood.MascotPose
import com.jzteam.ledger.ui.mood.WeatherKind
import com.jzteam.ledger.ui.theme.LedgerTheme

/**
 * 新版首页样板入口（阶段 1 验收用）。
 *
 * 顶部多一条「样板预览」切换条，用来在同一台机器上快速看四种情境与深浅主题；
 * 阶段 2 接入真实数据后，这条预览条会移除。
 */
class HomeSampleActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var preset by remember { mutableStateOf(intent.getIntExtra(EXTRA_PRESET, 0)) }
            var dark by remember { mutableStateOf(intent.getBooleanExtra(EXTRA_DARK, false)) }

            LedgerTheme(darkTheme = dark) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    PreviewBar(
                        preset = preset,
                        dark = dark,
                        onPreset = { preset = it },
                        onToggleDark = { dark = !dark }
                    )
                    HomeScreen(state = sampleState(preset))
                }
            }
        }
    }

    companion object {
        const val EXTRA_PRESET = "preset"
        const val EXTRA_DARK = "dark"
    }
}

private val presetNames = listOf("默认", "超支", "夜晚", "新用户")

@Composable
private fun PreviewBar(
    preset: Int,
    dark: Boolean,
    onPreset: (Int) -> Unit,
    onToggleDark: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        presetNames.forEachIndexed { index, name ->
            PreviewChip(name, preset == index) { onPreset(index) }
        }
        PreviewChip(if (dark) "浅色" else "深色", false) { onToggleDark() }
    }
}

@Composable
private fun PreviewChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { onClick() }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

private fun sampleState(preset: Int): HomeUiState {
    val bills = listOf(
        BillRow("购物", "罗森便利店", "截图", 5880, R.drawable.lux_cat_shopping),
        BillRow("餐饮", "肯德基", "截图", 1880, R.drawable.lux_cat_food),
        BillRow("其他", "永旺超市", "截图", 7260, R.drawable.lux_cat_other)
    )
    return when (preset) {
        1 -> HomeUiState(
            userName = "genuis",
            monthLabel = "2026年12月",
            expenseCents = 112000,
            incomeCents = 50000,
            budgetCents = 100000,
            streakDays = 5,
            stage = 2,
            mascotPose = MascotPose.REMIND,
            mascotLine = "这个月有点热闹，我们看看还剩多少～",
            hour = 15,
            weather = WeatherKind.SUNNY,
            dayLabel = "12月07日",
            dayTotalCents = 32480,
            bills = bills
        )
        2 -> HomeUiState(
            userName = "genuis",
            monthLabel = "2026年12月",
            expenseCents = 35000,
            incomeCents = 50000,
            budgetCents = 100000,
            streakDays = 3,
            stage = 2,
            mascotPose = MascotPose.SLEEP,
            mascotLine = "夜深了，记完这笔就早点休息吧",
            hour = 22,
            weather = WeatherKind.SUNNY,
            dayLabel = "12月07日",
            dayTotalCents = 32480,
            bills = bills
        )
        3 -> HomeUiState(
            userName = "genuis",
            monthLabel = "2026年12月",
            expenseCents = 0,
            incomeCents = 0,
            budgetCents = 100000,
            streakDays = 0,
            stage = 1,
            mascotPose = MascotPose.SLEEP,
            mascotLine = "还没有账单，小满等你记第一笔～",
            hour = 10,
            weather = WeatherKind.SUNNY,
            dayLabel = "",
            dayTotalCents = 0,
            bills = emptyList()
        )
        else -> HomeUiState(
            userName = "genuis",
            monthLabel = "2026年12月",
            expenseCents = 80880,
            incomeCents = 50000,
            budgetCents = 100000,
            streakDays = 12,
            stage = 3,
            mascotPose = MascotPose.HAPPY,
            mascotLine = "这个月节奏很稳，继续保持～",
            hour = 9,
            weather = WeatherKind.SUNNY,
            dayLabel = "12月07日",
            dayTotalCents = 32480,
            bills = bills
        )
    }
}
