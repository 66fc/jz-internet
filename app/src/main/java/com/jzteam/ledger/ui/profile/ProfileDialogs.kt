package com.jzteam.ledger.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.jzteam.ledger.R

/** 表单字段名：Activity 用它把服务端报错映射回具体输入框 */
object Field {
    const val OLD = "old"
    const val NEW = "new"
    const val CONFIRM = "confirm"
    const val PHONE = "phone"
    const val PWD = "pwd"
}

/** 弹层通用骨架：标题 + 内容 + 底部两个文字按钮 */
@Composable
private fun SheetDialog(
    title: String,
    onDismiss: () -> Unit,
    primaryText: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean = true,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(12.dp))
                content()
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (secondaryText != null) {
                        Text(
                            text = secondaryText,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .then(
                                    Modifier.clickable {
                                        onSecondary?.invoke()
                                    }
                                )
                        )
                    }
                    Text(
                        text = primaryText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (primaryEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .then(
                                if (primaryEnabled) {
                                    Modifier.clickable { onPrimary() }
                                } else {
                                    androidx.compose.ui.Modifier
                                }
                            )
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PwdField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    error: String?
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    if (error != null) {
        Text(
            text = error,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlainField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    error: String?
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        modifier = Modifier.fillMaxWidth()
    )
    if (error != null) {
        Text(
            text = error,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp)
        )
    }
}

/**
 * 修改密码。
 *
 * 服务端改密成功后会作废该账号所有设备的令牌，只补发一枚给当前设备，
 * 所以提交方必须把本地 token 换成返回的新值——否则下一次同步就是 401。
 */
@Composable
fun ChangePasswordDialog(
    submitting: Boolean,
    errors: Map<String, String>,
    onDismiss: () -> Unit,
    onSubmit: (old: String, new: String, confirm: String) -> Unit,
    onForgot: () -> Unit
) {
    var old by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    SheetDialog(
        title = androidx.compose.ui.res.stringResource(R.string.profile_change_password),
        onDismiss = onDismiss,
        primaryText = androidx.compose.ui.res.stringResource(
            if (submitting) R.string.pwd_changing else R.string.pwd_action_confirm
        ),
        primaryEnabled = !submitting,
        onPrimary = { onSubmit(old, next, again) },
        secondaryText = androidx.compose.ui.res.stringResource(R.string.pwd_action_cancel),
        onSecondary = onDismiss
    ) {
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.pwd_old),
            old, { old = it }, errors[Field.OLD]
        )
        Spacer(Modifier.height(10.dp))
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.pwd_new),
            next, { next = it }, errors[Field.NEW]
        )
        Spacer(Modifier.height(10.dp))
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.pwd_confirm),
            again, { again = it }, errors[Field.CONFIRM]
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = androidx.compose.ui.res.stringResource(R.string.pwd_forgot_link),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(vertical = 4.dp)
                .then(Modifier.clickable { onForgot() })
        )
    }
}

/**
 * 忘了旧密码：手机号 + 新密码。
 *
 * 不验证旧密码，改为核对注册时留的手机号；重置成功会作废该账号所有令牌，
 * 所以提交方要清本地登录态并退回登录页。
 */
@Composable
fun ResetPasswordDialog(
    username: String,
    submitting: Boolean,
    errors: Map<String, String>,
    onDismiss: () -> Unit,
    onSubmit: (phone: String, new: String, confirm: String) -> Unit
) {
    var phone by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    SheetDialog(
        title = "重置密码",
        onDismiss = onDismiss,
        primaryText = if (submitting) "重置中…" else "重置",
        primaryEnabled = !submitting,
        onPrimary = { onSubmit(phone, next, again) },
        secondaryText = "取消",
        onSecondary = onDismiss
    ) {
        Text(
            text = "账号 " + username + "：核对注册时绑定的手机号后直接设新密码",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        PlainField("手机号", phone, { phone = it }, errors[Field.PHONE])
        Spacer(Modifier.height(10.dp))
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.pwd_new),
            next, { next = it }, errors[Field.NEW]
        )
        Spacer(Modifier.height(10.dp))
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.pwd_confirm),
            again, { again = it }, errors[Field.CONFIRM]
        )
    }
}

/** 绑定 / 换绑找回手机号：要输登录密码，光拿到一台没锁屏的手机不该能改它 */
@Composable
fun BindPhoneDialog(
    bound: Boolean?,
    submitting: Boolean,
    errors: Map<String, String>,
    onDismiss: () -> Unit,
    onSubmit: (phone: String, pwd: String) -> Unit
) {
    var phone by remember { mutableStateOf("") }
    var pwd by remember { mutableStateOf("") }
    SheetDialog(
        title = androidx.compose.ui.res.stringResource(R.string.bind_title),
        onDismiss = onDismiss,
        primaryText = androidx.compose.ui.res.stringResource(
            if (submitting) R.string.pwd_changing else R.string.bind_action
        ),
        primaryEnabled = !submitting,
        onPrimary = { onSubmit(phone, pwd) },
        secondaryText = "取消",
        onSecondary = onDismiss
    ) {
        Text(
            text = when (bound) {
                true -> androidx.compose.ui.res.stringResource(R.string.bind_sub_bound)
                false -> androidx.compose.ui.res.stringResource(R.string.bind_sub_unbound)
                null -> "正在确认绑定状态…"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        PlainField("手机号", phone, { phone = it }, errors[Field.PHONE])
        Spacer(Modifier.height(10.dp))
        PwdField(
            androidx.compose.ui.res.stringResource(R.string.bind_pwd),
            pwd, { pwd = it }, errors[Field.PWD]
        )
    }
}

/** 每日提醒：开关 + 时间（半小时步进），保存即排闹钟 */
@Composable
fun ReminderDialog(
    initialEnabled: Boolean,
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onSave: (enabled: Boolean, hour: Int, minute: Int) -> Unit
) {
    var enabled by remember { mutableStateOf(initialEnabled) }
    var hour by remember { mutableStateOf(initialHour) }
    var minute by remember { mutableStateOf(initialMinute) }
    SheetDialog(
        title = androidx.compose.ui.res.stringResource(R.string.reminder_sheet_title),
        onDismiss = onDismiss,
        primaryText = "保存",
        onPrimary = { onSave(enabled, hour, minute) },
        secondaryText = "取消",
        onSecondary = onDismiss
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "每天提醒我记一笔",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹",
                style = MaterialTheme.typography.titleLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .then(
                        if (enabled) {
                            Modifier.clickable {
                                val total = (hour * 60 + minute - 30 + 1440) % 1440
                                hour = total / 60
                                minute = total % 60
                            }
                        } else {
                            androidx.compose.ui.Modifier
                        }
                    )
            )
            Text(
                text = ProfileRepository.timeText(hour, minute),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                ),
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .then(
                        if (enabled) {
                            Modifier.clickable {
                                val total = (hour * 60 + minute + 30) % 1440
                                hour = total / 60
                                minute = total % 60
                            }
                        } else {
                            androidx.compose.ui.Modifier
                        }
                    )
            )
        }
    }
}

/** 通用信息弹层：一个或两个按钮；正文过长时内部滚动，按钮始终可见 */
@Composable
fun InfoDialog(
    title: String,
    body: String,
    primaryText: String,
    onPrimary: () -> Unit,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    SheetDialog(
        title = title,
        onDismiss = onDismiss,
        primaryText = primaryText,
        onPrimary = onPrimary,
        secondaryText = secondaryText,
        onSecondary = onSecondary
    ) {
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())
        )
    }
}

/** 通用确认弹层：危险操作的按钮用错误色 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    okText: String,
    danger: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(20.dp).fillMaxWidth()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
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
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .then(Modifier.clickable { onDismiss() })
                    )
                    Text(
                        text = okText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (danger) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .then(Modifier.clickable { onConfirm() })
                    )
                }
            }
        }
    }
}

/** 导入预览：大号合计 + 明细 + 对账预判，确认后才落库 */
@Composable
fun ImportPreviewDialog(
    source: String,
    expenseSum: Long,
    incomeSum: Long,
    expenseCount: Int,
    incomeCount: Int,
    skippedLine: String,
    reconLine: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    SheetDialog(
        title = "导入预览",
        onDismiss = onDismiss,
        primaryText = "确认导入",
        onPrimary = onConfirm,
        secondaryText = "取消",
        onSecondary = onDismiss
    ) {
        Text(
            text = "来源：" + source,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "支出",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = com.jzteam.ledger.util.MoneyUtil.format(expenseSum),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = expenseCount.toString() + " 笔",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "收入",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = com.jzteam.ledger.util.MoneyUtil.format(incomeSum),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = incomeCount.toString() + " 笔",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = skippedLine,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (reconLine != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = reconLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/** 打赏：两张收款码 + 说明 */
@Composable
fun TipDialog(onDismiss: () -> Unit, onIssueClick: () -> Unit) {
    SheetDialog(
        title = stringResource(R.string.tip_sheet_title),
        onDismiss = onDismiss,
        primaryText = "知道了",
        onPrimary = onDismiss,
        secondaryText = "提问题",
        onSecondary = onIssueClick
    ) {
        Column {
            Text(
                text = stringResource(R.string.tip_sheet_body),
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TipQrCard(
                    imageRes = R.drawable.tip_qr2_card,
                    name = stringResource(R.string.tip_qr_dev_a),
                    modifier = Modifier.weight(1f)
                )
                TipQrCard(
                    imageRes = R.drawable.tip_qr_card,
                    name = stringResource(R.string.tip_qr_dev_b),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.tip_sheet_hint),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 收款码卡片始终是白底，保证扫码识别；文字因此用固定深色，不跟随深色主题 */
@Composable
private fun TipQrCard(
    imageRes: Int,
    name: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(imageRes),
                contentDescription = name + "的微信收款码",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = name,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF4A4038),
                maxLines = 1
            )
            Text(
                text = stringResource(R.string.tip_qr_scan),
                fontSize = 9.sp,
                color = Color(0xFF8C8075),
                maxLines = 1
            )
        }
    }
}
