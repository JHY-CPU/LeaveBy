package com.aidaily.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.domain.isTodayPlannable
import com.aidaily.app.ui.TaskConflict
import com.aidaily.app.ui.TodayFocus
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDay
import com.aidaily.app.ui.monthDayTime
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.greeting
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.dateOnlyIfMidnight
import com.aidaily.app.ui.durationLabel
import com.aidaily.app.ui.materialsLabel
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.FollowUp
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.TaskScheduleProposal
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.NoticeBanner
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SmallIconButton
import com.aidaily.core.ui.components.StatusPill
import com.aidaily.core.ui.theme.DailyPalette
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@Composable
private fun heroBackground(): Color = if (isSystemInDarkTheme()) Color(0xFF1C4635) else DailyPalette.PineDeep
private fun heroForeground(): Color = DailyPalette.Card
@Composable
private fun conflictBackground(): Color = if (isSystemInDarkTheme()) Color(0xFF4D2B21) else DailyPalette.Terracotta

@Composable
fun TodayScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
    onOpenDemoConsole: () -> Unit,
    onOpenDraft: (String) -> Unit,
    onOpenInbox: () -> Unit,
    onOpenTask: (String) -> Unit,
    onOpenPlan: () -> Unit,
    onOpenRhythm: () -> Unit,
    onOpenManual: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var contactTask by remember { mutableStateOf<Task?>(null) }
    var promiseTask by remember { mutableStateOf<Task?>(null) }

    val now = state.now
    val todayBlocks = state.blocks.filter { it.date == state.today }.sortedBy { it.start }
    val focus = state.todayFocus
    val focusTaskId = (focus as? TodayFocus.TaskFocus)?.task?.id
    val waitingTasks = state.tasks
        .filter { it.status == TaskStatus.WAITING }
        .sortedBy { state.activeFollowUp(it.id)?.nextContactAt ?: LocalDateTime.MAX }
    val otherTasks = state.tasks
        .filter { it.status == TaskStatus.TODO && it.id != focusTaskId }
        .sortedWith(compareBy({ it.deferred }, { it.deadline ?: LocalDateTime.MAX }, { it.title }))

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { TodayHeader(state, onOpenSettings, onOpenDemoConsole) }

        item {
            when (focus) {
                is TodayFocus.ReviewDraft -> ReviewDraftHero(
                    state = state,
                    draftId = focus.draft.id,
                    onOpenDraft = {
                        viewModel.dismissMessage(state.message?.id ?: -1)
                        onOpenDraft(focus.draft.id)
                    },
                    onOpenInbox = onOpenInbox,
                )
                is TodayFocus.TaskFocus -> {
                    if (focus.conflict != null) {
                        ConflictHero(
                            state = state,
                            focus = focus,
                            onPreview = { viewModel.previewReplan() },
                            onOpenTask = { onOpenTask(focus.task.id) },
                            onContact = { contactTask = focus.task },
                            onPromise = { promiseTask = focus.task },
                            onDefer = { viewModel.deferTask(focus.task.id) },
                        )
                    } else {
                        FocusTaskHero(
                            state = state,
                            focus = focus,
                            onAdopt = { viewModel.adoptTaskPlan(focus.task.id) },
                            onComplete = { viewModel.completeTask(focus.task.id) },
                            onOpenTask = { onOpenTask(focus.task.id) },
                        )
                    }
                }
                TodayFocus.Calm -> CalmHero(onOpenPlan = onOpenPlan, onOpenManual = onOpenManual)
            }
        }

        if (state.pendingDraftCount > 1) {
            item {
                NoticeBanner(
                    title = "收件箱里还有 ${state.pendingDraftCount - 1} 份待核对",
                    body = "它们都已收好，不会丢；有空再慢慢核对。",
                    tone = DailyTone.Ochre,
                    icon = Icons.Rounded.Inventory2,
                    action = {
                        TextButton(onClick = onOpenInbox, contentPadding = PaddingValues(0.dp)) {
                            Text("去收件箱")
                        }
                    },
                )
            }
        }

        item {
            DailySectionHeader(
                title = "今天的安排",
                subtitle = "空隙也属于今天，不必把它们都填满。",
                actionLabel = "看计划",
                onAction = onOpenPlan,
            )
        }
        item { TodayTimelineCard(blocks = todayBlocks, state = state, onOpenTask = onOpenTask) }

        if (waitingTasks.isNotEmpty()) {
            item {
                DailySectionHeader(
                    title = "在等别人，也在等材料",
                    subtitle = "等待不占办理时段，别把“跟进”当成“办完”。",
                )
            }
            items(waitingTasks.size, key = { "waiting-${waitingTasks[it].id}" }) { index ->
                val task = waitingTasks[index]
                val followUp = state.followUps.filter { it.taskId == task.id }.maxByOrNull { it.updatedAt }
                WaitingTaskCard(
                    task = task,
                    followUp = followUp,
                    now = now,
                    onAsk = { viewModel.markFollowUpAsked(task.id) },
                    onReceive = { viewModel.receiveMaterials(task.id) },
                    onScheduleNext = { viewModel.scheduleNextFollowUp(task.id) },
                    onOpen = { onOpenTask(task.id) },
                )
            }
        }

        if (otherTasks.isNotEmpty()) {
            item {
                DailySectionHeader(
                    title = "接下来",
                    subtitle = "不急着现在做，但都记得放在哪里。",
                )
            }
            items(otherTasks.size, key = { "other-${otherTasks[it].id}" }) { index ->
                val task = otherTasks[index]
                OtherTaskCard(
                    task = task,
                    state = state,
                    onOpen = { onOpenTask(task.id) },
                )
            }
        }

        item { TodayStatusCard(state = state, onOpenRhythm = onOpenRhythm, onOpenSettings = onOpenSettings) }
    }

    contactTask?.let { task ->
        ContactSourceDialog(
            task = task,
            onDismiss = { contactTask = null },
            onCopy = { text ->
                clipboard.setText(AnnotatedString(text))
                Toast.makeText(context, "原句已复制，可以到群里查找或联系对方。", Toast.LENGTH_SHORT).show()
            },
        )
    }
    promiseTask?.let { task ->
        NewPromiseDialog(
            task = task,
            now = now,
            onDismiss = { promiseTask = null },
            onConfirm = { newDeadline, note ->
                promiseTask = null
                viewModel.recordNewPromise(task.id, newDeadline, note)
            },
        )
    }
}

@Composable
private fun TodayHeader(state: AppUiState, onOpenSettings: () -> Unit, onOpenDemoConsole: () -> Unit) {
    Column(modifier = Modifier.statusBarsPadding().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text("日", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.width(8.dp))
            Text("日常", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (state.prefs.demoMode) {
                Spacer(Modifier.width(10.dp))
                Surface(
                    onClick = onOpenDemoConsole,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("演示 ${state.now.hhmm()}", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            SmallIconButton(Icons.Rounded.Settings, "设置", onOpenSettings)
        }
        Spacer(Modifier.height(18.dp))
        Text(
            if (state.prefs.demoMode) "${greeting(state.now)}，小林" else greeting(state.now),
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = 31.sp, lineHeight = 40.sp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            state.today.dateHeading(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "重要的事不遗漏，今天的生活不必被排满。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HeroTag(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.13f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = heroForeground(), modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = heroForeground())
    }
}

@Composable
private fun HeroButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = DailyPalette.Card, contentColor = DailyPalette.PineDeep),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HeroTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(contentColor = heroForeground()),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ReviewDraftHero(state: AppUiState, draftId: String, onOpenDraft: () -> Unit, onOpenInbox: () -> Unit) {
    val draft = state.drafts.firstOrNull { it.id == draftId }
    val review = state.review(draftId)
    val candidateCount = review?.candidates?.size ?: 0
    val pendingLater = review?.candidates?.count { it.selection == com.aidaily.core.model.CandidateSelection.LATER } ?: 0
    val rawSnippet = draft?.rawText.orEmpty()
    val snippet = rawSnippet.replace("\n", " ").take(54).let { if (it.length < rawSnippet.length) "$it…" else it }.takeIf { it.isNotBlank() }
    DailyCard(
        containerColor = heroBackground(),
        contentColor = heroForeground(),
        borderColor = Color.Transparent,
        contentPadding = PaddingValues(22.dp),
        shape = RoundedCornerShape(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroTag("先收下的事", Icons.Rounded.Inventory2)
                Spacer(Modifier.weight(1f))
                if (candidateCount > 0) HeroTag("$candidateCount 项候选")
            }
            Text(
                if (candidateCount > 0) "先核对，再决定收哪一件" else "刚收下的内容，等你核对",
                style = MaterialTheme.typography.headlineLarge,
                color = heroForeground(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    draft?.title ?: "待核对的通知",
                    style = MaterialTheme.typography.titleMedium,
                    color = heroForeground(),
                )
                Text(
                    buildString {
                        append(draft?.sourceLabel ?: "收下的内容")
                        draft?.sourceSentAt?.let { append(" · 原消息 ${it.dateOnlyIfMidnight()}") }
                        draft?.let { append(" · 收下于 ${it.receivedAt.hhmm()}") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = heroForeground().copy(alpha = 0.76f),
                )
            }
            if (!snippet.isNullOrBlank()) {
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.09f)).padding(13.dp),
                ) {
                    Text("“$snippet”", style = MaterialTheme.typography.bodyMedium, color = heroForeground().copy(alpha = 0.95f))
                }
            }
            Text(
                when {
                    candidateCount == 0 -> "原文还在本机。先看它说了什么，再决定怎么整理。"
                    pendingLater > 0 -> "其中 1 项可能是别人的事，已先放着；核对后只收下属于你的。"
                    else -> "日期、地点和依据都还可以改；没有把握的字段会标出来。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = heroForeground().copy(alpha = 0.8f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroButton("去核对", onOpenDraft, Modifier.weight(1f), Icons.Rounded.ArrowForward)
                Spacer(Modifier.width(8.dp))
                HeroTextButton("留在收件箱", onOpenInbox)
            }
        }
    }
}

@Composable
private fun FocusTaskHero(
    state: AppUiState,
    focus: TodayFocus.TaskFocus,
    onAdopt: () -> Unit,
    onComplete: () -> Unit,
    onOpenTask: () -> Unit,
) {
    val task = focus.task
    val proposal = focus.proposal
    val block = focus.block
    val start = proposal.suggestedStart
    val end = proposal.suggestedEnd
    val location = task.location?.let { " · $it" }.orEmpty()
    val materials = task.materials.takeIf { it.isNotEmpty() }?.joinToString("、") { it.name }?.let { " · 带$it" }.orEmpty()
    val latest = proposal.latestDeparture?.let { dep ->
        if (task.deadlinePrecision == com.aidaily.core.model.DeadlinePrecision.DATE) {
            "最晚 ${dep.monthDay()} 当天出发"
        } else {
            "最晚 ${dep.hhmm()} 出发"
        }
    }.orEmpty()
    DailyCard(
        containerColor = heroBackground(),
        contentColor = heroForeground(),
        borderColor = Color.Transparent,
        contentPadding = PaddingValues(22.dp),
        shape = RoundedCornerShape(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroTag(
                    if (block != null) "下一件 · 已安排 ${block.start.hhmm()}–${block.end.hhmm()}" else "下一件 · 待安排",
                    Icons.Rounded.WbSunny,
                )
                Spacer(Modifier.weight(1f))
                HeroTag("最该先顾的一件")
            }
            Text(task.title, style = MaterialTheme.typography.headlineLarge, color = heroForeground())
            if (block != null) {
                Text(
                    "${block.start.hhmm()} 出发 · ${block.end.hhmm()} 办完",
                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
                    color = heroForeground(),
                )
            } else if (start != null && end != null) {
                Text(
                    "建议 ${start.hhmm()} 出发 · ${end.hhmm()} 办完",
                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
                    color = heroForeground(),
                )
            }
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (latest.isNotBlank()) {
                        Text("$latest$location$materials", style = MaterialTheme.typography.titleMedium, color = heroForeground())
                    } else {
                        Text("${task.location.orEmpty()} · ${materials.removePrefix(" · ")}", style = MaterialTheme.typography.titleMedium, color = heroForeground())
                    }
                    Text(
                        task.deadlineLabel() + " · " + task.durationLabel(),
                        style = MaterialTheme.typography.bodySmall,
                        color = heroForeground().copy(alpha = 0.78f),
                    )
                }
            }
            val reason = proposal.reasons.firstOrNull()
            if (!reason.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = heroForeground().copy(alpha = 0.8f), modifier = Modifier.padding(top = 2.dp).size(16.dp))
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = heroForeground().copy(alpha = 0.86f))
                }
            }
            if (proposal.remainingMarginMinutes == 0) {
                Text(
                    "余量为 0：恰在关闭时刻办完，现场排队可能超时。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFFD9A8),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (block != null) {
                    HeroButton(completionLabel(task), onComplete, Modifier.weight(1f), Icons.Rounded.CheckCircle)
                } else if (start != null && end != null) {
                    HeroButton("采用 ${start.hhmm()}–${end.hhmm()}", onAdopt, Modifier.weight(1f), Icons.Rounded.CheckCircle)
                }
                Spacer(Modifier.width(8.dp))
                HeroTextButton("看详情", onOpenTask)
            }
        }
    }
}

private fun completionLabel(task: Task): String = when {
    task.title.contains("相机") -> "我已归还"
    task.title.contains("报销") -> "标记已提交"
    else -> "标记已完成"
}

@Composable
private fun ConflictHero(
    state: AppUiState,
    focus: TodayFocus.TaskFocus,
    onPreview: () -> Unit,
    onOpenTask: () -> Unit,
    onContact: () -> Unit,
    onPromise: () -> Unit,
    onDefer: () -> Unit,
) {
    val task = focus.task
    val conflict = focus.conflict ?: return
    val proposal = focus.proposal
    val canRepair = conflict.hasRepair
    val tag = when {
        canRepair -> "安排有冲突 · 还来得及调整"
        focus.missed -> "原定时间已经过去 · 需要补救"
        else -> "已经来不及 · 先别急着出发"
    }
    DailyCard(
        containerColor = conflictBackground(),
        contentColor = heroForeground(),
        borderColor = Color.Transparent,
        contentPadding = PaddingValues(22.dp),
        shape = RoundedCornerShape(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroTag(tag, Icons.Rounded.Event)
                Spacer(Modifier.weight(1f))
                HeroTag(task.title)
            }
            Text(
                when {
                    canRepair -> "还能换个时间"
                    focus.missed -> "这会儿已经来不及了"
                    else -> "先别急着出发"
                },
                style = MaterialTheme.typography.headlineLarge,
                color = heroForeground(),
            )
            val proposedStart = proposal.suggestedStart
            val proposedEnd = proposal.suggestedEnd
            if (proposedStart != null && proposedEnd != null && canRepair) {
                Text(
                    "可以挪到 ${proposedStart.hhmm()}–${proposedEnd.hhmm()}",
                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
                    color = heroForeground(),
                )
            }
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.10f)).padding(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(conflict.message, style = MaterialTheme.typography.bodyLarge, color = heroForeground())
                    if (!canRepair) {
                        Text(
                            "没有给出出发建议。先联系确认，或记下新的约定；也可以暂待处理，事不会被删掉。",
                            style = MaterialTheme.typography.bodySmall,
                            color = heroForeground().copy(alpha = 0.8f),
                        )
                    }
                }
            }
            if (canRepair) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeroButton("看看怎么调", onPreview, Modifier.weight(1f), Icons.Rounded.ArrowForward)
                    Spacer(Modifier.width(8.dp))
                    HeroTextButton("看详情", onOpenTask)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HeroButton(if (task.title.contains("相机")) "联系器材室" else "联系对方", onContact, Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        HeroButton("已有新约定", onPromise, Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HeroTextButton("暂待处理", onDefer)
                        HeroTextButton("看详情", onOpenTask)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalmHero(onOpenPlan: () -> Unit, onOpenManual: () -> Unit) {
    DailyCard(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        borderColor = Color.Transparent,
        contentPadding = PaddingValues(22.dp),
        shape = RoundedCornerShape(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Rounded.Spa, tone = DailyTone.Pine, size = 40.dp)
                Spacer(Modifier.width(10.dp))
                Text("此刻没有悬着的硬截止", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
            }
            Text("今天的重要事已经办完", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "剩下的时间可以留白，也可以顺手做一件轻一点的事。不是每一格都要填满。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrimaryAction("看看今天", onOpenPlan, Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                QuietAction("记一件小事", onOpenManual)
            }
        }
    }
}

@Composable
private fun TodayTimelineCard(blocks: List<ScheduleBlock>, state: AppUiState, onOpenTask: (String) -> Unit) {
    DailyCard(contentPadding = PaddingValues(0.dp)) {
        if (blocks.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("今天还是空白", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                MutedText("可以到计划里加一节课、一段休息或一件要办的事。")
            }
        } else {
            Column {
                blocks.forEachIndexed { index, block ->
                    TimelineRow(
                        block = block,
                        state = state,
                        onClick = run {
                            val taskId = block.taskId
                            if (block.kind == BlockKind.TASK && taskId != null) {
                                { onOpenTask(taskId) }
                            } else null
                        },
                    )
                    if (index != blocks.lastIndex) Hairline(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(block: ScheduleBlock, state: AppUiState, onClick: (() -> Unit)?) {
    val now = state.now
    val past = !now.isBefore(block.end)
    val task = block.taskId?.let { id -> state.tasks.firstOrNull { it.id == id } }
    val overlapsFixed = block.kind == BlockKind.TASK && state.blocks.any {
        it.kind != BlockKind.TASK && it.id != block.id && it.start.isBefore(block.end) && it.end.isAfter(block.start)
    }
    val barColor = when {
        overlapsFixed -> MaterialTheme.colorScheme.error
        block.kind == BlockKind.COURSE -> MaterialTheme.colorScheme.primary
        block.kind == BlockKind.MEETING -> MaterialTheme.colorScheme.secondary
        block.kind == BlockKind.REST -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val alpha = if (past) 0.5f else 1f
    Row(
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(46.dp)) {
            Text(block.start.hhmm(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(block.end.hhmm(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(50)).background(barColor.copy(alpha = alpha)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                block.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = when (block.kind) {
                BlockKind.COURSE -> "课程 · 固定安排"
                BlockKind.MEETING -> "会议 · 硬约束"
                BlockKind.REST -> if (block.title.contains("阅读")) "受保护的休息 · 已锁定" else "午饭 · 留给自己"
                BlockKind.TASK -> if (overlapsFixed) "安排冲突 · 去详情看看" else (task?.durationLabel() ?: "已安排")
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (overlapsFixed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            overlapsFixed -> StatusPill("冲突", tone = DailyTone.Danger)
            block.kind == BlockKind.REST || block.kind == BlockKind.COURSE -> Icon(
                Icons.Rounded.Lock, contentDescription = "已锁定", tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                modifier = Modifier.size(15.dp),
            )
            block.kind == BlockKind.TASK -> Icon(
                Icons.Rounded.ChevronRight, contentDescription = "查看详情",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), modifier = Modifier.size(18.dp),
            )
            block.kind == BlockKind.MEETING -> Icon(Icons.Rounded.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            else -> Unit
        }
    }
}

@Composable
private fun WaitingTaskCard(
    task: Task,
    followUp: FollowUp?,
    now: LocalDateTime,
    onAsk: () -> Unit,
    onReceive: () -> Unit,
    onScheduleNext: () -> Unit,
    onOpen: () -> Unit,
) {
    val active = followUp?.active == true
    val waitingFor = followUp?.waitingFor?.takeIf { it.isNotBlank() } ?: task.materials.filter { !it.ready }.joinToString("、") { it.name }.ifBlank { "对方的回复" }
    val next = followUp?.nextContactAt
    val askedAt = followUp?.lastContactedAt
    DailyCard(contentPadding = PaddingValues(18.dp), onClick = onOpen) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Rounded.HourglassEmpty, tone = DailyTone.Ochre, size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleLarge)
                    Text("在等：$waitingFor", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill("等待中", tone = DailyTone.Ochre)
            }
            val line = when {
                active && next != null -> "约好 ${next.monthDayTime()} 跟进 · 下一步：${task.nextAction ?: "问一下进度"}"
                !active && askedAt != null -> "已在 ${askedAt.monthDayTime()} 问过一次，仍在等 · 别把跟进当办结"
                else -> "还没约跟进 · 下一步：${task.nextAction ?: "问一下进度"}"
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(task.deadlineLabel(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (active) {
            QuietAction("已问过，继续等", onAsk, Modifier.weight(1f))
        } else {
            QuietAction("明天 11:00 再问", onScheduleNext, Modifier.weight(1f))
        }
        PrimaryAction(if (task.title.contains("报销")) "已收到发票" else "材料已收到", onReceive, Modifier.weight(1f))
    }
}

@Composable
private fun OtherTaskCard(task: Task, state: AppUiState, onOpen: () -> Unit) {
    val proposal = state.taskProposals[task.id]
    val block = state.blocks.firstOrNull { it.taskId == task.id && it.kind == BlockKind.TASK }
    val plannableToday = task.isTodayPlannable(state.today)
    val suggestedStart = proposal?.suggestedStart
    val suggestedEnd = proposal?.suggestedEnd
    val statusLine = when {
        task.deferred -> "暂待处理 · 仍保留在收件箱里"
        !plannableToday -> "到 ${task.deadline?.monthDay() ?: "当天"} 再安排 · 现在可以先补条件或提前完成"
        block != null -> "已安排 ${block.start.hhmm()}–${block.end.hhmm()}"
        proposal?.status == ScheduleStatus.READY && suggestedStart != null -> "建议 ${suggestedStart.hhmm()}–${suggestedEnd?.hhmm()}"
        proposal?.status == ScheduleStatus.NEEDS_INFO -> "待补：${proposal.missingInfo.joinToString("、")}"
        proposal?.status == ScheduleStatus.INFEASIBLE -> proposal.reasons.firstOrNull() ?: "需要再核对时间"
        else -> task.nextAction ?: "待安排"
    }
    DailyCard(onClick = onOpen, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp), shape = RoundedCornerShape(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(
                icon = if (task.title.contains("快递") || task.title.contains("取")) Icons.Rounded.Inventory2 else Icons.Rounded.Event,
                tone = if (task.deferred) DailyTone.Neutral else DailyTone.Pine,
                size = 38.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (task.deferred) StatusPill("暂待处理", tone = DailyTone.Neutral)
                }
                Spacer(Modifier.height(2.dp))
                Text(task.deadlineLabel(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = "打开", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TodayStatusCard(state: AppUiState, onOpenRhythm: () -> Unit, onOpenSettings: () -> Unit) {
    val mode = state.rhythm.modeFor(state.today)
    val cap = state.rhythm.optionalCapFor(mode)
    val reminderLine = when {
        state.notificationsAllowed -> "系统通知已开启"
        state.prefs.demoMode -> "仅首页 / 应用内提示（系统通知未开启）"
        else -> "仅首页提示（系统通知未开启）"
    }
    DailyCard(contentPadding = PaddingValues(0.dp)) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenRhythm).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBubble(Icons.Rounded.Spa, tone = DailyTone.Pine, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("今天的节奏：${AppViewModel.modeLabel(mode)}", style = MaterialTheme.typography.titleSmall)
                    Text("可选事项上限 $cap 件；硬截止和锁定安排照常保留。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("调整", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Hairline(Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBubble(Icons.Rounded.NotificationsNone, tone = if (state.notificationsAllowed) DailyTone.Pine else DailyTone.Ochre, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("提醒：$reminderLine", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (state.prefs.demoMode) "演示模式下，推进演示时钟到点时触发；到期与待办始终保留在首页。"
                        else "只在你亲自约定的时刻提醒；划掉通知不会结束任务。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactSourceDialog(task: Task, onDismiss: () -> Unit, onCopy: (String) -> Unit) {
    val original = task.sourceText?.takeIf { it.isNotBlank() }
        ?: task.evidence.joinToString("\n") { it.quote }.takeIf { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (task.title.contains("相机")) "联系器材室" else "联系对方") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (original != null) "原通知没有留电话。这是收下的原句，可以复制后到群里查找或发给对方。"
                    else "原文已经删除，只保留了确认过的字段。可以先在收件箱里按标题找回这件事。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (original != null) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                    ) { Text("“$original”", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        confirmButton = {
            if (original != null) {
                TextButton(onClick = { onCopy(original); onDismiss() }) { Text("复制原句") }
            }
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun NewPromiseDialog(
    task: Task,
    now: LocalDateTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalDateTime, String) -> Unit,
) {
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
                Text(
                    "如果对方同意了一个新时间，把它记在这里。原截止仍留在变更记录里，不会假装从没发生过。",
                    style = MaterialTheme.typography.bodyMedium,
                )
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
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(120) },
                    label = { Text("对方怎么说（可选）") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                if (task.title.contains("相机")) {
                    Text("例：器材室说 17:30 前到 B203 还可以还。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid) onConfirm(now.toLocalDate().atTime(parsedTime!!), note) }, enabled = valid) { Text("记下新约定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
