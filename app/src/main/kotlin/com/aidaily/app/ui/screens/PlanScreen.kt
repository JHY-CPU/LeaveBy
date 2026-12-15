package com.aidaily.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Spa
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aidaily.app.data.FixedBlockInput
import com.aidaily.app.domain.isTodayPlannable
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.durationLabel
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDay
import com.aidaily.app.ui.monthDayTime
import com.aidaily.app.ui.weekdayCn
import com.aidaily.app.ui.components.showTimePicker
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SmallIconButton
import com.aidaily.core.ui.components.SoftChip
import com.aidaily.core.ui.components.StatusPill
import com.aidaily.core.ui.theme.DailyPalette
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private sealed interface PlanItem {
    data class BlockItem(val block: ScheduleBlock) : PlanItem
    data class GapItem(val start: LocalDateTime, val end: LocalDateTime) : PlanItem
}

@Composable
fun PlanScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
    onOpenTask: (String) -> Unit,
    onOpenManual: () -> Unit,
) {
    var showAddSheet by remember { mutableStateOf(false) }
    var editingBlock by remember { mutableStateOf<ScheduleBlock?>(null) }
    val today = state.today
    val blocks = state.blocks.filter { it.date == today }.sortedWith(compareBy({ it.start }, { it.end }))
    val fixedBlocks = blocks.filter { it.kind != BlockKind.TASK }
    val taskBlocks = blocks.filter { it.kind == BlockKind.TASK }
    val unscheduled = state.tasks
        .filter { it.status == TaskStatus.TODO && state.blocks.none { b -> b.taskId == it.id && b.kind == BlockKind.TASK } }
        .sortedWith(compareBy({ it.deferred }, { it.deadline ?: LocalDateTime.MAX }))
    val conflicts = taskBlocks.count { task ->
        fixedBlocks.any { it.start.isBefore(task.end) && it.end.isAfter(task.start) }
    }

    val dayStart = minOf(today.atTime(8, 0), blocks.minOfOrNull { it.start } ?: today.atTime(8, 0))
    val dayEnd = maxOf(today.atTime(22, 0), blocks.maxOfOrNull { it.end } ?: today.atTime(22, 0))
    val timeline: List<PlanItem> = remember(blocks, today) {
        buildList {
            var cursor = dayStart
            for (block in blocks) {
                if (block.start.isAfter(cursor) && Duration.between(cursor, block.start).toMinutes() >= 20) {
                    add(PlanItem.GapItem(cursor, block.start))
                }
                add(PlanItem.BlockItem(block))
                if (block.end.isAfter(cursor)) cursor = block.end
            }
            if (dayEnd.isAfter(cursor) && Duration.between(cursor, dayEnd).toMinutes() >= 20) {
                add(PlanItem.GapItem(cursor, dayEnd))
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.statusBarsPadding().padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("计划", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(5.dp))
                        Text("把一天摊开来看", style = MaterialTheme.typography.headlineLarge)
                    }
                    SmallIconButton(Icons.Rounded.Settings, "设置", onOpenSettings)
                }
                Spacer(Modifier.height(6.dp))
                MutedText("深色是固定安排，浅色是可以挪动的事，空隙就留给空白。锁定的安排不会被自动移动。")
                Spacer(Modifier.height(10.dp))
                Text(today.dateHeading(), style = MaterialTheme.typography.titleMedium)
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill("已锁定 ${fixedBlocks.size} 段", tone = DailyTone.Neutral, icon = Icons.Rounded.Lock)
                StatusPill("已安排 ${taskBlocks.size} 项", tone = DailyTone.Pine)
                StatusPill("待安排 ${unscheduled.size} 件", tone = DailyTone.Neutral)
                if (conflicts > 0) StatusPill("冲突 $conflicts 项", tone = DailyTone.Danger)
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryAction("添加固定安排", { showAddSheet = true }, Modifier.weight(1f), icon = Icons.Rounded.Add)
                QuietAction("记一件事", onOpenManual, Modifier.weight(1f), icon = Icons.Rounded.Event)
            }
        }

        items(timeline.size, key = { index ->
            when (val item = timeline[index]) {
                is PlanItem.BlockItem -> "block-${item.block.id}"
                is PlanItem.GapItem -> "gap-${item.start}-${item.end}"
            }
        }) { index ->
            when (val item = timeline[index]) {
                is PlanItem.GapItem -> GapRow(item.start, item.end, state.now)
                is PlanItem.BlockItem -> PlanBlockRow(
                    block = item.block,
                    state = state,
                    onOpenTask = onOpenTask,
                    onEdit = { editingBlock = it },
                )
            }
        }

        if (unscheduled.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                DailySectionHeader(
                    title = "还没放进时间里",
                    subtitle = "不是所有待办都要立刻占一个时段；条件不齐的先留在这里。",
                )
            }
            items(unscheduled, key = { "unscheduled-${it.id}" }) { task ->
                UnscheduledTaskCard(
                    task = task,
                    state = state,
                    onOpenTask = { onOpenTask(task.id) },
                    onAdopt = { viewModel.adoptTaskPlan(task.id) },
                )
            }
        } else {
            item {
                Spacer(Modifier.height(8.dp))
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBubble(Icons.Rounded.Spa, tone = DailyTone.Pine, size = 38.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("没有悬着待安排的事", style = MaterialTheme.typography.titleMedium)
                            Text("可以把时间留给安排好的事，也可以什么都不加。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet || editingBlock != null) {
        BlockEditorSheet(
            initial = editingBlock,
            today = today,
            now = state.now,
            demoMode = state.prefs.demoMode,
            onDismiss = {
                showAddSheet = false
                editingBlock = null
            },
            onSaveNew = { input ->
                viewModel.addFixedBlock(input)
                showAddSheet = false
            },
            onSaveEdit = { block, title, start, end, locked ->
                viewModel.updateFixedBlock(block.id, title, start, end, locked)
                editingBlock = null
            },
            onDelete = { block ->
                viewModel.removeFixedBlock(block.id)
                editingBlock = null
            },
        )
    }
}

private fun minutesLabel(start: LocalDateTime, end: LocalDateTime): String {
    val total = Duration.between(start, end).toMinutes().coerceAtLeast(0)
    val h = total / 60
    val m = total % 60
    return when {
        h > 0 && m > 0 -> "$h 小时 $m 分钟"
        h > 0 -> "$h 小时"
        else -> "$m 分钟"
    }
}

@Composable
private fun GapRow(start: LocalDateTime, end: LocalDateTime, now: LocalDateTime) {
    val passed = !now.isBefore(end)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (start.minute == 0) start.hhmm() else "",
            modifier = Modifier.width(46.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (passed) 0.45f else 0.8f),
        )
        Box(
            Modifier.width(32.dp).height(2.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), RoundedCornerShape(50)),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "空档 · ${minutesLabel(start, end)}" + if (passed) "（已过）" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (passed) 0.55f else 0.85f),
        )
    }
}

@Composable
private fun PlanBlockRow(
    block: ScheduleBlock,
    state: AppUiState,
    onOpenTask: (String) -> Unit,
    onEdit: (ScheduleBlock) -> Unit,
) {
    val now = state.now
    val past = !now.isBefore(block.end)
    val task = block.taskId?.let { id -> state.tasks.firstOrNull { it.id == id } }
    val overlapsFixed = block.kind == BlockKind.TASK && state.blocks.any {
        it.kind != BlockKind.TASK && it.start.isBefore(block.end) && it.end.isAfter(block.start)
    }
    val editable = block.origin == BlockOrigin.USER
    val container = when {
        overlapsFixed -> MaterialTheme.colorScheme.errorContainer
        block.kind == BlockKind.TASK -> MaterialTheme.colorScheme.primaryContainer
        block.kind == BlockKind.MEETING -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        block.kind == BlockKind.REST -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
        else -> MaterialTheme.colorScheme.surface
    }
    val content = when {
        overlapsFixed -> MaterialTheme.colorScheme.onErrorContainer
        block.kind == BlockKind.TASK -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = when {
        overlapsFixed -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
        block.kind == BlockKind.TASK -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        block.kind == BlockKind.MEETING -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val alpha = if (past) 0.55f else 1f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(46.dp).padding(top = 14.dp)) {
            Text(block.start.hhmm(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(block.end.hhmm(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
        Spacer(Modifier.width(6.dp))
        val onClick: (() -> Unit)? = when {
            block.kind == BlockKind.TASK && task != null -> { { onOpenTask(task.id) } }
            editable -> { { onEdit(block) } }
            else -> null
        }
        DailyCard(
            modifier = Modifier.weight(1f),
            onClick = onClick,
            containerColor = container.copy(alpha = if (past) 0.65f else 1f),
            contentColor = content,
            borderColor = border,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(
                    icon = when (block.kind) {
                        BlockKind.COURSE -> Icons.Rounded.MenuBook
                        BlockKind.MEETING -> Icons.Rounded.Groups
                        BlockKind.REST -> Icons.Rounded.Spa
                        BlockKind.TASK -> Icons.Rounded.Event
                    },
                    tone = when {
                        overlapsFixed -> DailyTone.Danger
                        block.kind == BlockKind.TASK -> DailyTone.Pine
                        block.kind == BlockKind.MEETING -> DailyTone.Terracotta
                        block.kind == BlockKind.REST -> DailyTone.Ochre
                        else -> DailyTone.Neutral
                    },
                    size = 34.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(block.title, style = MaterialTheme.typography.titleMedium, color = content.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val subtitle = when {
                        overlapsFixed -> "与固定安排重叠 · 点开看怎么调"
                        block.kind == BlockKind.COURSE -> "课程 · 固定安排，已锁定"
                        block.kind == BlockKind.MEETING -> "会议 · 硬约束${if (editable) " · 点此修改时间" else ""}"
                        block.kind == BlockKind.REST -> "受保护的休息 · 已锁定"
                        else -> task?.let { "${it.durationLabel()}${it.location?.let { loc -> " · $loc" }.orEmpty()}" } ?: "已安排"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.74f * alpha), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                when {
                    overlapsFixed -> Icon(Icons.Rounded.Event, contentDescription = "冲突", tint = content)
                    editable -> Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = content.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
                    block.kind == BlockKind.TASK -> Icon(Icons.Rounded.ChevronRight, contentDescription = "查看详情", tint = content, modifier = Modifier.size(19.dp))
                    else -> Icon(Icons.Rounded.Lock, contentDescription = "已锁定", tint = content.copy(alpha = 0.6f), modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun UnscheduledTaskCard(
    task: Task,
    state: AppUiState,
    onOpenTask: () -> Unit,
    onAdopt: () -> Unit,
) {
    val proposal = state.taskProposals[task.id]
    val start = proposal?.suggestedStart
    val end = proposal?.suggestedEnd
    val plannableToday = task.isTodayPlannable(state.today)
    DailyCard(onClick = onOpenTask, contentPadding = PaddingValues(16.dp), shape = RoundedCornerShape(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                when {
                    task.deferred -> StatusPill("暂待处理", tone = DailyTone.Neutral)
                    !plannableToday -> if (proposal?.status == ScheduleStatus.NEEDS_INFO) StatusPill("待补信息", tone = DailyTone.Ochre) else StatusPill("到当天再安排", tone = DailyTone.Neutral)
                    proposal?.status == ScheduleStatus.READY -> StatusPill("可以安排", tone = DailyTone.Pine)
                    proposal?.status == ScheduleStatus.INFEASIBLE -> StatusPill("暂无可行时段", tone = DailyTone.Danger)
                    else -> StatusPill("待补信息", tone = DailyTone.Ochre)
                }
            }
            Text(
                "${task.deadlineLabel()}" + task.location?.let { " · $it" }.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                task.deferred -> Text("已暂待处理。到详情里选择“重新处理”，再按当前条件判断。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                !plannableToday -> {
                    Text(
                        if (proposal?.status == ScheduleStatus.NEEDS_INFO) {
                            "还差：${proposal.missingInfo.joinToString("、")}。到 ${task.deadline?.monthDay() ?: "当天"} 再算最晚出发，现在可以先补条件。"
                        } else {
                            "到期在 ${task.deadlineLabel()}；到当天再算最晚出发。现在可以先补条件，或提前完成。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onOpenTask, contentPadding = PaddingValues(0.dp)) { Text("查看并补条件") }
                }
                proposal == null -> Unit
                proposal.status == ScheduleStatus.READY && start != null && end != null -> {
                    Text(
                        "建议 ${start.hhmm()}–${end.hhmm()} · ${proposal.reasons.firstOrNull().orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = onOpenTask) { Text("看详情") }
                        TextButton(onClick = onAdopt) { Text("采用 ${start.hhmm()}–${end.hhmm()}") }
                    }
                }
                proposal.status == ScheduleStatus.NEEDS_INFO -> {
                    Text(
                        "还差：${proposal.missingInfo.joinToString("、")}。补齐后才能算最晚出发。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onOpenTask, contentPadding = PaddingValues(0.dp)) { Text("去补齐") }
                }
                else -> {
                    Text(
                        proposal.reasons.firstOrNull() ?: "按现在的条件排不进去。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onOpenTask, contentPadding = PaddingValues(0.dp)) { Text("看看怎么补救") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlockEditorSheet(
    initial: ScheduleBlock?,
    today: LocalDate,
    now: LocalDateTime,
    demoMode: Boolean,
    onDismiss: () -> Unit,
    onSaveNew: (FixedBlockInput) -> Unit,
    onSaveEdit: (ScheduleBlock, String, LocalDateTime, LocalDateTime, Boolean) -> Unit,
    onDelete: (ScheduleBlock) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val seedDemoMeeting = initial == null && demoMode
    var kind by remember(initial?.id, initial == null) { mutableStateOf(initial?.kind ?: BlockKind.MEETING) }
    var title by remember(initial?.id, initial == null) { mutableStateOf(initial?.title ?: if (seedDemoMeeting) "临时会议" else "") }
    var startTime by remember(initial?.id, initial == null) {
        mutableStateOf(initial?.start?.toLocalTime() ?: if (seedDemoMeeting) LocalTime.of(16, 0) else LocalTime.of(16, 0))
    }
    var endTime by remember(initial?.id, initial == null) {
        mutableStateOf(initial?.end?.toLocalTime() ?: if (seedDemoMeeting) LocalTime.of(16, 30) else LocalTime.of(16, 30))
    }
    var locked by remember(initial?.id, initial == null) { mutableStateOf(initial?.locked ?: true) }
    var validationError by remember { mutableStateOf<String?>(null) }
    val date = initial?.date ?: today
    val start = date.atTime(startTime)
    val end = date.atTime(endTime)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (initial == null) "添加固定安排" else "编辑固定安排", style = MaterialTheme.typography.headlineSmall)
            MutedText("比赛版按当天规划。锁定后，它会成为硬约束；临时改动由你亲手输入。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftChip("会议", kind == BlockKind.MEETING, { kind = BlockKind.MEETING })
                SoftChip("课程", kind == BlockKind.COURSE, { kind = BlockKind.COURSE })
                SoftChip("休息", kind == BlockKind.REST, { kind = BlockKind.REST })
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(24) },
                label = { Text("名称") },
                placeholder = { Text(if (kind == BlockKind.MEETING) "例如：临时会议" else if (kind == BlockKind.COURSE) "例如：软件工程实验" else "例如：午休") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(dateHeadingFor(date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                QuietAction(
                    text = start.hhmm(),
                    onClick = { showTimePicker(context, startTime) { startTime = it; validationError = null } },
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.AccessTime,
                )
                Text("到", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QuietAction(
                    text = end.hhmm(),
                    onClick = { showTimePicker(context, endTime) { endTime = it; validationError = null } },
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.AccessTime,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("锁定为硬约束", style = MaterialTheme.typography.titleSmall)
                    Text("锁定的安排不会被自动挪动，只会由你手动修改。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = locked, onCheckedChange = { locked = it })
            }
            validationError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            PrimaryAction(
                text = if (initial == null) "加入今天的安排" else "保存修改",
                onClick = {
                    when {
                        title.isBlank() -> validationError = "先给这个安排起个名字。"
                        !end.isAfter(start) -> validationError = "结束时间要晚于开始时间。"
                        else -> {
                            validationError = null
                            if (initial == null) {
                                onSaveNew(
                                    FixedBlockInput(
                                        title = title.trim(),
                                        kind = kind,
                                        start = start,
                                        end = end,
                                        locked = locked,
                                        note = if (seedDemoMeeting) "演示：同一教学楼临时加会" else "",
                                        isDemo = demoMode,
                                    ),
                                )
                            } else {
                                onSaveEdit(initial, title.trim(), start, end, locked)
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (initial != null && initial.origin == BlockOrigin.USER) {
                TextButton(
                    onClick = { onDelete(initial) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("移除这个安排", color = MaterialTheme.colorScheme.error)
                }
            }
            if (initial != null && initial.origin != BlockOrigin.USER) {
                MutedText("这是演示数据里的固定安排，受保护不能单独编辑或删除；可在设置里重置演示。")
            }
        }
    }
}

private fun dateHeadingFor(date: LocalDate): String =
    "${date.monthValue}月${date.dayOfMonth}日 ${date.weekdayCn()} · 今天"
