package com.aidaily.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.aidaily.app.BuildConfig
import com.aidaily.app.ui.AiHealth
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.components.BackHeader
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.hhmm
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.StatusPill

@Composable
fun SettingsScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onOpenDemoConsole: () -> Unit,
) {
    val context = LocalContext.current
    var endpoint by remember(state.prefs.extractionBaseUrl) { mutableStateOf(state.prefs.extractionBaseUrl) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmClearDemo by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val demoDataCount = state.tasks.count { it.isDemo } + state.drafts.count { it.isDemo }
    val liveReminderCount = state.reminders.count {
        it.status == ReminderStatus.PENDING_REGISTER || it.status == ReminderStatus.REGISTERED || it.status == ReminderStatus.PENDING_CANCEL
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshSystemCapabilities()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        BackHeader("设置", onBack, subtitle = "本机优先，边界说清楚")
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                DailySectionHeader(title = "演示与时间", subtitle = "演示数据都有标记；真实模式会隐藏它们。")
            }
            item {
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (state.prefs.demoMode) "正在使用演示时钟" else "正在使用真实时间", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (state.prefs.demoMode) "固定为 2026 年 12 月 10 日 周四 · 当前 ${state.now.hhmm()}"
                                    else "当前 ${state.today.dateHeading()} ${state.now.hhmm()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = state.prefs.demoMode, onCheckedChange = { viewModel.setDemoMode(it) })
                        }
                        MutedText("演示里的消息、日程与用时均为合成输入，只用于复现设计稿里的周四情境。真实模式不显示演示数据。")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuietAction("打开演示控制台", onOpenDemoConsole, Modifier.weight(1f), enabled = state.prefs.demoMode)
                            QuietAction("重置演示", { confirmReset = true }, Modifier.weight(1f))
                        }
                        if (demoDataCount > 0) {
                            TextButton(onClick = { confirmClearDemo = true }) {
                                Text("清除演示数据并改用真实时间", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            item {
                DailySectionHeader(title = "AI 整理", subtitle = "只在手机能连到服务时使用；关闭后手动链路仍完整。")
            }
            item {
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("允许把所选文字交给云端整理", style = MaterialTheme.typography.titleSmall)
                                Text("只发送在核对页勾选的文字与必要日期信息。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = state.prefs.aiEnabled, onCheckedChange = { viewModel.setAiEnabled(it) })
                        }
                        Hairline()
                        Text("云端抽取服务地址", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = endpoint,
                            onValueChange = { endpoint = it.take(160) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("http://10.0.2.2:8080/") },
                            supportingText = { Text("模拟器访问本机服务用 10.0.2.2；真机请填电脑的局域网地址。生产应使用 HTTPS。") },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            QuietAction("保存地址", { viewModel.updateExtractionBaseUrl(endpoint) }, Modifier.weight(1f))
                            QuietAction("检查连接", { viewModel.checkAiHealth() }, Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when (state.aiHealth) {
                                AiHealth.Checking -> StatusPill("正在检查…", tone = DailyTone.Neutral)
                                AiHealth.Reachable -> StatusPill("服务可达", tone = DailyTone.Pine, icon = Icons.Rounded.CheckCircle)
                                AiHealth.Unreachable -> StatusPill("暂时连不上，可手动成单", tone = DailyTone.Ochre, icon = Icons.Rounded.ErrorOutline)
                                AiHealth.Unknown -> StatusPill("尚未检查", tone = DailyTone.Neutral, icon = Icons.Rounded.Info)
                            }
                        }
                        MutedText("不发送图片、取件码、完整聊天记录或未选中的行。模型密钥只配置在服务端，应用内不保存任何模型密钥。服务不可用、超时或输出无依据时，文字和手工修改都会保留。")
                    }
                }
            }

            item {
                DailySectionHeader(title = "提醒能力", subtitle = "提醒只在本机，只在你亲自约的时刻打扰。")
            }
            item {
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("系统通知", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    when {
                                        state.notificationsAllowed -> "已开启"
                                        state.prefs.demoMode -> "未开启 · 演示模式会在应用内提醒"
                                        else -> "未开启 · 只在首页显示，不会丢事"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(if (state.notificationsAllowed) "已开启" else "未开启", tone = if (state.notificationsAllowed) DailyTone.Pine else DailyTone.Ochre)
                        }
                        QuietAction(
                            text = if (state.notificationsAllowed) "打开系统通知设置" else "开启系统通知",
                            onClick = {
                                if (!state.notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            },
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Hairline()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("精确闹钟", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) "系统版本不需要额外授权"
                                    else if (state.exactAlarmsAllowed) "可用 · 会尽量在约定时刻提醒"
                                    else "不可用 · 将退化为“大约提醒”，不承诺准点",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(if (state.exactAlarmsAllowed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) "精确" else "大约", tone = if (state.exactAlarmsAllowed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) DailyTone.Pine else DailyTone.Ochre)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !state.exactAlarmsAllowed) {
                            QuietAction(
                                text = "允许精确闹钟",
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text("已登记待触发提醒 $liveReminderCount 个。设备重启、改时区后只恢复仍有效的提醒；迟到回调会重新核对任务与窗口，过时的提醒不会补发。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.prefs.demoMode) {
                            Text("演示模式不向系统排真实闹钟：在演示控制台推进时间、跨过约定时刻时，会在应用内 / 系统通知里触发一次。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                DailySectionHeader(title = "数据与隐私", subtitle = "删除范围说清楚，不给“删了但又留着”的错觉。")
            }
            item {
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("· 任务、原文、截图副本、日程与提醒都只存在本机。", style = MaterialTheme.typography.bodyMedium)
                        Text("· 已关闭云备份和设备迁移备份；换机不会自动带走数据。", style = MaterialTheme.typography.bodyMedium)
                        Text("· 截图副本只存在应用私有目录；删除原文会一并删除关联截图、候选和依据。", style = MaterialTheme.typography.bodyMedium)
                        Text("· 比赛版不读取系统日历；手录课程即可完成同一套冲突判断。", style = MaterialTheme.typography.bodyMedium)
                        Text("· 取件码等私密材料仅留本机，锁屏与通知只显示“有一件待办”。", style = MaterialTheme.typography.bodyMedium)
                        Hairline(Modifier.padding(vertical = 4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill("任务 ${state.tasks.size}", tone = DailyTone.Neutral)
                            StatusPill("原文 ${state.drafts.size}", tone = DailyTone.Neutral)
                            StatusPill("提醒 ${state.reminders.size}", tone = DailyTone.Neutral)
                        }
                        TextButton(onClick = { confirmClearAll = true }) {
                            Text("清空全部应用数据", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            item {
                DailyCard(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, borderColor = androidx.compose.ui.graphics.Color.Transparent, contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("日常 · AI 融入日常", style = MaterialTheme.typography.titleMedium)
                        Text("比赛版 v${BuildConfig.VERSION_NAME} · 设计稿 V2.0（2026-12-10）", style = MaterialTheme.typography.bodySmall)
                        Text("目标不是把一天排满，而是让重要的事不遗漏，也知道下一步往哪走。", style = MaterialTheme.typography.bodySmall)
                        Text("演示中的消息、日程、姓名与用时均为合成数据。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("重置演示？") },
            text = { Text("会把演示数据恢复到 2026 年 12 月 10 日 08:10 的初始状态，演示里的确认、安排和撤销都会清空；你自己手动记的非演示事项会保留。") },
            confirmButton = { TextButton(onClick = { confirmReset = false; viewModel.resetDemo() }) { Text("重置") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } },
        )
    }
    if (confirmClearDemo) {
        AlertDialog(
            onDismissRequest = { confirmClearDemo = false },
            title = { Text("清除演示数据并改用真实时间？") },
            text = { Text("会删除所有带“演示数据”标记的任务、草稿、日程与记录，隐藏演示并切到真实日期；不会删你自己手动记下的真实事项。") },
            confirmButton = { TextButton(onClick = { confirmClearDemo = false; viewModel.clearDemoDataAndUseReal() }) { Text("清除并切换") } },
            dismissButton = { TextButton(onClick = { confirmClearDemo = false }) { Text("取消") } },
        )
    }
    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("清空全部应用数据？") },
            text = { Text("任务、草稿、原文、截图副本、日程、提醒和变更记录都会删除，无法恢复。已关闭云备份，所以没有云端副本可找回。") },
            confirmButton = { TextButton(onClick = { confirmClearAll = false; viewModel.clearAllData() }) { Text("全部清空", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("保留") } },
        )
    }
}
