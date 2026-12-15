package com.aidaily.app.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.aidaily.app.data.AppPreferences
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.PendingReplan
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDay
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.scheduling.ReplanProposal
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.NoticeBanner
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SoftChip
import com.aidaily.core.ui.components.StatusPill

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplanPreviewSheet(
    state: AppUiState,
    pending: PendingReplan,
    onToggle: (String, Boolean) -> Unit,
    onToggleBroader: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val proposal = pending.proposal
    val changes = pending.activeChanges
    val today = state.today
    val changedTaskIds = changes.map { it.taskId }.toSet()
    val remainingTaskBlocks = state.blocks.count { it.date == today && it.kind == BlockKind.TASK && it.taskId !in changedTaskIds }
    val protectedRests = state.blocks.filter { it.date == today && it.kind == BlockKind.REST && it.locked }
    val unresolvedNames = proposal.unresolvedTaskIds.mapNotNull { id -> state.tasks.firstOrNull { it.id == id }?.title }
    val alt = proposal.broaderAlternative
    val showAlternativeBlock = alt != null && !pending.usingBroaderAlternative && (proposal.changes.isEmpty() || proposal.unresolvedTaskIds.isNotEmpty())
    val singleChange = if (changes.size == 1) changes.first() else null

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("调整预览", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                    Text(pending.title, style = MaterialTheme.typography.headlineMedium)
                }
                StatusPill(if (singleChange != null) "只动 1 项" else "动 ${changes.size} 项", tone = DailyTone.Pine)
            }
            if (pending.triggerMessage.isNotBlank()) {
                NoticeBanner(
                    title = pending.triggerMessage,
                    body = if (pending.triggerMessage.contains("重新看")) "占用或版本刚发生变化，这是基于最新安排重新算出来的建议。请再核对一次。"
                    else "系统只建议改动需要动的事，其他已确认安排先冻结。",
                    tone = if (pending.triggerMessage.contains("重新看")) DailyTone.Ochre else DailyTone.Pine,
                    icon = Icons.Rounded.Info,
                )
            }

            if (changes.isNotEmpty()) {
                DailySectionHeader(
                    title = "会改动什么",
                    subtitle = if (singleChange != null) "只动这一项；其余 ${remainingTaskBlocks} 项已确认安排不移动。" else "只勾选的项才会采用；未勾选的保持原样。",
                )
                changes.forEach { change ->
                    ReplanChangeCard(
                        change = change,
                        checked = change.id in pending.selectedChangeIds,
                        onCheckedChange = { onToggle(change.id, it) },
                        isAlternative = pending.usingBroaderAlternative,
                    )
                }
            }

            if (showAlternativeBlock && alt != null) {
                DailyCard(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    borderColor = Color.Transparent,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("这一项挪不开", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (unresolvedNames.isNotEmpty()) "在不动其他安排的前提下，${unresolvedNames.joinToString("、")} 已没有可行时段。" else "在不动其他安排的前提下，当前冲突无法只靠挪一项解决。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(alt.title + "？只有你主动扩大范围，才会把这件事也纳入预览。", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onToggleBroader) { Text("若也移动「${alt.changes.filter { it.isBroaderScope }.joinToString("、") { it.taskTitle }.ifBlank { alt.title }}」") }
                    }
                }
            }

            if (pending.usingBroaderAlternative) {
                TextButton(onClick = onToggleBroader) { Text("先只看原来的方案") }
            }

            if (changes.isNotEmpty()) {
                DailyCard(contentPadding = PaddingValues(14.dp), containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("受保护的安排保持原位", style = MaterialTheme.typography.labelLarge)
                        }
                        Text(
                            if (protectedRests.isNotEmpty()) "已锁定：${protectedRests.joinToString("、") { "${it.title} ${it.start.hhmm()}–${it.end.hhmm()}" }}。课程、会议和已确认的其他任务均不在这次改动范围。"
                            else "课程、会议、已锁定休息与其他已确认任务均不在这次改动范围。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (proposal.unresolvedTaskIds.isNotEmpty() && alt == null) {
                NoticeBanner(
                    title = "还有事项无法排入",
                    body = unresolvedNames.joinToString("、").ifBlank { "当前冲突" } + " 在不再移动其他安排的情况下没有可行时段。可暂不采用，去首页查看补救；或补充条件后重新判断。",
                    tone = DailyTone.Terracotta,
                    icon = Icons.Rounded.Event,
                )
            }

            Hairline()
            val selectedCount = pending.selectedChangeIds.count { id -> changes.any { it.id == id } }
            PrimaryAction(
                text = if (selectedCount == 0) "先勾选要采用的调整" else "采用所选（$selectedCount 项）",
                onClick = onApply,
                modifier = Modifier.fillMaxWidth(),
                enabled = pending.canAdopt && !state.busy,
                icon = Icons.Rounded.CheckCircle,
            )
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy) {
                Text("暂不调整，保留新增的固定安排")
            }
            MutedText("采用后会写入日程、变更记录与提醒意图；旧提醒失效，新提醒按新时段重建。之后可以在首页或变更记录里撤销；原时段若已被占用，撤销时会放回待安排，不覆盖新安排。")
        }
    }
}

@Composable
private fun ReplanChangeCard(
    change: ScheduleChange,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    isAlternative: Boolean,
) {
    DailyCard(
        onClick = { onCheckedChange(!checked) },
        containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surface,
        borderColor = if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant,
        contentPadding = PaddingValues(14.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(change.taskTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (change.isBroaderScope) StatusPill("扩大范围", tone = DailyTone.Ochre)
                    else if (checked) StatusPill("采用", tone = DailyTone.Pine)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "${change.oldStart?.hhmm() ?: "未安排"}–${change.oldEnd?.hhmm() ?: ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textDecoration = TextDecoration.LineThrough,
                    )
                    Text("→", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${change.newStart?.hhmm() ?: "未安排"}–${change.newEnd?.hhmm() ?: ""}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (change.reason.isNotBlank()) {
                    Text(change.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val margin = change.remainingMarginMinutes
                if (margin != null) {
                    if (margin == 0) {
                        StatusPill("余量 0 · 现场排队可能超时", tone = DailyTone.Ochre)
                    } else {
                        StatusPill("余量 $margin 分钟", tone = if (margin <= 5) DailyTone.Ochre else DailyTone.Pine)
                    }
                }
            }
        }
    }
}

private data class DemoCheckpoint(val minute: Int, val time: String, val label: String, val hint: String)

private val demoCheckpoints = listOf(
    DemoCheckpoint(8 * 60 + 10, "08:10", "收下", "在车上分享截图，点「先收下」后离开；草稿先落在本机。"),
    DemoCheckpoint(12 * 60 + 15, "12:15", "核对", "午休时核对日期和原句：『明天』要按消息发出的 12 月 9 日来算。"),
    DemoCheckpoint(12 * 60 + 16, "12:16", "采用", "确认步行 10 分钟、排队 5 分钟、办理 10 分钟；建议 16:00–16:25，最晚 16:35 出发。"),
    DemoCheckpoint(15 * 60 + 40, "15:40", "加会", "加入 16:00–16:30 的临时会议，先看差异再决定：只建议挪还相机，阅读不动。"),
    DemoCheckpoint(16 * 60 + 30, "16:30", "归还", "按时散会，核对材料后点「我已归还」；未来提醒会撤下，误点可撤销。"),
    DemoCheckpoint(16 * 60 + 45, "16:45", "生变", "会议延到 16:45：最早 17:10 办完，比 17:00 关门晚 10 分钟，不再给出发建议。"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DemoConsoleSheet(
    state: AppUiState,
    onDismiss: () -> Unit,
    onSetTime: (Int) -> Unit,
    onAddMeeting: () -> Unit,
    onExtendMeeting: () -> Unit,
    onReset: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val currentMinute = state.now.hour * 60 + state.now.minute
    val activeCheckpoint = demoCheckpoints.lastOrNull { it.minute <= currentMinute } ?: demoCheckpoints.first()
    val meeting = state.blocks.firstOrNull { it.date == state.today && it.kind == BlockKind.MEETING && it.title.contains("临时会议") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("演示控制台", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                    Text("周四，还能还上相机吗", style = MaterialTheme.typography.headlineMedium)
                }
                StatusPill("合成数据", tone = DailyTone.Ochre)
            }
            MutedText("演示情境：2026 年 12 月 10 日 周四，固定当前 ${state.now.hhmm()}。所有消息、日程、姓名和用时都是设计稿里的演示输入。")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                demoCheckpoints.forEach { checkpoint ->
                    SoftChip(
                        text = "${checkpoint.time} ${checkpoint.label}",
                        selected = state.now.hour * 60 + state.now.minute == checkpoint.minute,
                        onClick = { onSetTime(checkpoint.minute) },
                    )
                }
            }
            DailyCard(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                borderColor = Color.Transparent,
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${activeCheckpoint.time} · ${activeCheckpoint.label}", style = MaterialTheme.typography.titleMedium)
                    Text(activeCheckpoint.hint, style = MaterialTheme.typography.bodyMedium)
                }
            }
            MutedText("点时间点只会推进演示时钟，不会替你点按钮。接下来该做什么、是否来得及，仍由你亲自确认。跨过约定时刻时，演示提醒会在应用内 / 系统通知里触发一次；过期旧提醒不会补发。")

            DailySectionHeader(title = "这一步可以现场试")
            QuietAction(
                text = if (meeting == null) "加入 16:00–16:30 临时会议" else "临时会议已在 16:00–${meeting.end.hhmm()}",
                onClick = { if (meeting == null) { onDismiss(); onAddMeeting() } },
                enabled = meeting == null,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Event,
            )
            QuietAction(
                text = if (meeting?.end?.toLocalTime()?.hour == 16 && meeting.end?.toLocalTime()?.minute == 45) "会议已延至 16:45" else "将临时会议延至 16:45 散会",
                onClick = { onDismiss(); onExtendMeeting() },
                enabled = meeting?.end?.toLocalTime()?.let { it.hour != 16 || it.minute != 45 } ?: true,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Event,
            )
            TextButton(onClick = { onDismiss(); onReset() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("重置演示到 08:10")
            }
            MutedText("演示不会请求真实服务；若要看示例截图导入，到收件箱点「示例截图」，再用 AI 整理所选文字。")
        }
    }
}
