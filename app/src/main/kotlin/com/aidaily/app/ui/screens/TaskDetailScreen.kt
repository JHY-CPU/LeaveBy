package com.aidaily.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aidaily.app.data.TaskTimingInput
import com.aidaily.app.domain.isTodayPlannable
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.TaskConflict
import com.aidaily.app.ui.TodayFocus
import com.aidaily.app.ui.components.BackHeader
import com.aidaily.app.ui.components.SourceEvidenceDialog
import com.aidaily.app.ui.components.showTimePicker
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.dateOnlyIfMidnight
import com.aidaily.app.ui.durationLabel
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDay
import com.aidaily.app.ui.monthDayTime
import com.aidaily.app.ui.taskStatusLabel
import com.aidaily.core.model.AdjustmentKind
import com.aidaily.core.model.AdjustmentRecord
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Material
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskEvent
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.TaskScheduleProposal
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailyEmptyState
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.NoticeBanner
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.StatusPill
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    taskId: String,
    onBack: () -> Unit,
) {
    val task = state.task(taskId)
    val context = LocalContext.current
    var showDelete by remember { mutableStateOf(false) }
    var showRedact by remember { mutableStateOf(false) }
    var showPromise by remember { mutableStateOf(false) }
    var showTiming by remember { mutableStateOf(false) }
    var evidenceCandidate by remember { mutableStateOf<Candidate?>(null) }
    var evidenceQuote by remember { mutableStateOf<String?>(null) }

    if (task == null) {
        androidx.compose.material3.Scaffold(
            topBar = { BackHeader("事项详情", onBack) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            DailyEmptyState(
                icon = Icons.Rounded.TaskAlt,
                title = "这件事已经不在了",
                body = "可能已经删除，或在重置演示时被清理。回到今天看看其他安排。",
                modifier = Modifier.padding(padding),
                action = { PrimaryAction("返回", onBack) },
            )
        }
        return
    }

    val proposal = state.taskProposals[taskId]
    val taskBlocks = state.blocks.filter { it.taskId == taskId && it.kind == BlockKind.TASK }.sortedBy { it.start }
    val block = taskBlocks.firstOrNull()
    val followUps = state.followUps.filter { it.taskId == taskId }.sortedByDescending { it.updatedAt }
    val activeFollowUp = followUps.firstOrNull { it.active }
    val latestFollowUp = followUps.firstOrNull()
    val adjustments = state.adjustments.filter { it.taskId == taskId }.sortedByDescending { it.createdAt }
    val events = state.events.filter { it.taskId == taskId }.sortedBy { it.occurredAt }
    val draft = task.sourceDraftId?.let { id -> state.drafts.firstOrNull { it.id == id } }
    val focus = (state.todayFocus as? TodayFocus.TaskFocus)?.takeIf { it.task.id == taskId }
    val focusConflict = focus?.conflict
    val overlapping = block?.let { b -> state.blocks.firstOrNull { it.kind != BlockKind.TASK && it.start.isBefore(b.end) && it.end.isAfter(b.start) } }
    val missed = block != null && !state.now.isBefore(block.end)
    val canRepair = proposal?.status == ScheduleStatus.READY
    val conflictSuggestedStart = proposal?.suggestedStart
    val conflictSuggestedEnd = proposal?.suggestedEnd
    val problem: TaskConflict? = focusConflict ?: when {
        overlapping != null -> TaskConflict(
            hasRepair = canRepair,
            earliestFinish = proposal?.earliestFinishIfInfeasible,
            overrunMinutes = proposal?.overrunMinutes,
            message = if (canRepair && conflictSuggestedStart != null) {
                "原时段与「${overlapping.title}」冲突，可以挪到 ${conflictSuggestedStart.hhmm()}–${conflictSuggestedEnd?.hhmm()}。"
            } else proposal?.reasons?.firstOrNull() ?: "原时段与固定安排冲突，已没有可行时段。",
        )
        !task.isTerminal && task.status == TaskStatus.TODO && missed -> TaskConflict(
            hasRepair = canRepair,
            earliestFinish = proposal?.earliestFinishIfInfeasible,
            overrunMinutes = proposal?.overrunMinutes,
            message = "原定 ${block!!.start.hhmm()}–${block.end.hhmm()} 已经过去。" + (proposal?.reasons?.firstOrNull()?.let { " $it" } ?: ""),
        )
        !task.isTerminal && task.status == TaskStatus.TODO && block == null && proposal?.status == ScheduleStatus.INFEASIBLE -> TaskConflict(
            hasRepair = false,
            earliestFinish = proposal.earliestFinishIfInfeasible,
            overrunMinutes = proposal.overrunMinutes,
            message = proposal.reasons.firstOrNull() ?: "按现在的条件，已经没有可行时段。",
        )
        else -> null
    }

    androidx.compose.material3.Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackHeader("事项详情", onBack, subtitle = task.sourceLabel ?: "自己记的") },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { TaskTitleCard(task = task, state = state, block = block) }

            item {
                DailySectionHeader(
                    title = when (task.status) {
                        TaskStatus.WAITING -> "在等什么，下一步是什么"
                        TaskStatus.DONE, TaskStatus.CANCELLED -> "这件事的结果"
                        else -> "时间与安排"
                    },
                    subtitle = when (task.status) {
                        TaskStatus.WAITING -> "等待不占办理时段，问过进度和办完事分开记录。"
                        TaskStatus.DONE -> "完成时会释放时段并撤掉未来提醒；误点可以撤销。"
                        TaskStatus.CANCELLED -> "已经明确结束，不再提醒。"
                        else -> "每一步都可以复核：为什么是这个时间，来不及了又能怎么做。"
                    },
                )
            }

            item {
                when {
                    task.status == TaskStatus.WAITING -> WaitingDetailCard(
                        task = task,
                        followUp = latestFollowUp,
                        active = activeFollowUp != null,
                        now = state.now,
                        onAsk = { viewModel.markFollowUpAsked(taskId) },
                        onReceive = { viewModel.receiveMaterials(taskId) },
                        onNext = { viewModel.scheduleNextFollowUp(taskId) },
                        onTiming = { showTiming = true },
                    )
                    task.isTerminal -> TerminalCard(task = task, adjustments = adjustments, onUndo = { adjustmentId -> viewModel.undoAdjustment(adjustmentId) })
                    else -> ActivePlanCard(
                        task = task,
                        state = state,
                        proposal = proposal,
                        block = block,
                        problem = problem,
                        onAdopt = { viewModel.adoptTaskPlan(taskId) },
                        onComplete = { viewModel.completeTask(taskId) },
                        onPreview = { viewModel.previewReplan() },
                        onTiming = { showTiming = true },
                        onPromise = { showPromise = true },
                        onDefer = { viewModel.deferTask(taskId) },
                        onResume = { viewModel.resumeTask(taskId) },
                        onContact = { showPromise = true },
                    )
                }
            }

            if (task.materials.isNotEmpty()) {
                item {
                    DailySectionHeader(title = "要带的东西", subtitle = "材料没齐时，排程器不会假装能办。")
                }
                item { MaterialsCard(task = task) }
            }

            item {
                DailySectionHeader(
                    title = "原句与依据",
                    subtitle = if (task.sourceExcerptRedacted) "原文已按你的要求清除，只留下确认过的字段。" else "能看到每条字段从哪句话来；也可以把原文和截图一起删掉。",
                )
            }
            item { EvidenceCard(task = task, draft = draft, onRedact = { showRedact = true }, onShowSource = { candidate -> evidenceCandidate = candidate }) }

            if (adjustments.isNotEmpty()) {
                item {
                    DailySectionHeader(title = "变更记录", subtitle = "改动留下新旧差异；误操作可在这里撤销。")
                }
                items(adjustments, key = { "adj-${it.id}" }) { adjustment ->
                    AdjustmentCard(adjustment = adjustment, onUndo = { viewModel.undoAdjustment(adjustment.id) })
                }
            }

            if (events.isNotEmpty()) {
                item {
                    DailySectionHeader(title = "经过", subtitle = "跟进、收到材料、完成和撤销分别记账。")
                }
                item { EventsCard(events) }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.isActive) {
                        QuietAction(
                            text = "结束此事（不办了）",
                            onClick = { viewModel.cancelTask(taskId) },
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Rounded.TaskAlt,
                        )
                    }
                    TextButton(onClick = { showDelete = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("删除这件事", color = MaterialTheme.colorScheme.error)
                    }
                    MutedText("删除会一并移除它的时段、提醒和变更记录；原文摘录可在上面单独删除。")
                }
            }
        }
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("删除「${task.title}」？") },
            text = { Text("会同时删除它的日程、提醒、原文摘录与变更记录，之后收件箱里也找不回来。如果只是不办了，选“结束此事”更合适，还能撤销。") },
            confirmButton = {
                TextButton(onClick = { showDelete = false; viewModel.deleteTask(taskId) }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("保留") } },
        )
    }
    if (showRedact) {
        AlertDialog(
            onDismissRequest = { showRedact = false },
            title = { Text("删除原文与截图？") },
            text = { Text("会清除这件事的原句、逐字段依据和关联的截图副本，同一份原文里的其他候选也会被清除。确认过的字段、日程和变更记录会保留。这个动作不能撤销。") },
            confirmButton = {
                TextButton(onClick = { showRedact = false; viewModel.redactExcerpt(taskId) }) {
                    Text("删除原文与截图", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showRedact = false }) { Text("先保留") } },
        )
    }
    if (showPromise) {
        PromiseDialog(
            task = task,
            now = state.now,
            onDismiss = { showPromise = false },
            onConfirm = { newDeadline, note ->
                showPromise = false
                viewModel.recordNewPromise(taskId, newDeadline, note)
            },
        )
    }
    if (showTiming) {
        TimingSheet(
            task = task,
            today = state.today,
            onDismiss = { showTiming = false },
            onSave = { input ->
                showTiming = false
                viewModel.saveTaskTiming(taskId, input)
            },
        )
    }

    evidenceCandidate?.let { candidate ->
        SourceEvidenceDialog(
            draft = draft,
            candidate = candidate,
            highlightQuote = evidenceQuote,
            onDismiss = { evidenceCandidate = null; evidenceQuote = null },
        )
    }
}

private fun completionVerb(task: Task): String = when {
    task.title.contains("相机") -> "我已归还"
    task.title.contains("报销") -> "标记已提交"
    else -> "标记已完成"
}

@Composable
private fun TaskTitleCard(task: Task, state: AppUiState, block: com.aidaily.core.model.ScheduleBlock?) {
    DailyCard(contentPadding = PaddingValues(20.dp), shape = RoundedCornerShape(26.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(
                    if (task.deferred && task.status == TaskStatus.TODO) "暂待处理" else taskStatusLabel(task.status),
                    tone = when (task.status) {
                        TaskStatus.WAITING -> DailyTone.Ochre
                        TaskStatus.TODO -> if (task.deferred) DailyTone.Neutral else DailyTone.Pine
                        else -> DailyTone.Neutral
                    },
                )
                if (task.isDemo) StatusPill("演示数据", tone = DailyTone.Ochre)
                Spacer(Modifier.weight(1f))
                val sourceLabel = task.sourceLabel
                if (sourceLabel != null) {
                    Text(sourceLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(task.title, style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium)
            if (task.detail.isNotBlank()) {
                Text(task.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                InfoLine("截止", task.deadlineLabel())
                InfoLine("用时", task.durationLabel())
                task.location?.let { InfoLine("地点", it) }
                task.owner?.let { InfoLine("谁来做", it) }
                task.nextAction?.let { InfoLine("下一步", it) }
                block?.let { InfoLine("已安排", "${it.start.hhmm()}–${it.end.hhmm()}") }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(58.dp).padding(top = 2.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun WaitingDetailCard(
    task: Task,
    followUp: com.aidaily.core.model.FollowUp?,
    active: Boolean,
    now: LocalDateTime,
    onAsk: () -> Unit,
    onReceive: () -> Unit,
    onNext: () -> Unit,
    onTiming: () -> Unit,
) {
    val waitingFor = followUp?.waitingFor?.takeIf { it.isNotBlank() } ?: task.materials.filter { !it.ready }.joinToString("、") { it.name }.ifBlank { "对方的回复" }
    val nextContactAt = followUp?.nextContactAt
    val lastContactedAt = followUp?.lastContactedAt
    DailyCard(contentPadding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Rounded.Event, tone = DailyTone.Ochre, size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("在等：$waitingFor", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            active && nextContactAt != null -> "已约好 ${nextContactAt.monthDayTime()} 跟进"
                            lastContactedAt != null -> "上次问过：${lastContactedAt.monthDayTime()}；仍在等"
                            else -> "还没有约跟进"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text("等待不会占掉办理时段。问过进度只算一次跟进，不会把主任务办结；收到发票后才会回到“待提交”。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (active) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction("已问过，继续等", onAsk, Modifier.weight(1f))
                    PrimaryAction("已收到发票", onReceive, Modifier.weight(1f))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction("明天 11:00 再问", onNext, Modifier.weight(1f))
                    PrimaryAction("已收到发票", onReceive, Modifier.weight(1f))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onTiming) { Text("补充或修改提交用时") }
                Spacer(Modifier.weight(1f))
                Text("原截止：${task.deadlineLabel()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TerminalCard(task: Task, adjustments: List<AdjustmentRecord>, onUndo: (String) -> Unit) {
    val last = adjustments.firstOrNull { it.kind == AdjustmentKind.COMPLETE || it.kind == AdjustmentKind.CANCEL }
    DailyCard(contentPadding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (task.status == TaskStatus.DONE) "这件事已经办完" else "这件事已经明确结束", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                if (task.status == TaskStatus.DONE) {
                    "完成时间：${task.completedAt?.monthDayTime() ?: task.updatedAt.monthDayTime()}。相关时段已释放，未来提醒已撤回。"
                } else {
                    "结束时间：${task.updatedAt.monthDayTime()}。相关时段已释放，未来提醒已撤回。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (last != null && !last.undone) {
                TextButton(onClick = { onUndo(last.id) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("误点了？撤销这次操作")
                }
            }
        }
    }
}

@Composable
private fun ActivePlanCard(
    task: Task,
    state: AppUiState,
    proposal: TaskScheduleProposal?,
    block: com.aidaily.core.model.ScheduleBlock?,
    problem: TaskConflict?,
    onAdopt: () -> Unit,
    onComplete: () -> Unit,
    onPreview: () -> Unit,
    onTiming: () -> Unit,
    onPromise: () -> Unit,
    onDefer: () -> Unit,
    onResume: () -> Unit,
    onContact: () -> Unit,
) {
    val now = state.now
    val suggestedStart = proposal?.suggestedStart
    val suggestedEnd = proposal?.suggestedEnd
    val latest = proposal?.latestDeparture
    val plannableToday = task.isTodayPlannable(state.today)
    val latestText = latest?.let {
        if (task.deadlinePrecision == DeadlinePrecision.DATE) "最晚 ${it.monthDay()} 当天出发" else "最晚 ${it.hhmm()} 出发"
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (task.deferred) {
            NoticeBanner(
                title = "这件事已经暂待处理",
                body = "原截止、原句和当前安排都保留着，不会催你，也不会丢。准备好时再重新纳入今天的判断。",
                tone = DailyTone.Neutral,
                icon = Icons.Rounded.Info,
                action = { TextButton(onClick = onResume, contentPadding = PaddingValues(0.dp)) { Text("重新纳入今天") } },
            )
        }

        if (problem != null) {
            DailyCard(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(if (problem.hasRepair) "安排有冲突，还能调" else "当前条件下来不及了", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(problem.message, style = MaterialTheme.typography.bodyMedium)
                    if (problem.hasRepair && suggestedStart != null && suggestedEnd != null) {
                        Text("新建议：${suggestedStart.hhmm()}–${suggestedEnd.hhmm()}" + (latestText?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                    }
                    if (problem.hasRepair) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryAction("看看怎么调", onPreview, Modifier.weight(1f))
                            QuietAction("补充条件", onTiming, Modifier.weight(1f))
                        }
                        Text("系统不会自动替你移动别的安排；先看差异，再由你勾选采用。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryAction("已有新约定", onPromise, Modifier.weight(1f))
                            QuietAction("暂待处理", onDefer, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onContact) { Text("联系对方") }
                            TextButton(onClick = onTiming) { Text("补充条件") }
                        }
                    }
                }
            }
        }

        DailyCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (block != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconBubble(Icons.Rounded.Schedule, tone = DailyTone.Pine, size = 38.dp)
                        Column(Modifier.weight(1f)) {
                            Text("已安排在 ${block.start.hhmm()}–${block.end.hhmm()}", style = MaterialTheme.typography.titleLarge)
                            Text(
                                listOfNotNull(
                                    latestText,
                                    proposal?.remainingMarginMinutes?.let { "余量 $it 分钟" },
                                    task.location,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    proposal?.reasons?.firstOrNull()?.takeIf { problem == null }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (problem == null) {
                        PrimaryAction(completionVerb(task), onComplete, Modifier.fillMaxWidth(), icon = Icons.Rounded.CheckCircle)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onTiming) { Text("补充 / 修改用时") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onDefer) { Text("暂待处理") }
                        }
                    }
                } else if (!plannableToday) {
                    NoticeBanner(
                        title = "还没到这件事的安排日",
                        body = "截止在 ${task.deadlineLabel()}。比赛版按当天的时间轴算最晚出发；到那天再排，现在可以先补用时与窗口，或提前完成。",
                        tone = DailyTone.Ochre,
                        icon = Icons.Rounded.Info,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietAction("补充条件", onTiming, Modifier.weight(1f), icon = Icons.Rounded.Edit)
                        QuietAction(completionVerb(task), onComplete, Modifier.weight(1f), icon = Icons.Rounded.CheckCircle)
                    }
                } else {
                    when (proposal?.status) {
                        ScheduleStatus.READY -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconBubble(Icons.Rounded.Schedule, tone = DailyTone.Pine, size = 38.dp)
                                Column(Modifier.weight(1f)) {
                                    Text("建议 ${suggestedStart?.hhmm()}–${suggestedEnd?.hhmm()}", style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        listOfNotNull(latestText, task.location, task.materials.takeIf { it.isNotEmpty() }?.joinToString("、") { it.name }?.let { "带$it" }).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            proposal.reasons.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (problem == null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PrimaryAction("采用 ${suggestedStart?.hhmm()}–${suggestedEnd?.hhmm()}", onAdopt, Modifier.weight(1f), icon = Icons.Rounded.CheckCircle)
                                    QuietAction("补充条件", onTiming, Modifier.weight(1f), icon = Icons.Rounded.Edit)
                                }
                                TextButton(onClick = onComplete) { Text("不专门安排了，直接${completionVerb(task)}") }
                            }
                        }
                        ScheduleStatus.NEEDS_INFO -> {
                            NoticeBanner(
                                title = "还差一点信息，先不能算最晚出发",
                                body = "待补：${proposal.missingInfo.joinToString("、")}。只缺耗时的，也可以先存着，要排进日程时再补。",
                                tone = DailyTone.Ochre,
                                icon = Icons.Rounded.Info,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryAction("补齐用时与窗口", onTiming, Modifier.weight(1f), icon = Icons.Rounded.Edit)
                                QuietAction("直接完成", onComplete, Modifier.weight(1f))
                            }
                        }
                        ScheduleStatus.INFEASIBLE -> {
                            NoticeBanner(
                                title = "按现在的条件，排不进去",
                                body = proposal.reasons.firstOrNull() ?: "没有找到连续且满足关闭时间的安排。",
                                tone = DailyTone.Terracotta,
                                icon = Icons.Rounded.ErrorOutline,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuietAction("补充条件", onTiming, Modifier.weight(1f))
                                QuietAction("暂待处理", onDefer, Modifier.weight(1f))
                            }
                        }
                        null -> Text("正在重新计算这项安排…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialsCard(task: Task) {
    DailyCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            task.materials.forEach { material ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (material.ready) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                        contentDescription = null,
                        tint = if (material.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(material.name, style = MaterialTheme.typography.bodyMedium)
                        if (material.privateNote != null) {
                            Text("本机备注：${material.privateNote}（锁屏与通知不显示）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!material.ready) StatusPill("未备齐", tone = DailyTone.Ochre)
                }
            }
            if (task.status == TaskStatus.WAITING) {
                MutedText("收到材料后在“时间与安排”里点「已收到发票 / 材料已收到」，不要把“还在等”误当成“已提交”。")
            }
        }
    }
}

@Composable
private fun EvidenceCard(
    task: Task,
    draft: com.aidaily.core.model.SourceDraft?,
    onRedact: () -> Unit,
    onShowSource: (Candidate) -> Unit,
) {
    DailyCard(contentPadding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (task.sourceExcerptRedacted) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("原文、截图副本和逐字段依据已删除；这里只显示你确认过的字段。", style = MaterialTheme.typography.bodyMedium)
                }
            } else if (task.sourceText != null || task.evidence.isNotEmpty()) {
                val sourceSentAt = task.sourceSentAt
                if (sourceSentAt != null) {
                    Text("原消息日期：${sourceSentAt.dateOnlyIfMidnight()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                task.sourceText?.takeIf { it.isNotBlank() }?.let { source ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).padding(13.dp),
                    ) {
                        Text("“$source”", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (task.evidence.isNotEmpty()) {
                    Text("逐字段依据", style = MaterialTheme.typography.titleSmall)
                    task.evidence.forEach { evidence ->
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(evidenceLabel(evidence.field), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(58.dp).padding(top = 2.dp))
                            Text("“${evidence.quote}”", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
                TextButton(onClick = onRedact, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("删除原文与截图副本", color = MaterialTheme.colorScheme.error)
                }
            } else {
                Text("这是手动记下的事，没有原文摘录。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun evidenceLabel(field: com.aidaily.core.model.EvidenceField): String = when (field) {
    com.aidaily.core.model.EvidenceField.TITLE -> "做什么"
    com.aidaily.core.model.EvidenceField.OWNER -> "谁来做"
    com.aidaily.core.model.EvidenceField.DEADLINE -> "哪天到期"
    com.aidaily.core.model.EvidenceField.WINDOW -> "办理窗口"
    com.aidaily.core.model.EvidenceField.LOCATION -> "地点"
    com.aidaily.core.model.EvidenceField.MATERIALS -> "要带什么"
    com.aidaily.core.model.EvidenceField.OTHER -> "其他"
}

@Composable
private fun AdjustmentCard(adjustment: AdjustmentRecord, onUndo: () -> Unit) {
    val canUndo = !adjustment.undone && adjustment.kind in setOf(
        AdjustmentKind.PLAN_APPLY, AdjustmentKind.REPLAN_APPLY, AdjustmentKind.COMPLETE, AdjustmentKind.CANCEL,
    )
    DailyCard(contentPadding = PaddingValues(16.dp), shape = RoundedCornerShape(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(adjustment.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textDecoration = if (adjustment.undone) TextDecoration.LineThrough else null)
                if (adjustment.undone) StatusPill("已撤销", tone = DailyTone.Neutral)
                else if (canUndo) {
                    TextButton(onClick = onUndo, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(32.dp)) {
                        Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("撤销")
                    }
                }
            }
            Text("${adjustment.createdAt.monthDayTime()} · ${adjustment.kind.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (adjustment.reason.isNotBlank()) Text(adjustment.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            adjustment.changes.forEach { change -> ChangeLine(change) }
            if (adjustment.undone && adjustment.kind != AdjustmentKind.UNDO && canUndo) {
                Text("撤销后再改一次也可以；原时段若已被占用，会放回待安排。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChangeLine(change: ScheduleChange) {
    val old = rangeText(change.oldStart, change.oldEnd)
    val new = rangeText(change.newStart, change.newEnd)
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(change.taskTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(68.dp).padding(top = 2.dp))
        Column {
            Text("$old → $new", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            if (change.reason.isNotBlank()) Text(change.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun rangeText(start: LocalDateTime?, end: LocalDateTime?): String = when {
    start == null && end == null -> "未安排"
    start != null && end != null -> "${start.hhmm()}–${end.hhmm()}"
    else -> "未安排"
}

@Composable
private fun EventsCard(events: List<TaskEvent>) {
    DailyCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            events.forEachIndexed { index, event ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(48.dp)) {
                        Text(event.occurredAt.hhmm(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(event.occurredAt.monthDay(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.padding(top = 6.dp).size(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                        Text(event.title, style = MaterialTheme.typography.titleSmall)
                        if (event.detail.isNotBlank()) Text(event.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (index != events.lastIndex) Hairline(Modifier.padding(start = 58.dp, bottom = 10.dp))
            }
        }
    }
}

@Composable
private fun PromiseDialog(task: Task, now: LocalDateTime, onDismiss: () -> Unit, onConfirm: (LocalDateTime, String) -> Unit) {
    var timeText by remember { mutableStateOf("17:30") }
    var note by remember { mutableStateOf("") }
    val parsedTime = remember(timeText) {
        runCatching {
            val parts = timeText.trim().replace('：', ':').split(':')
            LocalTime.of(parts[0].toInt(), parts[1].toInt())
        }.getOrNull()
    }
    val valid = parsedTime != null && now.toLocalDate().atTime(parsedTime).isAfter(now)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记下新约定") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("联系了对方、得到了新时间？记在任务里，旧截止和旧时段会留在变更记录里，不会假装从没发生。", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = timeText,
                    onValueChange = { timeText = it.take(5) },
                    label = { Text("今天几点前再去（HH:mm）") },
                    singleLine = true,
                    isError = parsedTime == null || !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (parsedTime != null && !valid) {
                    Text("新约定需要晚于现在 ${now.hhmm()}。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(value = note, onValueChange = { note = it.take(120) }, label = { Text("对方怎么说（可选）") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { if (valid) onConfirm(now.toLocalDate().atTime(parsedTime!!), note) }, enabled = valid) { Text("记下新约定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimingSheet(
    task: Task,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSave: (TaskTimingInput) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var walkText by remember(task.id) { mutableStateOf(task.walkMinutes?.toString().orEmpty()) }
    var queueText by remember(task.id) { mutableStateOf(task.queueMinutes.toString()) }
    var handleText by remember(task.id) { mutableStateOf(task.handlingMinutes?.toString().orEmpty()) }
    var hasWindow by remember(task.id) { mutableStateOf(task.windowStart != null && task.windowEnd != null) }
    var windowStart by remember(task.id) { mutableStateOf(task.windowStart?.toLocalTime() ?: LocalTime.of(16, 0)) }
    var windowEnd by remember(task.id) { mutableStateOf(task.windowEnd?.toLocalTime() ?: LocalTime.of(17, 0)) }
    var error by remember { mutableStateOf<String?>(null) }
    val anchor = task.windowStart?.toLocalDate() ?: task.deadline?.toLocalDate() ?: today

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                .navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("补充用时与办理窗口", style = MaterialTheme.typography.headlineSmall)
            MutedText("时长由你确认，不是 AI 猜的。修改后旧时段会先放回待安排，再按最新的条件计算。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = walkText, onValueChange = { walkText = it.filter(Char::isDigit).take(3) }, label = { Text("步行分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(value = queueText, onValueChange = { queueText = it.filter(Char::isDigit).take(3) }, label = { Text("排队分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(value = handleText, onValueChange = { handleText = it.filter(Char::isDigit).take(3) }, label = { Text("办理分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            MutedText("线上办理请把步行和排队填 0；办理用时不清楚就先留空，任务仍可保存。")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("有办理窗口", style = MaterialTheme.typography.titleSmall)
                    Text("例如窗口 ${anchor.monthDay()} 的 16:00–17:00；窗口关闭可能早于截止。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = hasWindow, onCheckedChange = { hasWindow = it; error = null })
            }
            if (hasWindow) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    QuietAction(windowStart.hhmm(), { showTimePicker(context, windowStart) { windowStart = it; error = null } }, Modifier.weight(1f), icon = Icons.Rounded.Schedule)
                    Text("到", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    QuietAction(windowEnd.hhmm(), { showTimePicker(context, windowEnd) { windowEnd = it; error = null } }, Modifier.weight(1f), icon = Icons.Rounded.Schedule)
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            PrimaryAction(
                text = "保存并重新计算",
                onClick = {
                    val walk = walkText.toIntOrNull()
                    val handle = handleText.toIntOrNull()
                    when {
                        walkText.isNotBlank() && walk == null -> error = "步行分钟要填数字，不知道可以留空。"
                        handleText.isNotBlank() && handle == null -> error = "办理分钟要填数字，不知道可以留空。"
                        hasWindow && !windowEnd.isAfter(windowStart) -> error = "窗口结束要晚于开始。"
                        else -> {
                            error = null
                            onSave(
                                TaskTimingInput(
                                    walkMinutes = walk,
                                    queueMinutes = queueText.toIntOrNull() ?: 0,
                                    handlingMinutes = handle,
                                    windowStart = if (hasWindow) anchor.atTime(windowStart) else null,
                                    windowEnd = if (hasWindow) anchor.atTime(windowEnd) else null,
                                ),
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
