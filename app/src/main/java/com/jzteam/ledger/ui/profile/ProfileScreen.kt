package com.jzteam.ledger.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jzteam.ledger.R
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.ui.theme.TABULAR_NUMS
import com.jzteam.ledger.util.MoneyUtil

/**
 * 「我的」页。
 *
 * 将原来的超长列表拆成清晰分组（账本与数据 / 智能与陪伴 / 账号安全 / 更多 / 支持），
 * 统一纸片描边、发丝分隔线与轻量圆角徽章图标，去除底部重复留白。
 */
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onBudgetClick: () -> Unit,
    onCategoryClick: () -> Unit,
    onSyncClick: () -> Unit,
    onBindPhoneClick: () -> Unit,
    onChangePasswordClick: () -> Unit,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onNotifyClick: () -> Unit,
    onAutoClick: () -> Unit,
    onCityClick: () -> Unit,
    onMascotToggle: (Boolean) -> Unit,
    onReminderClick: () -> Unit,
    onMonthlyJobToggle: (Boolean) -> Unit,
    onAboutClick: () -> Unit,
    onPrivacyClick: () -> Unit,
    onClearClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onTipClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text(
            text = "我的",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(12.dp))
        MemberCard(state)

        Spacer(Modifier.height(18.dp))
        GroupTitleText("账本与数据")
        GroupCard {
            ProfileRow("🎯", R.string.account_budget_entry, state.budgetLabel, onBudgetClick)
            RowDivider()
            ProfileRow("🗂", R.string.profile_category_manage, state.categoryLabel, onCategoryClick)
            RowDivider()
            ProfileRow("☁", R.string.profile_cloud_sync, state.cloudState, onSyncClick)
            RowDivider()
            ProfileRow("📥", R.string.profile_import, null, onImportClick)
            RowDivider()
            ProfileRow("📤", R.string.profile_export, null, onExportClick)
        }

        Spacer(Modifier.height(16.dp))
        GroupTitleText("智能记账与陪伴")
        GroupCard {
            ProfileRow(
                "🔔",
                R.string.profile_notify,
                stringRes(
                    if (state.notifyOn) R.string.profile_notify_on else R.string.profile_notify_off
                ),
                onNotifyClick
            )
            RowDivider()
            ProfileRow("⚡", R.string.auto_accounting_title, state.autoState, onAutoClick)
            RowDivider()
            ProfileRowText("🌤", "天气城市", state.cityLabel, onCityClick)
            RowDivider()
            ProfileToggleRow(
                badge = "💬",
                title = "小满的话",
                valueText = if (state.mascotTalkOn) "开" else "关",
                checked = state.mascotTalkOn,
                onCheckedChange = onMascotToggle
            )
            RowDivider()
            ProfileRow("⏰", R.string.profile_reminder, state.reminderLabel, onReminderClick)
            RowDivider()
            ProfileToggleRow(
                badge = "📊",
                title = androidx.compose.ui.res.stringResource(R.string.profile_monthly_job),
                valueText = null,
                checked = state.monthlyJobOn,
                onCheckedChange = onMonthlyJobToggle
            )
        }

        Spacer(Modifier.height(16.dp))
        GroupTitleText("账号安全")
        GroupCard {
            ProfileRow("📱", R.string.profile_phone, null, onBindPhoneClick)
            RowDivider()
            ProfileRow("🔑", R.string.profile_change_password, null, onChangePasswordClick)
        }

        Spacer(Modifier.height(16.dp))
        GroupTitle(R.string.profile_group_more)
        GroupCard {
            ProfileRow(
                "ℹ",
                R.string.profile_about,
                androidx.compose.ui.res.stringResource(R.string.profile_version, state.versionName),
                onAboutClick
            )
            RowDivider()
            ProfileRow("🛡", R.string.profile_privacy, null, onPrivacyClick)
            RowDivider()
            ProfileRow("🧹", R.string.profile_clear_data, null, onClearClick)
            RowDivider()
            ProfileRow("↪", R.string.account_logout, null, onLogoutClick, danger = true)
        }

        Spacer(Modifier.height(16.dp))
        GroupTitle(R.string.profile_group_support)
        GroupCard {
            ProfileRow(
                "☕",
                R.string.profile_tip,
                androidx.compose.ui.res.stringResource(R.string.profile_tip_action),
                onTipClick
            )
        }
        Spacer(Modifier.height(104.dp))
    }
}

/** 会员卡：渐变水彩头像 + 用户名 + 内嵌暖纸三格收支 */
@Composable
private fun MemberCard(state: ProfileUiState) {
    val dark = LedgerColors.isDarkTheme()
    val avatarTop = if (dark) Color(0xFF8CC4E3) else LedgerColors.Sky
    val avatarBottom = if (dark) Color(0xFF5A9BC3) else LedgerColors.SkyDeep
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .background(Brush.verticalGradient(listOf(avatarTop, avatarBottom))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.avatarChar,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.userName.ifEmpty { "未登录" },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = androidx.compose.ui.res.stringResource(R.string.profile_member_line),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = LedgerColors.railBg(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(vertical = 11.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatTile(
                        label = androidx.compose.ui.res.stringResource(R.string.label_expense_month),
                        value = MoneyUtil.format(state.monthExpenseCents),
                        color = LedgerColors.expenseInk(),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .width(0.8.dp)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp)
                            .background(LedgerColors.hairline())
                    )
                    StatTile(
                        label = androidx.compose.ui.res.stringResource(R.string.label_income),
                        value = MoneyUtil.format(state.monthIncomeCents),
                        color = LedgerColors.incomeInk(),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .width(0.8.dp)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp)
                            .background(LedgerColors.hairline())
                    )
                    StatTile(
                        label = androidx.compose.ui.res.stringResource(R.string.label_balance),
                        value = MoneyUtil.format(state.balanceCents),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR_NUMS),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GroupTitle(titleRes: Int) =
    GroupTitleText(androidx.compose.ui.res.stringResource(titleRes))

@Composable
private fun GroupTitleText(title: String) {
    Text(
        text = title,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.6.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
    )
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = LedgerColors.cardBorder(),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 2.dp)) { content() }
    }
}

@Composable
private fun RowDivider() {
    Divider(
        modifier = Modifier.padding(start = 54.dp, end = 14.dp),
        thickness = 0.6.dp,
        color = LedgerColors.hairline()
    )
}

@Composable
private fun RowBadge(symbol: String, danger: Boolean = false) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (danger) {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = 14.sp,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ProfileRow(
    badge: String,
    titleRes: Int,
    value: String?,
    onClick: () -> Unit,
    danger: Boolean = false
) = ProfileRow(
    badge,
    androidx.compose.ui.res.stringResource(titleRes),
    value,
    onClick,
    danger
)

@Composable
private fun ProfileRowText(badge: String, title: String, value: String?, onClick: () -> Unit) =
    ProfileRow(badge, title, value, onClick, false)

@Composable
private fun ProfileRow(
    badge: String,
    title: String,
    value: String?,
    onClick: () -> Unit,
    danger: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            RowBadge(badge, danger)
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) {
                    LedgerColors.expenseInk()
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!value.isNullOrEmpty()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
    }
}

/** 带开关的行：点开关改状态，其余区域不响应（避免误触） */
@Composable
private fun ProfileToggleRow(
    badge: String,
    title: String,
    valueText: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            RowBadge(badge)
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!valueText.isNullOrEmpty()) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun stringRes(res: Int): String = androidx.compose.ui.res.stringResource(res)
