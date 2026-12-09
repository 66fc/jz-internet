package com.jzteam.ledger.ui.profile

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jzteam.ledger.R
import com.jzteam.ledger.ui.theme.LedgerColors
import com.jzteam.ledger.util.MoneyUtil

/**
 * 「我的」页。
 *
 * 版式沿用旧 page_profile.xml 的分组与顺序（金库 / 更多 / 支持），
 * 用户否决过的「我的→小满二级页」「月报+预算卡重排」都不在这里出现。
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
            .padding(start = 16.dp, end = 16.dp, bottom = 96.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        MemberCard(state)
        Spacer(Modifier.height(16.dp))

        GroupTitle(R.string.profile_group_vault)
        GroupCard {
            ProfileRow(R.string.account_budget_entry, state.budgetLabel, onBudgetClick)
            ProfileRow(R.string.profile_category_manage, state.categoryLabel, onCategoryClick)
            ProfileRow(R.string.profile_cloud_sync, state.cloudState, onSyncClick)
            ProfileRow(R.string.profile_phone, null, onBindPhoneClick)
            ProfileRow(R.string.profile_change_password, null, onChangePasswordClick)
            ProfileRow(R.string.profile_import, null, onImportClick)
            ProfileRow(R.string.profile_export, null, onExportClick)
            ProfileRow(
                R.string.profile_notify,
                stringRes(
                    if (state.notifyOn) R.string.profile_notify_on else R.string.profile_notify_off
                ),
                onNotifyClick
            )
            ProfileRow(R.string.auto_accounting_title, state.autoState, onAutoClick)
            ProfileRowText("天气城市", state.cityLabel, onCityClick)
            ProfileToggleRow(
                title = "小满的话",
                valueText = if (state.mascotTalkOn) "开" else "关",
                checked = state.mascotTalkOn,
                onCheckedChange = onMascotToggle
            )
            ProfileRow(R.string.profile_reminder, state.reminderLabel, onReminderClick)
            ProfileToggleRow(
                title = androidx.compose.ui.res.stringResource(R.string.profile_monthly_job),
                valueText = null,
                checked = state.monthlyJobOn,
                onCheckedChange = onMonthlyJobToggle
            )
        }

        Spacer(Modifier.height(16.dp))
        GroupTitle(R.string.profile_group_more)
        GroupCard {
            ProfileRow(
                R.string.profile_about,
                androidx.compose.ui.res.stringResource(R.string.profile_version, state.versionName),
                onAboutClick
            )
            ProfileRow(R.string.profile_privacy, null, onPrivacyClick)
            ProfileRow(R.string.profile_clear_data, null, onClearClick)
            ProfileRow(R.string.account_logout, null, onLogoutClick, danger = true)
        }

        Spacer(Modifier.height(16.dp))
        GroupTitle(R.string.profile_group_support)
        GroupCard {
            ProfileRow(
                R.string.profile_tip,
                androidx.compose.ui.res.stringResource(R.string.profile_tip_action),
                onTipClick
            )
        }
        Spacer(Modifier.height(96.dp))
    }
}

/** 会员卡：头像 + 用户名 + 本月收支三格 */
@Composable
private fun MemberCard(state: ProfileUiState) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.avatarChar,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.userName.ifEmpty { "未登录" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = androidx.compose.ui.res.stringResource(R.string.profile_member_line),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    label = androidx.compose.ui.res.stringResource(R.string.label_expense_month),
                    value = MoneyUtil.format(state.monthExpenseCents),
                    color = LedgerColors.Clay,
                    modifier = Modifier.weight(1f)
                )
                StatTile(
                    label = androidx.compose.ui.res.stringResource(R.string.label_income),
                    value = MoneyUtil.format(state.monthIncomeCents),
                    color = LedgerColors.Leaf,
                    modifier = Modifier.weight(1f)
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

@Composable
private fun StatTile(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
            color = color
        )
    }
}

@Composable
private fun GroupTitle(titleRes: Int) {
    Text(
        text = androidx.compose.ui.res.stringResource(titleRes),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) { content() }
    }
}

@Composable
private fun ProfileRow(titleRes: Int, value: String?, onClick: () -> Unit, danger: Boolean = false) =
    ProfileRow(
        androidx.compose.ui.res.stringResource(titleRes),
        value,
        onClick,
        danger
    )

/** 标题直接给字面量：天气城市 / 小满的话这两行在旧 XML 里也是硬编码，没有资源 id */
@Composable
private fun ProfileRowText(title: String, value: String?, onClick: () -> Unit) =
    ProfileRow(title, value, onClick, false)

@Composable
private fun ProfileRow(title: String, value: String?, onClick: () -> Unit, danger: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (danger) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!value.isNullOrEmpty()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 带开关的行：点开关改状态，其余区域不响应（避免误触） */
@Composable
private fun ProfileToggleRow(
    title: String,
    valueText: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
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
