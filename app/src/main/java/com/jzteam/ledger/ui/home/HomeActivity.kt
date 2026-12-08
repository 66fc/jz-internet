package com.jzteam.ledger.ui.home

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.jzteam.ledger.AddBillActivity
import com.jzteam.ledger.db.Bill
import com.jzteam.ledger.gamify.GamifyEngine
import com.jzteam.ledger.sync.SyncManager
import com.jzteam.ledger.ui.city.CityPickerActivity
import com.jzteam.ledger.ui.mood.MascotBrain
import com.jzteam.ledger.ui.theme.LedgerTheme
import com.jzteam.ledger.util.Category
import com.jzteam.ledger.util.DateUtil
import com.jzteam.ledger.util.Prefs
import java.util.concurrent.Executors

/**
 * 水彩版首页（真实数据）。
 *
 * 样板 Activity 只用来验收版式；这里读的是真账单、真预算、真打卡、真天气。
 * 数据在子线程加载，回到前台（记完一笔返回）会自动刷新。
 */
class HomeActivity : ComponentActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private var state by mutableStateOf<HomeUiState?>(null)
    private var showChallengeDialog by mutableStateOf(false)
    private var showBudgetDialog by mutableStateOf(false)
    private var showBadgeDialog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LedgerTheme(darkTheme = isSystemInDarkTheme()) {
                val current = state
                if (current == null) {
                    LoadingHome()
                } else {
                    HomeScreen(
                        state = current,
                        onAddClick = { startActivity(Intent(this, AddBillActivity::class.java)) },
                        onCityClick = { startActivity(Intent(this, CityPickerActivity::class.java)) },
                        onMascotClick = { say(MascotBrain.easterEgg(System.currentTimeMillis()).text) },
                        // 其余 Tab 还在旧版 XML 里，先回主界面，阶段 2 后续把主界面也换成 Compose
                        onNavClick = { finish() },
                        onChallengeClick = { showChallengeDialog = true },
                        onBudgetClick = { showBudgetDialog = true },
                        onBadgeClick = { showBadgeDialog = true },
                        onDismissCelebration = { state = current.copy(celebration = null) }
                    )
                    if (showChallengeDialog) {
                        ChallengeDialog(
                            challenges = current.challenges,
                            onDismiss = { showChallengeDialog = false },
                            onCreate = { code, title, target -> createChallenge(code, title, target) },
                            onGiveUp = { uuid -> giveUp(uuid) }
                        )
                    }
                    if (showBudgetDialog) {
                        BudgetDialog(
                            currentCents = current.budgetCents,
                            onDismiss = { showBudgetDialog = false },
                            onSave = { cents -> saveBudget(cents) }
                        )
                    }
                    if (showBadgeDialog) {
                        BadgeDialog(
                            earnedCodes = current.badgeCodes,
                            onDismiss = { showBadgeDialog = false }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun reload() {
        io.execute {
            val loaded = HomeRepository(applicationContext).load()
            runOnUiThread { state = loaded }
        }
    }

    private fun say(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun createChallenge(code: String, title: String, target: Long) {
        io.execute {
            GamifyEngine.createChallenge(applicationContext, code, title, target)
            SyncManager.get(applicationContext).requestSync()
            val loaded = HomeRepository(applicationContext).load()
            runOnUiThread {
                state = loaded
                say("挑战立好了，一起加油～")
            }
        }
    }

    private fun giveUp(uuid: String) {
        io.execute {
            GamifyEngine.giveUpChallenge(applicationContext, uuid)
            SyncManager.get(applicationContext).requestSync()
            val loaded = HomeRepository(applicationContext).load()
            runOnUiThread { state = loaded }
        }
    }

    /** 预算跟着 Prefs 走，云同步会把这一项一起推上去 */
    private fun saveBudget(cents: Long) {
        io.execute {
            Prefs(applicationContext).setBudget(DateUtil.currentMonth(), cents)
            SyncManager.get(applicationContext).requestSync()
            val loaded = HomeRepository(applicationContext).load()
            runOnUiThread {
                state = loaded
                say(if (cents > 0L) "预算设好了，茶杯满上～" else "预算已清空")
            }
        }
    }
}

@Composable
private fun LoadingHome() {
    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "小满正在翻账本…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 挑战弹层：新建（三种类型、预设目标）+ 管理（放弃） */
@Composable
private fun ChallengeDialog(
    challenges: List<ChallengeUi>,
    onDismiss: () -> Unit,
    onCreate: (String, String, Long) -> Unit,
    onGiveUp: (String) -> Unit
) {
    val types = listOf(
        GamifyEngine.CHALLENGE_DAILY_COUNT,
        GamifyEngine.CHALLENGE_STREAK_DAYS,
        GamifyEngine.CHALLENGE_CATEGORY_WEEK
    )
    val targets = listOf(
        listOf(3L, 5L, 10L),
        listOf(3L, 7L, 14L),
        listOf(100L, 300L, 500L)
    )
    val categories = remember { Category.namesOf(Bill.TYPE_EXPENSE).take(8).toList() }
    var typeIndex by remember { mutableStateOf(0) }
    var targetIndex by remember { mutableStateOf(0) }
    var categoryIndex by remember { mutableStateOf(0) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(text = "小挑战", style = MaterialTheme.typography.titleLarge)
                if (challenges.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    challenges.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = row.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "放弃",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.clickable { onGiveUp(row.uuid) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "新建一个",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                ChipRow(
                    labels = types.map { GamifyEngine.challengeName(it) },
                    selected = typeIndex,
                    onSelect = {
                        typeIndex = it
                        targetIndex = 0
                    }
                )
                if (types[typeIndex] == GamifyEngine.CHALLENGE_CATEGORY_WEEK && categories.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    ChipRow(labels = categories, selected = categoryIndex, onSelect = { categoryIndex = it })
                }
                Spacer(Modifier.height(8.dp))
                ChipRow(
                    labels = targets[typeIndex].map { it.toString() + GamifyEngine.challengeUnit(types[typeIndex]) },
                    selected = targetIndex,
                    onSelect = { targetIndex = it }
                )

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { onDismiss() }
                    )
                    Spacer(Modifier.height(0.dp))
                    Text(
                        text = "　立下",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            val code = types[typeIndex]
                            val raw = targets[typeIndex][targetIndex]
                            val target = if (code == GamifyEngine.CHALLENGE_CATEGORY_WEEK) raw * 100L else raw
                            val title = when (code) {
                                GamifyEngine.CHALLENGE_DAILY_COUNT -> "每天记 " + raw + " 笔"
                                GamifyEngine.CHALLENGE_STREAK_DAYS -> "连续记账 " + raw + " 天"
                                // 分类周限额：标题只存分类名，进度计算靠它匹配账单
                                else -> categories.getOrNull(categoryIndex) ?: "其他"
                            }
                            onCreate(code, title, target)
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (index == selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier.clickable { onSelect(index) }
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (index == selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** 预算弹层：点场景里的茶杯进来改本月预算 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BudgetDialog(
    currentCents: Long,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    var text by remember {
        mutableStateOf(if (currentCents > 0L) (currentCents / 100).toString() else "")
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(text = "本月预算", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "桌上那只茶杯的水位就是这个月的额度",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { input -> text = input.filter { it.isDigit() || it == '.' } },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { onDismiss() }
                    )
                    Text(
                        text = "　保存",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            val yuan = text.toDoubleOrNull() ?: 0.0
                            onSave((yuan * 100).toLong())
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

/** 徽章墙：点场景里的贴纸进来，12 枚徽章的达成情况 */
@Composable
private fun BadgeDialog(
    earnedCodes: List<String>,
    onDismiss: () -> Unit
) {
    val all = remember { GamifyEngine.allBadges() }
    val earnedCount = all.count { earnedCodes.contains(it.code) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(text = "徽章", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "已达成 " + earnedCount + " / " + all.size,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                // 列表自己滚，标题和按钮留在外面
                Column(
                    modifier = Modifier
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    all.forEach { info ->
                        val has = earnedCodes.contains(info.code)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = badgeEmoji(info.code), fontSize = 18.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = info.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (has) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Text(
                                    text = info.desc,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (has) "已达成" else "未达成",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (has) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "知道了",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onDismiss() }
                    )
                }
            }
        }
    }
}
