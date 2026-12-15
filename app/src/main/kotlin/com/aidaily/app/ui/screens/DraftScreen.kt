package com.aidaily.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.aidaily.app.data.ReminderOptions
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.DraftReview
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.hhmm
import com.aidaily.app.ui.monthDay
import com.aidaily.app.ui.monthDayTime
import com.aidaily.app.ui.components.BackHeader
import com.aidaily.app.ui.components.SourceEvidenceDialog
import com.aidaily.app.ui.components.showDatePicker
import com.aidaily.app.ui.components.showTimePicker
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Evidence
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.Material
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.TaskScheduleProposal
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailyEmptyState
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.NoticeBanner
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SelectableChoice
import com.aidaily.core.ui.components.StatusPill
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    draftId: String,
    onBack: () -> Unit,
    onOpenManual: (String) -> Unit,
    onOpenTask: (String) -> Unit,
) {
    val draft = state.drafts.firstOrNull { it.id == draftId }
    val review = state.review(draftId)
    if (draft == null || review == null) {
        Scaffold(
            topBar = { BackHeader("核对收下的事", onBack) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            DailyEmptyState(
                icon = Icons.Rounded.Inventory2,
                title = "这份草稿已经不在了",
                body = "也许已经收下、丢弃，或在重置演示时被清理了。回收件箱看看其他事。",
                modifier = Modifier.padding(padding),
                action = { PrimaryAction("返回收件箱", onBack) },
            )
        }
        return
    }

    val candidates = review.candidates
    val selectedMine = candidates.filter { it.selection == CandidateSelection.MINE }
    val adoptCandidate = selectedMine.singleOrNull()
    val adoptPreview = adoptCandidate?.let { review.previews[it.id] }
    val allFinished = candidates.isNotEmpty() && candidates.all {
        it.selection == CandidateSelection.CONFIRMED || it.selection == CandidateSelection.DISCARD
    }
    val pendingCount = candidates.count { it.selection != CandidateSelection.CONFIRMED && it.selection != CandidateSelection.DISCARD }

    var evidenceCandidate by remember { mutableStateOf<Candidate?>(null) }
    var evidenceQuote by remember { mutableStateOf<String?>(null) }
    var editingCandidate by remember { mutableStateOf<Candidate?>(null) }
    var editingLineIndex by remember { mutableStateOf<Int?>(null) }
    var dateAcknowledged by rememberSaveable(draftId) { mutableStateOf(false) }
    var rawTextInput by rememberSaveable(draftId) { mutableStateOf("") }
    var reminderPlan by rememberSaveable(draftId) { mutableStateOf(true) }
    var reminderLatest by rememberSaveable(draftId) { mutableStateOf(true) }
    var pendingReminderOptions by remember { mutableStateOf<ReminderOptions?>(null) }
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshSystemCapabilities()
        val options = pendingReminderOptions
        pendingReminderOptions = null
        if (options != null && adoptCandidate != null) {
            viewModel.confirmDraft(draftId, adoptCandidate.id, options)
        }
    }

    val needsDatePrompt = draft.sourceSentAt == null && !dateAcknowledged && candidates.any { candidate ->
        ConfirmationField.SOURCE_SENT_AT in candidate.needsConfirmation ||
            (candidate.deadline == null && !candidate.deadlineText.isNullOrBlank())
    }

    val startAdopt = {
        val candidate = adoptCandidate
        val preview = adoptPreview
        if (candidate != null && preview != null && preview.status == ScheduleStatus.READY) {
            val options = ReminderOptions(planDeparture = reminderPlan, latestDeparture = reminderLatest)
            val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            if ((reminderPlan || reminderLatest) && needsPermission) {
                pendingReminderOptions = options
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.confirmDraft(draftId, candidate.id, options)
            }
        }
    }

    val showBottomBar = candidates.isNotEmpty()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackHeader(
                title = if (candidates.isEmpty()) "整理收下的内容" else "核对收下的事",
                subtitle = draft.sourceLabel,
                onBack = onBack,
                actions = {
                    if (candidates.isNotEmpty()) {
                        TextButton(onClick = onBack) { Text("稍后") }
                    }
                },
            )
        },
        bottomBar = {
            if (showBottomBar) {
                DraftBottomBar(
                    state = state,
                    draft = draft,
                    review = review,
                    selectedMine = selectedMine,
                    adoptCandidate = adoptCandidate,
                    preview = adoptPreview,
                    allFinished = allFinished,
                    pendingCount = pendingCount,
                    reminderPlan = reminderPlan,
                    reminderLatest = reminderLatest,
                    onReminderPlan = { reminderPlan = it },
                    onReminderLatest = { reminderLatest = it },
                    onAdopt = startAdopt,
                    onSaveOnly = { viewModel.confirmDraft(draftId, null) },
                    onBack = onBack,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SourceOverviewCard(
                    draft = draft,
                    attentionCount = candidates.count { it.needsConfirmation.isNotEmpty() },
                    onDismissNotice = viewModel::dismissExtractionNotice,
                    extractionNotice = state.extractionNotice,
                )
            }

            if (draft.attachmentPath != null) {
                item {
                    AsyncImage(
                        model = File(draft.attachmentPath),
                        contentDescription = "收下的截图",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
            }

            if (needsDatePrompt) {
                item {
                    NoticeBanner(
                        title = "这条消息是哪天发的？",
                        body = "截图可能裁掉了发出日期。相对日期要按原消息日期来算，不能按今天算。选好后，『明天』才会落到具体日期。",
                        tone = DailyTone.Ochre,
                        icon = Icons.Rounded.Info,
                        action = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = {
                                        showDatePicker(
                                            context = context,
                                            initial = draft.receivedAt.toLocalDate().minusDays(1),
                                        ) { date ->
                                            dateAcknowledged = true
                                            viewModel.setDraftSourceSentAt(draftId, date)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) { Text("选择消息日期") }
                                TextButton(
                                    onClick = {
                                        dateAcknowledged = true
                                        viewModel.setDraftSourceSentAt(draftId, null)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) { Text("日期待定") }
                            }
                        },
                    )
                }
            }

            if (candidates.isEmpty()) {
                item {
                    if (state.ocrBusyDraftId == draftId) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("正在看这张图", style = MaterialTheme.typography.titleLarge)
                            MutedText("本机识字不会上传图片。读完后，你可以只勾选要交给 AI 的几行。")
                        }
                    } else if (draft.lines.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("选要用的文字", style = MaterialTheme.typography.titleLarge)
                            MutedText("只有勾选的行才会交给 AI；图片本身不会上传。选错了可以取消勾选，也可以点每一行右侧的笔修改。")
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("这张图里还没有文字", style = MaterialTheme.typography.titleLarge)
                            MutedText("可以重试本机识字，也可以自己输入或粘贴原文，再让 AI 整理。")
                        }
                    }
                }
                if (state.ocrBusyDraftId == draftId) {
                    item {
                        DailyCard(contentPadding = PaddingValues(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("正在本机识字", style = MaterialTheme.typography.titleSmall)
                                    Text("ML Kit 中文模型在手机上运行，不需要网络。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (draft.lines.isNotEmpty()) {
                    items(draft.lines, key = { "line-${it.index}" }) { line ->
                        DailyCard(
                            onClick = { viewModel.toggleDraftLineSelected(draftId, line.index) },
                            containerColor = if (line.selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = line.selected,
                                    onCheckedChange = { viewModel.toggleDraftLineSelected(draftId, line.index) },
                                )
                                Text(
                                    line.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                                )
                                IconButton(onClick = { editingLineIndex = line.index }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "修改这一行", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    item {
                        DailyCard(contentPadding = PaddingValues(12.dp), containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("只发送勾选文字和日期等必要信息；不会发送图片、完整聊天记录或未选中的行。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryAction(
                                text = if (state.extractingDraftId == draftId) "正在整理…" else "用 AI 整理所选文字",
                                onClick = { viewModel.runExtraction(draftId) },
                                enabled = state.extractingDraftId == null && draft.selectedLines.isNotEmpty() && state.prefs.aiEnabled,
                                modifier = Modifier.fillMaxWidth(),
                                icon = Icons.Rounded.AutoAwesome,
                            )
                            if (!state.prefs.aiEnabled) {
                                Text("AI 整理已在设置里关闭。可以手动成单，或到设置里重新开启。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuietAction("手动记一条", { onOpenManual(draft.selectedText) }, Modifier.weight(1f))
                                QuietAction("先放回收件箱", onBack, Modifier.weight(1f))
                            }
                        }
                    }
                } else if (state.ocrBusyDraftId != draftId) {
                    item {
                        DailyCard(contentPadding = PaddingValues(16.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("文字可以手改，也可以直接输入", style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(
                                    value = rawTextInput,
                                    onValueChange = { rawTextInput = it.take(2000) },
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = { Text("粘贴或输入通知原文，例如：明天 18:00 前归还相机…") },
                                    minLines = 3,
                                    maxLines = 6,
                                )
                                PrimaryAction(
                                    text = "保存这段文字",
                                    onClick = { viewModel.setDraftRawText(draftId, rawTextInput) },
                                    enabled = rawTextInput.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (draft.attachmentPath != null) {
                                        QuietAction("重试识字", { viewModel.retryOcr(draftId) }, Modifier.weight(1f), icon = Icons.Rounded.Refresh)
                                    }
                                    QuietAction("手动记一条", { onOpenManual("") }, Modifier.weight(1f))
                                }
                                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("先放回收件箱，稍后再看") }
                            }
                        }
                    }
                }
            } else {
                item {
                    Text("逐项核对，再决定收哪一件", style = MaterialTheme.typography.titleLarge)
                    MutedText("每个候选都是独立的行动；不选的行不会建任务。日期、谁来做、用时都还改得动。")
                }
                items(candidates, key = { "candidate-${it.id}" }) { candidate ->
                    CandidateCard(
                        candidate = candidate,
                        draft = draft,
                        now = state.now,
                        onSelection = { selection -> viewModel.setCandidateSelection(candidate.id, selection) },
                        onEvidence = { quote ->
                            evidenceCandidate = candidate
                            evidenceQuote = quote
                        },
                        onEdit = { editingCandidate = candidate },
                        onToggleMaterial = { index -> viewModel.toggleMaterialReady(candidate.id, index) },
                        onAdjustMinutes = { field, delta -> viewModel.adjustCandidateMinutes(candidate.id, field, delta) },
                        onOpenTask = onOpenTask,
                    )
                }
                if (pendingCount > 0) {
                    item {
                        MutedText("先放着的候选会留在草稿里，下次还能继续核对；丢弃的不会建任务。")
                    }
                }
            }
        }
    }

    evidenceCandidate?.let { candidate ->
        SourceEvidenceDialog(
            draft = draft,
            candidate = candidate,
            highlightQuote = evidenceQuote,
            onDismiss = { evidenceCandidate = null; evidenceQuote = null },
        )
    }

    editingCandidate?.let { candidate ->
        CandidateEditSheet(
            candidate = candidate,
            today = state.today,
            onDismiss = { editingCandidate = null },
            onSave = { title, owner, location, deadline, precision, windowStart, windowEnd ->
                viewModel.saveCandidateEdits(candidate.id, title, owner, location, deadline, precision, windowStart, windowEnd)
                editingCandidate = null
            },
        )
    }

    editingLineIndex?.let { index ->
        val line = draft.lines.firstOrNull { it.index == index }
        if (line != null) {
            LineEditDialog(
                initial = line.text,
                onDismiss = { editingLineIndex = null },
                onSave = { newText ->
                    viewModel.updateDraftLineText(draftId, index, newText)
                    editingLineIndex = null
                },
            )
        }
    }
}

@Composable
private fun SourceOverviewCard(
    draft: SourceDraft,
    attentionCount: Int,
    extractionNotice: String?,
    onDismissNotice: () -> Unit,
) {
    DailyCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Rounded.Inventory2, tone = DailyTone.Ochre, size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(draft.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        buildString {
                            append(draft.sourceLabel)
                            append(" · 收下于 ${draft.receivedAt.monthDayTime()}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (draft.isDemo) StatusPill("演示数据", tone = DailyTone.Ochre)
            }
            val sent = draft.sourceSentAt
            if (sent != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Event, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (sent.hour == 0 && sent.minute == 0) "原消息日期：${sent.monthDay()}（只记日期）"
                        else "原消息日期：${sent.monthDayTime()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (attentionCount > 0) {
                        Spacer(Modifier.weight(1f))
                        StatusPill("$attentionCount 项待核对", tone = DailyTone.Ochre)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("原消息发出日期：待定（未从截图里找到）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (extractionNotice != null) {
                val isWarning = extractionNotice.contains("不可用") || extractionNotice.contains("没有") || extractionNotice.contains("失败") || extractionNotice.contains("关闭")
                NoticeBanner(
                    title = extractionNotice,
                    tone = if (isWarning) DailyTone.Terracotta else DailyTone.Pine,
                    icon = if (isWarning) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
                    action = {
                        TextButton(onClick = onDismissNotice, contentPadding = PaddingValues(0.dp)) { Text("知道了") }
                    },
                )
            }
        }
    }
}

@Composable
private fun CandidateCard(
    candidate: Candidate,
    draft: SourceDraft,
    now: LocalDateTime,
    onSelection: (CandidateSelection) -> Unit,
    onEvidence: (String?) -> Unit,
    onEdit: () -> Unit,
    onToggleMaterial: (Int) -> Unit,
    onAdjustMinutes: (String, Int) -> Unit,
    onOpenTask: (String) -> Unit,
) {
    val confirmed = candidate.selection == CandidateSelection.CONFIRMED
    val windowStart = candidate.windowStart
    val windowEnd = candidate.windowEnd
    DailyCard(contentPadding = PaddingValues(18.dp), shape = RoundedCornerShape(24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (confirmed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("已收下", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.weight(1f))
                    val taskId = candidate.taskId
                    if (taskId != null) {
                        TextButton(onClick = { onOpenTask(taskId) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("看任务")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectableChoice(
                        text = "是我的",
                        selected = candidate.selection == CandidateSelection.MINE,
                        onClick = { onSelection(CandidateSelection.MINE) },
                        modifier = Modifier.weight(1f),
                    )
                    SelectableChoice(
                        text = "先放着",
                        selected = candidate.selection == CandidateSelection.LATER || candidate.selection == CandidateSelection.UNDECIDED,
                        onClick = { onSelection(CandidateSelection.LATER) },
                        modifier = Modifier.weight(1f),
                        tone = DailyTone.Ochre,
                    )
                    SelectableChoice(
                        text = "丢弃",
                        selected = candidate.selection == CandidateSelection.DISCARD,
                        onClick = { onSelection(CandidateSelection.DISCARD) },
                        modifier = Modifier.weight(1f),
                        tone = DailyTone.Terracotta,
                    )
                }
            }

            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        candidate.title.ifBlank { "待确认事项" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium,
                    )
                    val owner = candidate.owner
                    if (owner != null && owner != "我") {
                        Spacer(Modifier.height(3.dp))
                        StatusPill("这件事是「$owner」的", tone = DailyTone.Ochre)
                    }
                }
                if (!confirmed) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, contentDescription = "修改识别", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FieldLine(
                    label = "哪天到期",
                    value = candidate.deadlineLabel(),
                    supporting = candidate.deadlineText?.takeIf { it.isNotBlank() && it != candidate.deadlineLabel() }?.let { "原句：$it" },
                    evidence = candidate.evidence.firstOrNull { it.field == EvidenceField.DEADLINE }?.quote,
                    onEvidence = onEvidence,
                )
                FieldLine(
                    label = "办理窗口",
                    value = if (windowStart != null && windowEnd != null) {
                        "${windowStart.hhmm()}–${windowEnd.hhmm()}"
                    } else "未提供，先核实",
                    evidence = candidate.evidence.firstOrNull { it.field == EvidenceField.WINDOW }?.quote,
                    onEvidence = onEvidence,
                )
                FieldLine(
                    label = "地点",
                    value = candidate.location ?: "未填写",
                    evidence = candidate.evidence.firstOrNull { it.field == EvidenceField.LOCATION }?.quote,
                    onEvidence = onEvidence,
                )
                FieldLine(
                    label = "谁来做",
                    value = candidate.owner ?: "我（默认）",
                    evidence = candidate.evidence.firstOrNull { it.field == EvidenceField.OWNER }?.quote,
                    onEvidence = onEvidence,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("要带什么（由你确认是否备齐）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (candidate.materials.isEmpty()) {
                    Text("没有从原文里识别到材料；如有，点右上角补上。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    candidate.materials.forEachIndexed { index, material ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !confirmed) { onToggleMaterial(index) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = material.ready, onCheckedChange = { if (!confirmed) onToggleMaterial(index) }, enabled = !confirmed)
                            Text(material.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            if (!material.ready) StatusPill("未备齐", tone = DailyTone.Ochre)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("路上与办理用时", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text("这些不是 AI 猜的，是你确认的数", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DurationStepper(
                        label = "步行",
                        value = candidate.walkMinutes,
                        onMinus = { onAdjustMinutes("walk", -1) },
                        onPlus = { onAdjustMinutes("walk", 1) },
                        enabled = !confirmed,
                        modifier = Modifier.weight(1f),
                    )
                    DurationStepper(
                        label = "排队",
                        value = candidate.queueMinutes,
                        onMinus = { onAdjustMinutes("queue", -1) },
                        onPlus = { onAdjustMinutes("queue", 1) },
                        enabled = !confirmed,
                        modifier = Modifier.weight(1f),
                    )
                    DurationStepper(
                        label = "办理",
                        value = candidate.handlingMinutes,
                        onMinus = { onAdjustMinutes("handling", -1) },
                        onPlus = { onAdjustMinutes("handling", 1) },
                        enabled = !confirmed,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onEvidence(null) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("原句与依据")
                    if (candidate.evidence.isNotEmpty()) {
                        Spacer(Modifier.width(4.dp))
                        Text("${candidate.evidence.size}")
                    }
                }
                Spacer(Modifier.weight(1f))
                if (!confirmed && candidate.needsConfirmation.isNotEmpty()) {
                    StatusPill("有字段待核对", tone = DailyTone.Ochre)
                }
            }
        }
    }
}

@Composable
private fun FieldLine(
    label: String,
    value: String,
    supporting: String? = null,
    evidence: String?,
    onEvidence: (String?) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (evidence != null) Modifier.clickable { onEvidence(evidence) } else Modifier)
            .padding(vertical = 5.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(68.dp).padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (supporting != null && supporting != value) {
                Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (evidence != null) {
            Text("原句", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp, start = 6.dp))
        }
    }
}

@Composable
private fun DurationStepper(
    label: String,
    value: Int?,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onMinus, enabled = enabled, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Remove, contentDescription = "减少$label", modifier = Modifier.size(16.dp))
            }
            Text(if (value == null) "—" else "$value′", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(32.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(onClick = onPlus, enabled = enabled, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = "增加$label", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun DraftBottomBar(
    state: AppUiState,
    draft: SourceDraft,
    review: DraftReview,
    selectedMine: List<Candidate>,
    adoptCandidate: Candidate?,
    preview: TaskScheduleProposal?,
    allFinished: Boolean,
    pendingCount: Int,
    reminderPlan: Boolean,
    reminderLatest: Boolean,
    onReminderPlan: (Boolean) -> Unit,
    onReminderLatest: (Boolean) -> Unit,
    onAdopt: () -> Unit,
    onSaveOnly: () -> Unit,
    onBack: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Hairline()
            if (state.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
            }
            when {
                selectedMine.isEmpty() -> {
                    if (allFinished) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("这份草稿已经处理完。", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            PrimaryAction("返回", onBack)
                        }
                    } else {
                        Text(
                            if (pendingCount > 0) "先为要收下的事项选「是我的」；剩下的可以继续先放着。" else "没有要收下的事项。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        QuietAction("放回收件箱", onBack, Modifier.fillMaxWidth())
                    }
                }
                selectedMine.size > 1 -> {
                    Text("将收下 ${selectedMine.size} 件待办；策略先都存为待办，到详情里再分别安排。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PrimaryAction("收下 ${selectedMine.size} 件待办", onSaveOnly, Modifier.fillMaxWidth(), enabled = !state.busy, icon = Icons.Rounded.ArrowForward)
                }
                adoptCandidate != null && preview?.status == ScheduleStatus.READY && preview.suggestedStart != null && preview.suggestedEnd != null -> {
                    val start = preview.suggestedStart!!
                    val end = preview.suggestedEnd!!
                    val latest = preview.latestDeparture
                    val latestLabel = latest?.let {
                        if (adoptCandidate.deadlinePrecision == DeadlinePrecision.DATE) "${it.monthDay()} 当天" else it.hhmm()
                    }
                    val materials = adoptCandidate.materials.takeIf { it.isNotEmpty() }?.joinToString("、") { it.name }
                    val summary = listOfNotNull(
                        latestLabel?.let { "最晚 $it 出发" },
                        adoptCandidate.location,
                        materials?.let { "带$it" },
                    ).joinToString(" · ")
                    Text(summary.ifBlank { "建议 ${start.hhmm()}–${end.hhmm()}" }, style = MaterialTheme.typography.titleMedium)
                    Text(
                        preview.reasons.firstOrNull() ?: "建议 ${start.hhmm()}–${end.hhmm()}，出发前再核对材料。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("计划出发时提醒", style = MaterialTheme.typography.bodySmall)
                            Text(start.hhmm(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = reminderPlan, onCheckedChange = onReminderPlan)
                    }
                    if (latest != null && latest.isAfter(state.now)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("最晚出发前提醒", style = MaterialTheme.typography.bodySmall)
                                Text(latest.hhmm(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = reminderLatest, onCheckedChange = onReminderLatest)
                        }
                    }
                    val anyReminder = reminderPlan || (latest != null && reminderLatest)
                    Text(
                        if (!state.notificationsAllowed && anyReminder) "系统通知未开启：到点仍会在首页保留提示，可在设置里开启通知。"
                        else if (anyReminder) "提醒只在本机；出发前可撤销或调整，旧提醒会失效。"
                        else "未选择提醒，只在首页显示。",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!state.notificationsAllowed && anyReminder) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrimaryAction(
                        text = "采用 ${start.hhmm()}–${end.hhmm()}",
                        onClick = onAdopt,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.busy,
                        icon = Icons.Rounded.CheckCircle,
                    )
                    TextButton(onClick = onSaveOnly, modifier = Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy) {
                        Text("仅存为待办，稍后安排")
                    }
                }
                else -> {
                    val summary = when {
                        preview == null -> "还不能预览安排"
                        preview.status == ScheduleStatus.NEEDS_INFO -> "还差：${preview.missingInfo.joinToString("、")}。先存为待办，补齐后再算最晚出发。"
                        preview.status == ScheduleStatus.INFEASIBLE -> preview.reasons.firstOrNull() ?: "现在来不及，先存为待办再调整条件。"
                        else -> "时间条件有变化，先存为待办；回到收件箱后可以重新核对。"
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium)
                    PrimaryAction(
                        text = "先存为待办",
                        onClick = onSaveOnly,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.busy,
                        icon = Icons.Rounded.CheckCircle,
                    )
                    TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("再核对一下") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CandidateEditSheet(
    candidate: Candidate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        owner: String?,
        location: String?,
        deadline: LocalDateTime?,
        precision: DeadlinePrecision,
        windowStart: LocalDateTime?,
        windowEnd: LocalDateTime?,
    ) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(candidate.id) { mutableStateOf(candidate.title) }
    var owner by remember(candidate.id) { mutableStateOf(candidate.owner.orEmpty()) }
    var location by remember(candidate.id) { mutableStateOf(candidate.location.orEmpty()) }
    var deadlineMode by remember(candidate.id) {
        mutableStateOf(
            when {
                candidate.deadline == null -> "NONE"
                candidate.deadlinePrecision == DeadlinePrecision.DATE -> "DATE"
                else -> "TIME"
            },
        )
    }
    var deadlineDate by remember(candidate.id) {
        mutableStateOf(candidate.deadline?.toLocalDate() ?: candidate.deadlineText?.let { today.plusDays(1) } ?: today)
    }
    var deadlineTime by remember(candidate.id) {
        mutableStateOf(candidate.deadline?.toLocalTime() ?: LocalTime.of(18, 0))
    }
    var hasWindow by remember(candidate.id) { mutableStateOf(candidate.windowStart != null && candidate.windowEnd != null) }
    var windowStart by remember(candidate.id) { mutableStateOf(candidate.windowStart?.toLocalTime() ?: LocalTime.of(16, 0)) }
    var windowEnd by remember(candidate.id) { mutableStateOf(candidate.windowEnd?.toLocalTime() ?: LocalTime.of(17, 0)) }
    var error by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                .navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("修改识别", style = MaterialTheme.typography.headlineSmall)
            MutedText("只有你确认的字段才会写入任务。拿不准的日期可以选“未设”，之后再补。")
            OutlinedTextField(value = title, onValueChange = { title = it.take(40) }, label = { Text("做什么") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = owner, onValueChange = { owner = it.take(24) }, label = { Text("谁来做（留空视为我）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = location, onValueChange = { location = it.take(40) }, label = { Text("地点") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("到期", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectableChoice("未设", deadlineMode == "NONE", { deadlineMode = "NONE" }, Modifier.weight(1f))
                SelectableChoice("仅日期", deadlineMode == "DATE", { deadlineMode = "DATE" }, Modifier.weight(1f), DailyTone.Ochre)
                SelectableChoice("具体时间", deadlineMode == "TIME", { deadlineMode = "TIME" }, Modifier.weight(1f))
            }
            if (deadlineMode != "NONE") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction(
                        text = deadlineDate.monthDay() + " · " + deadlineDate.dateHeading().substringAfter("· "),
                        onClick = { showDatePicker(context, deadlineDate) { deadlineDate = it } },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Event,
                    )
                    if (deadlineMode == "TIME") {
                        QuietAction(
                            text = deadlineTime.hhmm(),
                            onClick = { showTimePicker(context, deadlineTime) { deadlineTime = it } },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Event,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("有办理窗口", style = MaterialTheme.typography.titleSmall)
                    Text("例如窗口 16:00–17:00；窗口关闭可能早于截止。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = hasWindow, onCheckedChange = { hasWindow = it })
            }
            if (hasWindow) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    QuietAction(if (windowStart.hour < 10) "0${windowStart.hour}:${windowStart.minute.toString().padStart(2, '0')}" else "${windowStart.hour}:${windowStart.minute.toString().padStart(2, '0')}", { showTimePicker(context, windowStart) { windowStart = it } }, Modifier.weight(1f))
                    Text("到", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    QuietAction(if (windowEnd.hour < 10) "0${windowEnd.hour}:${windowEnd.minute.toString().padStart(2, '0')}" else "${windowEnd.hour}:${windowEnd.minute.toString().padStart(2, '0')}", { showTimePicker(context, windowEnd) { windowEnd = it } }, Modifier.weight(1f))
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            PrimaryAction(
                text = "保存修改",
                onClick = {
                    when {
                        title.isBlank() -> error = "“做什么”不能空着。"
                        deadlineMode != "NONE" && hasWindow && !windowEnd.isAfter(windowStart) -> error = "窗口结束时间要晚于开始时间。"
                        else -> {
                            error = null
                            val deadline = when (deadlineMode) {
                                "NONE" -> null
                                "DATE" -> deadlineDate.atTime(23, 59)
                                else -> deadlineDate.atTime(deadlineTime)
                            }
                            val precision = when (deadlineMode) {
                                "NONE" -> DeadlinePrecision.NONE
                                "DATE" -> DeadlinePrecision.DATE
                                else -> DeadlinePrecision.DATE_TIME
                            }
                            val anchor = deadlineDate
                            val start = if (hasWindow) anchor.atTime(windowStart) else null
                            val end = if (hasWindow) anchor.atTime(windowEnd) else null
                            onSave(title, owner, location, deadline, precision, start, end)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            MutedText("如果这几个字段都不确定，可以先返回选「先放着」，或只保存待办，之后再补。")
        }
    }
}

@Composable
private fun LineEditDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改这一行") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("改完只会更新本机草稿；下一行不必一起改。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = text, onValueChange = { text = it.take(300) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text); onDismiss() }, enabled = text.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
