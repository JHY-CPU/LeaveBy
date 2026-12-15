package com.aidaily.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.dateOnlyIfMidnight
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDayTime
import com.aidaily.app.ui.taskStatusLabel
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailyEmptyState
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SmallIconButton
import com.aidaily.core.ui.components.SoftChip
import com.aidaily.core.ui.components.StatusPill

private enum class InboxFilter { REVIEW, TODO, WAITING, DONE, ALL }

@Composable
fun InboxScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
    onOpenDraft: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onOpenManual: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<InboxFilter?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.importImage(uri)
    }
    val reviewDrafts = state.drafts
        .filter { it.status == DraftStatus.NEEDS_REVIEW || it.status == DraftStatus.PARTIALLY_CONFIRMED }
        .sortedByDescending { it.receivedAt }
    val todoTasks = state.tasks.filter { it.status == TaskStatus.TODO }.sortedWith(compareBy({ it.deferred }, { it.deadline }))
    val waitingTasks = state.tasks.filter { it.status == TaskStatus.WAITING }.sortedBy { it.deadline }
    val doneTasks = state.tasks.filter { it.status == TaskStatus.DONE || it.status == TaskStatus.CANCELLED }.sortedByDescending { it.completedAt ?: it.updatedAt }
    val activeFilter = filter ?: if (reviewDrafts.isNotEmpty()) InboxFilter.REVIEW else InboxFilter.ALL
    val trimmedQuery = query.trim()
    val taskResults = if (trimmedQuery.isNotBlank()) {
        state.tasks.filter { task ->
            task.title.contains(trimmedQuery, ignoreCase = true) ||
                task.location?.contains(trimmedQuery, ignoreCase = true) == true ||
                task.nextAction?.contains(trimmedQuery, ignoreCase = true) == true ||
                task.sourceLabel?.contains(trimmedQuery, ignoreCase = true) == true
        }
    } else emptyList()
    val draftResults = if (trimmedQuery.isNotBlank()) {
        state.drafts.filter { draft ->
            draft.title.contains(trimmedQuery, ignoreCase = true) ||
                draft.sourceLabel.contains(trimmedQuery, ignoreCase = true) ||
                draft.rawText.contains(trimmedQuery, ignoreCase = true)
        }
    } else emptyList()

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.statusBarsPadding().padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("收件箱", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(5.dp))
                        Text("先收下，再慢慢核对", style = MaterialTheme.typography.headlineLarge)
                    }
                    SmallIconButton(Icons.Rounded.Settings, "设置", onOpenSettings)
                }
                Spacer(Modifier.height(7.dp))
                MutedText("分享、截图或随手记一句，都会先落在这里。待核对、在等、办完的分开看，不会混在一起。")
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("按标题或地点找一件事") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (query.isNotBlank()) {
                    {
                        TextButton(onClick = { query = "" }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("清除")
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryAction(
                        text = "记一件事",
                        onClick = onOpenManual,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Add,
                    )
                    QuietAction(
                        text = "选一张截图",
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.AddPhotoAlternate,
                        enabled = !state.busy,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction(
                        text = "粘贴文字",
                        onClick = {
                            val text = clipboard.getText()?.text.orEmpty()
                            viewModel.importSharedText(text)
                        },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.ContentPaste,
                    )
                    if (state.prefs.demoMode) {
                        QuietAction(
                            text = "示例截图",
                            onClick = { viewModel.importDemoScreenshot() },
                            modifier = Modifier.weight(1f),
                            enabled = !state.busy,
                        )
                    }
                }
            }
        }

        if (state.busy) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary) }
        }

        if (trimmedQuery.isNotBlank()) {
            item {
                Text(
                    "找到 ${taskResults.size + draftResults.size} 项 · “$trimmedQuery”",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (draftResults.isEmpty() && taskResults.isEmpty()) {
                item {
                    DailyEmptyState(
                        icon = Icons.Rounded.Search,
                        title = "没有找到这件事",
                        body = "换一个标题里的词，或试试地点。删除原文摘录后，同一段原文不会再出现在搜索里。",
                    )
                }
            } else {
                items(draftResults, key = { "search-draft-${it.id}" }) { draft ->
                    DraftCard(draft = draft, state = state, onOpen = { onOpenDraft(draft.id) })
                }
                items(taskResults, key = { "search-task-${it.id}" }) { task ->
                    TaskListCard(task = task, state = state, onOpen = { onOpenTask(task.id) })
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SoftChip("待核对 ${reviewDrafts.size}", activeFilter == InboxFilter.REVIEW, { filter = InboxFilter.REVIEW })
                    SoftChip("待办 ${todoTasks.size}", activeFilter == InboxFilter.TODO, { filter = InboxFilter.TODO })
                    SoftChip("等待中 ${waitingTasks.size}", activeFilter == InboxFilter.WAITING, { filter = InboxFilter.WAITING })
                    SoftChip("已结束 ${doneTasks.size}", activeFilter == InboxFilter.DONE, { filter = InboxFilter.DONE })
                    SoftChip("全部 ${state.tasks.size}", activeFilter == InboxFilter.ALL, { filter = InboxFilter.ALL })
                }
            }
            when (activeFilter) {
                InboxFilter.REVIEW -> {
                    if (reviewDrafts.isEmpty()) {
                        item {
                            DailyEmptyState(
                                icon = Icons.Rounded.Inventory2,
                                title = "没有待核对的内容",
                                body = "从相册选一张截图，或把分享的文字粘贴进来。也可以直接记一件事，不必每次都让 AI 参与。",
                                action = { PrimaryAction("记一件事", onOpenManual, icon = Icons.Rounded.Add) },
                            )
                        }
                    } else {
                        items(reviewDrafts, key = { "draft-${it.id}" }) { draft ->
                            DraftCard(draft = draft, state = state, onOpen = { onOpenDraft(draft.id) })
                        }
                    }
                }
                InboxFilter.TODO -> {
                    if (todoTasks.isEmpty()) {
                        item {
                            DailyEmptyState(
                                icon = Icons.Rounded.TaskAlt,
                                title = "待办是空的",
                                body = "可以先把脑子里悬着的小事记下来，不必现在就安排。",
                                action = { PrimaryAction("记一件事", onOpenManual, icon = Icons.Rounded.Add) },
                            )
                        }
                    } else {
                        items(todoTasks, key = { "todo-${it.id}" }) { task ->
                            TaskListCard(task = task, state = state, onOpen = { onOpenTask(task.id) })
                        }
                    }
                }
                InboxFilter.WAITING -> {
                    if (waitingTasks.isEmpty()) {
                        item {
                            DailyEmptyState(
                                icon = Icons.Rounded.Event,
                                title = "没有在等别人或材料的事",
                                body = "当一件事卡在别人手里，可以把它标成“等待中”，约一次跟进，而不是一直往后拖。",
                            )
                        }
                    } else {
                        items(waitingTasks, key = { "waiting-${it.id}" }) { task ->
                            TaskListCard(task = task, state = state, onOpen = { onOpenTask(task.id) })
                        }
                    }
                }
                InboxFilter.DONE -> {
                    if (doneTasks.isEmpty()) {
                        item {
                            DailyEmptyState(
                                icon = Icons.Rounded.TaskAlt,
                                title = "还没有结束的事项",
                                body = "办完和明确结束的事会留在这里，原句和变更记录也还可以找回。",
                            )
                        }
                    } else {
                        items(doneTasks, key = { "done-${it.id}" }) { task ->
                            TaskListCard(task = task, state = state, onOpen = { onOpenTask(task.id) })
                        }
                    }
                }
                InboxFilter.ALL -> {
                    if (state.tasks.isEmpty()) {
                        item {
                            DailyEmptyState(
                                icon = Icons.Rounded.Inventory2,
                                title = "还没有记下任何事",
                                body = "先收下一张截图或记一句话，之后有空再慢慢核对。",
                                action = { PrimaryAction("记一件事", onOpenManual, icon = Icons.Rounded.Add) },
                            )
                        }
                    } else {
                        val all = state.tasks.sortedWith(compareBy<Task> { it.status.ordinal }.thenBy { it.deadline })
                        items(all, key = { "all-${it.id}" }) { task ->
                            TaskListCard(task = task, state = state, onOpen = { onOpenTask(task.id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftCard(draft: SourceDraft, state: AppUiState, onOpen: () -> Unit) {
    val candidates = state.candidates.filter { it.draftId == draft.id }
    val confirmed = candidates.count { it.selection == CandidateSelection.CONFIRMED }
    val pending = candidates.count { it.selection == CandidateSelection.LATER || it.selection == CandidateSelection.UNDECIDED || it.selection == CandidateSelection.MINE }
    val partially = draft.status == DraftStatus.PARTIALLY_CONFIRMED
    val snippet = draft.rawText.replace("\n", " ").take(64)
    DailyCard(onClick = onOpen, contentPadding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Rounded.Inventory2, tone = if (partially) DailyTone.Pine else DailyTone.Ochre, size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(draft.sourceLabel, style = MaterialTheme.typography.labelLarge)
                    Text(
                        buildString {
                            draft.sourceSentAt?.let { append("原消息 ${it.dateOnlyIfMidnight()} · ") }
                            append("收下于 ${draft.receivedAt.monthDayTime()}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(if (partially) "还有先放着的" else "待核对", tone = if (partially) DailyTone.Pine else DailyTone.Ochre)
            }
            Text(draft.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (snippet.isNotBlank()) {
                Text("“$snippet${if (draft.rawText.length > 64) "…" else ""}”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        candidates.isEmpty() -> "还没有整理 · 点开看原文"
                        partially -> "已收下 $confirmed 项 · 还留 $pending 项可核对"
                        else -> "${candidates.size} 项候选 · 选中的才收下"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(if (candidates.isEmpty()) "开始核对" else "继续核对", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun TaskListCard(task: Task, state: AppUiState, onOpen: () -> Unit) {
    val followUp = state.followUps.firstOrNull { it.taskId == task.id && it.active }
    val block = state.blocks.firstOrNull { it.taskId == task.id && it.kind == com.aidaily.core.model.BlockKind.TASK }
    val tone = when (task.status) {
        TaskStatus.WAITING -> DailyTone.Ochre
        TaskStatus.DONE, TaskStatus.CANCELLED -> DailyTone.Neutral
        TaskStatus.TODO -> if (task.deferred) DailyTone.Neutral else DailyTone.Pine
    }
    DailyCard(onClick = onOpen, contentPadding = PaddingValues(16.dp), shape = RoundedCornerShape(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(
                icon = if (task.title.contains("快递") || task.title.contains("取")) Icons.Rounded.Inventory2 else Icons.Rounded.Event,
                tone = tone,
                size = 38.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    StatusPill(
                        if (task.deferred && task.status == TaskStatus.TODO) "暂待处理" else taskStatusLabel(task.status),
                        tone = tone,
                    )
                }
                Text(
                    buildString {
                        append(task.deadlineLabel())
                        task.location?.let { append(" · $it") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val step = when {
                    task.status == TaskStatus.WAITING -> followUp?.let { "在等：${it.waitingFor}" } ?: "等待中"
                    task.status == TaskStatus.DONE -> task.completedAt?.let { "完成于 ${it.monthDayTime()}" } ?: "已完成"
                    task.status == TaskStatus.CANCELLED -> "已明确结束"
                    block != null -> "已安排 ${block.start.hhmm()}–${block.end.hhmm()}"
                    else -> task.nextAction ?: "待安排"
                }
                Text(step, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = "打开", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
