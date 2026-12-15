package com.aidaily.app.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aidaily.app.AppContainer
import com.aidaily.app.data.AppPreferences
import com.aidaily.app.data.ConfirmDraftRequest
import com.aidaily.app.data.DataSnapshot
import com.aidaily.app.data.DemoSeeder
import com.aidaily.app.data.FixedBlockInput
import com.aidaily.app.data.ManualTaskInput
import com.aidaily.app.data.ReminderOptions
import com.aidaily.app.data.mapExtractionResponse
import com.aidaily.app.domain.RelativeDates
import com.aidaily.app.domain.deriveDraftStatus
import com.aidaily.app.domain.effectiveCloseOrNull
import com.aidaily.app.domain.isOptionalByRhythm
import com.aidaily.app.domain.isTodayPlannable
import com.aidaily.app.domain.toTask
import com.aidaily.app.reminder.DemoDelivery
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.ExtractionState
import com.aidaily.core.model.RhythmMode
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.network.ExtractionClient
import com.aidaily.core.network.ExtractionRequest
import com.aidaily.core.network.ExtractionResult
import com.aidaily.core.scheduling.ReplanProposal
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.TaskScheduleProposal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private data class Overlay(
    val pendingReplan: PendingReplan? = null,
    val message: UiMessage? = null,
    val busy: Boolean = false,
    val ocrBusyDraftId: String? = null,
    val extractingDraftId: String? = null,
    val extractionNotice: String? = null,
    val aiHealth: AiHealth = AiHealth.Unknown,
    val demoDeliveries: List<DemoDelivery> = emptyList(),
    val notificationsAllowed: Boolean = false,
    val exactAlarmsAllowed: Boolean = false,
)

private data class FocusCandidate(
    val task: Task,
    val block: ScheduleBlock?,
    val conflict: TaskConflict?,
    val urgency: LocalDateTime,
)

class AppViewModel(private val container: AppContainer) : ViewModel() {
    private val repository = container.repository
    private val preferences = container.preferences

    private val _state = MutableStateFlow(AppUiState())
    val state = _state.asStateFlow()

    private val _navigation = MutableSharedFlow<AppNavigation>(extraBufferCapacity = 8)
    val navigation = _navigation.asSharedFlow()

    private val overlay = MutableStateFlow(Overlay())
    private val ticker = MutableStateFlow(LocalDateTime.now())
    private val operationMutex = Mutex()
    private val messageIds = AtomicLong(0)

    init {
        viewModelScope.launch {
            container.ensureInitialized()
            combine(
                repository.snapshot,
                preferences.preferences,
                ticker,
                overlay,
            ) { data, prefs, tick, ui ->
                buildState(data, prefs, tick, ui)
            }.collect { _state.value = it }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(30_000)
                ticker.value = LocalDateTime.now()
            }
        }
        viewModelScope.launch {
            container.ensureInitialized()
            refreshSystemCapabilities()
            runCatching { reconcileReminders() }
        }
    }

    // ------------------------------------------------------------------
    // 状态组合与派生：UI 只读状态，所有“现在还来不来得及”的判断来自排程器
    // ------------------------------------------------------------------

    private fun nowFor(prefs: AppPreferences, tickerNow: LocalDateTime = LocalDateTime.now()): LocalDateTime =
        if (prefs.demoMode) {
            DemoSeeder.DEMO_DATE.atTime(prefs.demoMinute / 60, prefs.demoMinute % 60)
        } else {
            tickerNow
        }

    private fun currentNow(): LocalDateTime = nowFor(_state.value.prefs)

    private fun buildState(data: DataSnapshot, prefs: AppPreferences, tickerNow: LocalDateTime, ui: Overlay): AppUiState {
        val visible = if (prefs.demoMode) data else data.copy(
            drafts = data.drafts.filterNot { it.isDemo },
            candidates = data.candidates.filterNot { it.isDemo },
            tasks = data.tasks.filterNot { it.isDemo },
            followUps = data.followUps.filterNot { it.isDemo },
            blocks = data.blocks.filterNot { it.isDemo },
            adjustments = data.adjustments.filterNot { it.isDemo },
            events = data.events.filterNot { it.isDemo },
            reminders = data.reminders.filterNot { it.isDemo },
        )
        val now = nowFor(prefs, tickerNow)
        val today = now.toLocalDate()
        val rhythm = prefs.toRhythmPreferences(today)

        val reviews = visible.drafts
            .sortedByDescending { it.receivedAt }
            .map { draft ->
                val candidates = visible.candidates.filter { it.draftId == draft.id }.sortedBy { it.createdAt }
                val previews = candidates
                    .filter { it.selection == CandidateSelection.MINE }
                    .mapNotNull { candidate ->
                        val tempTask = candidate.toTask(draft, "preview-${candidate.id}", now)
                        val proposal = container.scheduling.planTask(tempTask, today, now, visible.blocks)
                        candidate.id to proposal
                    }.toMap()
                DraftReview(draft = draft, candidates = candidates, previews = previews)
            }

        val taskProposals = visible.tasks
            .filter { it.isActive }
            .associate { task ->
                val withoutOwn = visible.blocks.filterNot { it.taskId == task.id && it.kind == BlockKind.TASK }
                task.id to container.scheduling.planTask(task, today, now, withoutOwn)
            }

        val focus = computeTodayFocus(visible, reviews, taskProposals, now)
        return AppUiState(
            loaded = true,
            now = now,
            today = today,
            prefs = prefs,
            rhythm = rhythm,
            drafts = visible.drafts,
            candidates = visible.candidates,
            tasks = visible.tasks,
            followUps = visible.followUps,
            blocks = visible.blocks,
            adjustments = visible.adjustments,
            events = visible.events,
            reminders = visible.reminders,
            scheduleVersion = visible.scheduleVersion,
            draftReviews = reviews,
            taskProposals = taskProposals,
            todayFocus = focus,
            pendingReplan = ui.pendingReplan,
            message = ui.message,
            busy = ui.busy,
            ocrBusyDraftId = ui.ocrBusyDraftId,
            extractingDraftId = ui.extractingDraftId,
            extractionNotice = ui.extractionNotice,
            aiHealth = ui.aiHealth,
            notificationsAllowed = ui.notificationsAllowed,
            exactAlarmsAllowed = ui.exactAlarmsAllowed,
            demoDeliveries = ui.demoDeliveries,
        )
    }

    private fun computeTodayFocus(
        data: DataSnapshot,
        reviews: List<DraftReview>,
        proposals: Map<String, TaskScheduleProposal>,
        now: LocalDateTime,
    ): TodayFocus {
        val pendingDraft = data.drafts
            .filter { it.status == DraftStatus.NEEDS_REVIEW }
            .maxByOrNull { it.receivedAt }
        if (pendingDraft != null) {
            val count = reviews.firstOrNull { it.draft.id == pendingDraft.id }?.candidates?.size ?: 0
            return TodayFocus.ReviewDraft(pendingDraft, count)
        }
        val today = now.toLocalDate()
        val fixed = data.blocks.filter { it.date == today && it.kind != BlockKind.TASK }
        val candidates = mutableListOf<FocusCandidate>()
        val activeTodo = data.tasks.filter { it.status == TaskStatus.TODO && !it.deferred }
        for (task in activeTodo) {
            val ownBlocks = data.blocks.filter { it.taskId == task.id && it.kind == BlockKind.TASK && it.date == today }
            val relevant = task.deadline?.toLocalDate() == today ||
                task.windowEnd?.toLocalDate() == today ||
                ownBlocks.isNotEmpty()
            if (!relevant) continue
            val proposal = proposals[task.id] ?: continue
            if (proposal.status == ScheduleStatus.NEEDS_INFO && ownBlocks.isEmpty()) continue
            val block = ownBlocks.firstOrNull()
            val overlappingFixed = if (block != null) fixed.firstOrNull { it.start.isBefore(block.end) && it.end.isAfter(block.start) } else null
            val missed = block != null && !now.isBefore(block.end)
            val conflict: TaskConflict? = when {
                overlappingFixed != null -> {
                    val newStart = proposal.suggestedStart
                    val newEnd = proposal.suggestedEnd
                    val newRange = if (newStart != null && newEnd != null) {
                        "${newStart.hhmm()}–${newEnd.hhmm()}"
                    } else null
                    TaskConflict(
                        hasRepair = proposal.status == ScheduleStatus.READY,
                        earliestFinish = proposal.earliestFinishIfInfeasible,
                        overrunMinutes = proposal.overrunMinutes,
                        message = if (proposal.status == ScheduleStatus.READY && newRange != null) {
                            "新加的「${overlappingFixed.title}」占用了原时段，可以挪到 $newRange。"
                        } else {
                            proposal.reasons.firstOrNull() ?: "原时段与「${overlappingFixed.title}」冲突，已没有可行时段。"
                        },
                    )
                }
                proposal.status == ScheduleStatus.INFEASIBLE -> TaskConflict(
                    hasRepair = false,
                    earliestFinish = proposal.earliestFinishIfInfeasible,
                    overrunMinutes = proposal.overrunMinutes,
                    message = proposal.reasons.firstOrNull() ?: "按现在的条件，已经没有可行时段。",
                )
                missed -> TaskConflict(
                    hasRepair = proposal.status == ScheduleStatus.READY,
                    earliestFinish = proposal.earliestFinishIfInfeasible,
                    overrunMinutes = proposal.overrunMinutes,
                    message = "原定 ${block!!.start.hhmm()}–${block.end.hhmm()} 已经过去。" +
                        if (proposal.status == ScheduleStatus.READY && proposal.suggestedStart != null) {
                            val retryStart = proposal.suggestedStart!!
                            val retryEnd = proposal.suggestedEnd
                            "现在改做还来得及：${retryStart.hhmm()}–${retryEnd?.hhmm()}。"
                        } else {
                            proposal.reasons.firstOrNull().orEmpty()
                        },
                )
                else -> null
            }
            val urgency = proposal.latestDeparture ?: block?.end ?: proposal.effectiveClose ?: task.deadline ?: now
            candidates += FocusCandidate(task, block, conflict, urgency)
        }
        val chosen = candidates.sortedWith(
            compareBy<FocusCandidate> { it.urgency }.thenBy { if (it.conflict != null) 0 else 1 },
        ).firstOrNull() ?: return TodayFocus.Calm
        val proposal = proposals[chosen.task.id] ?: return TodayFocus.Calm
        return TodayFocus.TaskFocus(
            task = chosen.task,
            proposal = proposal,
            block = chosen.block,
            conflict = chosen.conflict,
            missed = chosen.block != null && !now.isBefore(chosen.block.end),
        )
    }

    // ------------------------------------------------------------------
    // 基础交互工具
    // ------------------------------------------------------------------

    private fun nextMessageId(): Long = messageIds.incrementAndGet()

    private fun setMessage(text: String, undoAdjustmentId: String? = null) {
        overlay.update {
            it.copy(message = UiMessage(nextMessageId(), text, undoAdjustmentId, if (undoAdjustmentId != null) "撤销" else null))
        }
    }

    private fun setMessageWithUndo(text: String, adjustmentId: String?) {
        if (adjustmentId == null) setMessage(text) else setMessage(text, adjustmentId)
    }

    fun dismissMessage(id: Long) {
        overlay.update { if (it.message?.id == id) it.copy(message = null) else it }
    }

    fun actOnMessage(id: Long) {
        val current = overlay.value.message ?: return
        if (current.id != id) return
        val undoId = current.undoAdjustmentId
        overlay.update { it.copy(message = null) }
        if (undoId != null) undoAdjustment(undoId)
    }

    private fun launchOp(busy: Boolean = true, block: suspend () -> Unit) {
        viewModelScope.launch {
            operationMutex.withLock {
                if (busy) overlay.update { it.copy(busy = true) }
                try {
                    block()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    setMessage("刚才的操作没有完成，数据仍然保留，请再试一次。")
                } finally {
                    if (busy) overlay.update { it.copy(busy = false) }
                }
            }
        }
    }

    private suspend fun reconcileReminders() {
        val prefs = preferences.preferences.first()
        val snapshot = repository.readSnapshot()
        val now = nowFor(prefs)
        val reminders = if (prefs.demoMode) snapshot.reminders else snapshot.reminders.filterNot { it.isDemo }
        val tasks = if (prefs.demoMode) snapshot.tasks else snapshot.tasks.filterNot { it.isDemo }
        container.reminderScheduler.reconcile(reminders, tasks, prefs.demoMode, now)
    }

    fun refreshSystemCapabilities() {
        overlay.update {
            it.copy(
                notificationsAllowed = container.notificationHelper.notificationsPermissionGranted(),
                exactAlarmsAllowed = container.reminderScheduler.canScheduleExactAlarms(),
            )
        }
    }

    // ------------------------------------------------------------------
    // 演示时钟与设置
    // ------------------------------------------------------------------

    fun setDemoMode(enabled: Boolean) {
        launchOp {
            if (enabled) {
                val snapshot = repository.readSnapshot()
                if (snapshot.tasks.none { it.isDemo } && snapshot.drafts.none { it.isDemo }) {
                    repository.seedDemo()
                }
                preferences.update { it.copy(demoMode = true, seededV1 = true, demoMinute = it.demoMinute.takeIf { m -> m in 0..1439 } ?: (8 * 60 + 10)) }
            } else {
                preferences.update { it.copy(demoMode = false) }
            }
            overlay.update { it.copy(pendingReplan = null, extractionNotice = null) }
            reconcileReminders()
            setMessage(if (enabled) "已进入演示情境：固定时钟与演示数据都会明确标注。" else "已切回真实时间；演示数据已隐藏，可在设置里清除。")
        }
    }

    fun setDemoTime(minutes: Int) {
        viewModelScope.launch {
            operationMutex.withLock {
                val prefs = preferences.preferences.first()
                val oldMinute = if (prefs.demoMode) prefs.demoMinute else null
                preferences.setDemoTime(minutes)
                val now = nowFor(prefs.copy(demoMode = true, demoMinute = minutes))
                val snapshot = repository.readSnapshot()
                val deliveries = container.reminderScheduler.deliverDemoReminders(
                    previousMinute = oldMinute,
                    currentMinute = minutes,
                    now = now,
                    reminders = snapshot.reminders,
                    tasks = snapshot.tasks,
                    blocks = snapshot.blocks,
                )
                overlay.update { current ->
                    current.copy(
                        pendingReplan = null,
                        demoDeliveries = deliveries,
                        message = deliveries.lastOrNull()?.let { delivery ->
                            UiMessage(
                                id = nextMessageId(),
                                text = "提醒：${delivery.title} · ${delivery.body}",
                            )
                        } ?: current.message,
                    )
                }
            }
        }
    }

    fun resetDemo() {
        launchOp {
            overlay.update { it.copy(pendingReplan = null, extractionNotice = null) }
            repository.seedDemo()
            preferences.update {
                it.copy(
                    demoMode = true,
                    seededV1 = true,
                    demoMinute = 8 * 60 + 10,
                    todayMode = null,
                    todayModeDate = null,
                )
            }
            reconcileReminders()
            setMessage("已重置演示：2026 年 12 月 10 日 周四 08:10。")
        }
    }

    fun clearDemoDataAndUseReal() {
        launchOp {
            repository.clearDemoData()
            preferences.update { it.copy(demoMode = false, seededV1 = true, todayMode = null, todayModeDate = null) }
            overlay.update { it.copy(pendingReplan = null, extractionNotice = null) }
            reconcileReminders()
            setMessage("已清除演示数据，改用真实日期与时间。")
        }
    }

    fun clearAllData() {
        launchOp {
            repository.clearAllData()
            preferences.update {
                it.copy(
                    demoMode = false,
                    seededV1 = true,
                    todayMode = null,
                    todayModeDate = null,
                    demoMinute = 8 * 60 + 10,
                )
            }
            overlay.update { it.copy(pendingReplan = null, extractionNotice = null, message = null) }
            reconcileReminders()
            _navigation.emit(AppNavigation.ToToday)
            setMessage("已清空应用内数据。")
        }
    }

    fun setAiEnabled(enabled: Boolean) {
        launchOp(busy = false) {
            preferences.update { it.copy(aiEnabled = enabled) }
            setMessage(if (enabled) "AI 整理已开启：只会发送你在核对页选中的文字。" else "AI 整理已关闭；本轮记事、排程与撤销仍可离线使用。")
        }
    }

    fun updateExtractionBaseUrl(url: String) {
        launchOp(busy = false) {
            val clean = url.trim().ifBlank { "http://10.0.2.2:8080/" }
            preferences.update { it.copy(extractionBaseUrl = clean) }
            overlay.update { it.copy(aiHealth = AiHealth.Unknown) }
            setMessage("服务地址已保存。")
        }
    }

    fun checkAiHealth() {
        viewModelScope.launch {
            overlay.update { it.copy(aiHealth = AiHealth.Checking) }
            val url = preferences.preferences.first().extractionBaseUrl
            val ok = withContext(Dispatchers.IO) {
                runCatching { ExtractionClient(url).healthCheck() }.getOrDefault(false)
            }
            overlay.update { it.copy(aiHealth = if (ok) AiHealth.Reachable else AiHealth.Unreachable) }
        }
    }

    fun applyRhythm(mode: RhythmMode, onlyToday: Boolean) {
        launchOp {
            val today = _state.value.today
            preferences.update {
                if (onlyToday) it.copy(todayMode = mode, todayModeDate = today.toString())
                else it.copy(defaultRhythmMode = mode, todayMode = null, todayModeDate = null)
            }
            setMessage(if (onlyToday) "今天按「${modeLabel(mode)}」节奏安排，明天自动恢复默认。" else "默认节奏已设为「${modeLabel(mode)}」。")
        }
    }

    fun clearTodayRhythm() {
        launchOp {
            preferences.clearTodayRhythm()
            setMessage("今天已恢复默认节奏。")
        }
    }

    fun updateOptionalCap(mode: RhythmMode, value: Int) {
        launchOp(busy = false) {
            val clean = value.coerceIn(0, 8)
            preferences.update {
                when (mode) {
                    RhythmMode.NORMAL -> it.copy(normalOptionalCap = clean)
                    RhythmMode.EASY -> it.copy(easyOptionalCap = clean)
                    RhythmMode.FOCUS -> it.copy(focusOptionalCap = clean)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 计划：固定安排、局部重排、采用与撤销
    // ------------------------------------------------------------------

    fun addFixedBlock(input: FixedBlockInput) {
        launchOp {
            val result = repository.addFixedBlock(input, currentNow())
            handleBlockMutation(result)
        }
    }

    fun updateFixedBlock(blockId: String, title: String, start: LocalDateTime, end: LocalDateTime, locked: Boolean) {
        launchOp {
            val result = repository.updateFixedBlock(blockId, title, start, end, locked, currentNow())
            handleBlockMutation(result)
        }
    }

    fun removeFixedBlock(blockId: String) {
        launchOp {
            val result = repository.removeFixedBlock(blockId, currentNow())
            if (!result.success) {
                setMessage(result.message)
            } else {
                val proposal = repository.computeReplan(_state.value.rhythm, currentNow())
                overlay.update { it.copy(pendingReplan = null) }
                setMessage(result.message + if (proposal.changes.isNotEmpty()) " 可以再看看新的调整建议。" else "")
            }
        }
    }

    private suspend fun handleBlockMutation(result: com.aidaily.app.data.OperationResult) {
        if (!result.success) {
            setMessage(result.message)
            return
        }
        val proposal = repository.computeReplan(_state.value.rhythm, currentNow())
        when {
            proposal.changes.isNotEmpty() -> {
                overlay.update {
                    it.copy(
                        pendingReplan = PendingReplan(
                            proposal = proposal,
                            selectedChangeIds = proposal.changes.map { change -> change.id }.toSet(),
                            triggerMessage = result.message,
                        ),
                    )
                }
            }
            proposal.broaderAlternative != null -> {
                overlay.update {
                    it.copy(
                        pendingReplan = PendingReplan(
                            proposal = proposal,
                            selectedChangeIds = emptySet(),
                            triggerMessage = result.message,
                        ),
                    )
                }
            }
            proposal.unresolvedTaskIds.isNotEmpty() -> {
                overlay.update { it.copy(pendingReplan = null) }
                setMessage(result.message + " 已没有可行时段，去今天查看补救。")
            }
            else -> {
                overlay.update { it.copy(pendingReplan = null) }
                setMessage(result.message)
            }
        }
    }

    fun previewReplan() {
        launchOp {
            val proposal = repository.computeReplan(_state.value.rhythm, currentNow())
            when {
                proposal.changes.isNotEmpty() -> overlay.update {
                    it.copy(
                        pendingReplan = PendingReplan(
                            proposal = proposal,
                            selectedChangeIds = proposal.changes.map { it.id }.toSet(),
                            triggerMessage = "根据当前占用重新核对",
                        ),
                    )
                }
                proposal.broaderAlternative != null -> overlay.update {
                    it.copy(
                        pendingReplan = PendingReplan(
                            proposal = proposal,
                            selectedChangeIds = emptySet(),
                            triggerMessage = "现在这一项挪不开，看看扩大范围",
                        ),
                    )
                }
                else -> setMessage(proposal.notes.firstOrNull() ?: "当前没有可自动采用的调整。")
            }
        }
    }

    fun changeReplanSelection(changeId: String, selected: Boolean) {
        overlay.update { current ->
            val pending = current.pendingReplan ?: return@update current
            if (pending.activeChanges.none { it.id == changeId }) return@update current
            val next = if (selected) pending.selectedChangeIds + changeId else pending.selectedChangeIds - changeId
            current.copy(pendingReplan = pending.copy(selectedChangeIds = next))
        }
    }

    fun toggleBroaderAlternative() {
        overlay.update { current ->
            val pending = current.pendingReplan ?: return@update current
            val alternative = pending.proposal.broaderAlternative ?: return@update current
            if (pending.usingBroaderAlternative) {
                current.copy(
                    pendingReplan = pending.copy(
                        usingBroaderAlternative = false,
                        selectedChangeIds = pending.proposal.changes.map { it.id }.toSet(),
                    ),
                )
            } else {
                current.copy(
                    pendingReplan = pending.copy(
                        usingBroaderAlternative = true,
                        selectedChangeIds = alternative.changes.map { it.id }.toSet(),
                    ),
                )
            }
        }
    }

    fun dismissReplanPreview() {
        overlay.update { it.copy(pendingReplan = null) }
        setMessage("已暂不调整；新增的固定安排保留，冲突会标在首页。")
    }

    fun applyPendingReplan() {
        launchOp {
            val pending = overlay.value.pendingReplan ?: return@launchOp
            if (pending.selectedChangeIds.isEmpty()) {
                setMessage("先勾选要采用的调整。")
                return@launchOp
            }
            val effectiveProposal = pending.proposal.copy(changes = pending.activeChanges)
            val result = repository.applyReplan(effectiveProposal, pending.selectedChangeIds, currentNow())
            if (result.success) {
                overlay.update { it.copy(pendingReplan = null) }
                reconcileReminders()
                setMessageWithUndo(result.message, result.adjustmentId)
            } else if (result.revisionConflict) {
                refreshReplanPreviewAfterConflict(result.message)
            } else {
                setMessage(result.message)
            }
        }
    }

    private suspend fun refreshReplanPreviewAfterConflict(message: String) {
        val proposal = repository.computeReplan(_state.value.rhythm, currentNow())
        when {
            proposal.changes.isNotEmpty() -> overlay.update {
                it.copy(
                    pendingReplan = PendingReplan(
                        proposal = proposal,
                        selectedChangeIds = proposal.changes.map { it.id }.toSet(),
                        triggerMessage = message,
                    ),
                )
            }
            proposal.broaderAlternative != null -> overlay.update {
                it.copy(
                    pendingReplan = PendingReplan(
                        proposal = proposal,
                        selectedChangeIds = emptySet(),
                        triggerMessage = message,
                    ),
                )
            }
            else -> {
                overlay.update { it.copy(pendingReplan = null) }
                setMessage(message + " 现在已没有可自动采用的调整，去首页查看补救。")
            }
        }
    }

    fun adoptTaskPlan(taskId: String) {
        launchOp {
            val current = _state.value
            val task = current.task(taskId) ?: return@launchOp
            if (!task.isTodayPlannable(current.today)) {
                setMessage("还没到这件事的安排日，到当天再算最晚出发；现在可以先补条件，或提前完成。")
                return@launchOp
            }
            val proposal = current.taskProposals[taskId] ?: return@launchOp
            if (proposal.status != ScheduleStatus.READY || proposal.suggestedStart == null || proposal.suggestedEnd == null) {
                setMessage(proposal.reasons.firstOrNull() ?: "现在还不能采用这个时段。")
                return@launchOp
            }
            val adoptStart = proposal.suggestedStart!!
            val adoptEnd = proposal.suggestedEnd!!
            optionalCapMessage(task, current)?.let {
                setMessage(it)
                return@launchOp
            }
            val result = repository.adoptTaskPlan(
                taskId = taskId,
                adoptStart = adoptStart,
                adoptEnd = adoptEnd,
                expectedVersion = current.scheduleVersion,
                reminderOptions = ReminderOptions(),
                now = currentNow(),
            )
            if (result.success) {
                reconcileReminders()
                setMessageWithUndo(result.message, result.adjustmentId)
            } else {
                setMessage(result.message)
            }
        }
    }

    private fun optionalCapMessage(task: Task, current: AppUiState): String? {
        if (!task.isOptionalByRhythm()) return null
        val mode = current.rhythm.modeFor(current.today)
        val cap = current.rhythm.optionalCapFor(mode)
        val scheduledOptional = current.tasks.count { other ->
            other.isActive && other.id != task.id && other.isOptionalByRhythm() &&
                current.blocks.any { it.taskId == other.id && it.kind == BlockKind.TASK && it.date == current.today }
        }
        if (scheduledOptional >= cap) {
            return "今天的「${modeLabel(mode)}」节奏最多安排 $cap 件可选事项。先完成一件，或到节奏页调整。"
        }
        return null
    }

    fun completeTask(taskId: String) {
        launchOp {
            val result = repository.completeTask(taskId, currentNow())
            if (result.success) {
                reconcileReminders()
                setMessageWithUndo(result.message, result.adjustmentId)
            } else {
                setMessage(result.message)
            }
        }
    }

    fun cancelTask(taskId: String) {
        launchOp {
            val result = repository.cancelTask(taskId, currentNow())
            if (result.success) {
                reconcileReminders()
                setMessageWithUndo(result.message, result.adjustmentId)
            } else {
                setMessage(result.message)
            }
        }
    }

    fun undoAdjustment(adjustmentId: String) {
        launchOp {
            val result = repository.undoAdjustment(adjustmentId, currentNow())
            if (result.success) reconcileReminders()
            setMessage(result.message)
        }
    }

    // ------------------------------------------------------------------
    // 等待与跟进
    // ------------------------------------------------------------------

    fun markFollowUpAsked(taskId: String) {
        launchOp {
            val result = repository.markFollowUpAsked(taskId, currentNow())
            if (result.success) reconcileReminders()
            setMessage(result.message)
        }
    }

    fun scheduleNextFollowUp(taskId: String) {
        launchOp {
            val now = currentNow()
            val at = now.toLocalDate().plusDays(1).atTime(11, 0)
            val result = repository.scheduleFollowUp(taskId, at, note = "再问一次进度。", now = now)
            if (result.success) reconcileReminders()
            setMessage(result.message)
        }
    }

    fun receiveMaterials(taskId: String) {
        launchOp {
            val result = repository.markMaterialsReceived(taskId, currentNow())
            if (result.success) reconcileReminders()
            setMessage(result.message)
        }
    }

    fun deferTask(taskId: String) {
        launchOp {
            val result = repository.deferTask(taskId, currentNow())
            setMessage(result.message)
        }
    }

    fun resumeTask(taskId: String) {
        launchOp {
            val result = repository.resumeTask(taskId, currentNow())
            setMessage(result.message)
        }
    }

    fun recordNewPromise(taskId: String, newDeadline: LocalDateTime, note: String) {
        launchOp {
            val result = repository.recordNewPromise(taskId, newDeadline, note, currentNow())
            if (result.success) reconcileReminders()
            overlay.update { it.copy(pendingReplan = null) }
            setMessage(result.message)
        }
    }

    fun saveTaskTiming(taskId: String, input: com.aidaily.app.data.TaskTimingInput) {
        launchOp {
            val result = repository.updateTaskTiming(taskId, input, currentNow())
            if (result.success) {
                reconcileReminders()
                overlay.update { it.copy(pendingReplan = null) }
            }
            setMessage(result.message)
        }
    }

    // ------------------------------------------------------------------
    // 收件箱：导入、识字、抽取、核对、确认
    // ------------------------------------------------------------------

    fun importImage(uri: Uri) {
        viewModelScope.launch {
            val draftId = operationMutex.withLock {
                overlay.update { it.copy(busy = true) }
                try {
                    repository.importImageDraft(uri, currentNow())
                } catch (_: Exception) {
                    null
                } finally {
                    overlay.update { it.copy(busy = false) }
                }
            }
            if (draftId == null) {
                setMessage("图片没有读进来，可能来源已经失效。请重新选一张。")
                return@launch
            }
            _navigation.emit(AppNavigation.OpenDraft(draftId))
            runOcr(draftId)
        }
    }

    fun importDemoScreenshot() {
        viewModelScope.launch {
            val draftId = operationMutex.withLock {
                overlay.update { it.copy(busy = true) }
                try {
                    repository.importDemoScreenshotDraft(currentNow())
                } catch (_: Exception) {
                    null
                } finally {
                    overlay.update { it.copy(busy = false) }
                }
            }
            if (draftId == null) {
                setMessage("示例截图没有读出来，可以直接重置演示或手动记一条。")
                return@launch
            }
            _navigation.emit(AppNavigation.OpenDraft(draftId))
            runOcr(draftId)
        }
    }

    fun importSharedText(text: String, sourceLabel: String = "分享的文字") {
        viewModelScope.launch {
            if (text.isBlank()) {
                setMessage("先粘贴一段文字。")
                return@launch
            }
            val id = operationMutex.withLock {
                repository.createDraftFromText(
                    rawText = text,
                    sourceLabel = sourceLabel,
                    sourceKind = com.aidaily.core.model.SourceKind.SHARED_TEXT,
                    now = currentNow(),
                )
            }
            _navigation.emit(AppNavigation.OpenDraft(id))
        }
    }

    private suspend fun runOcr(draftId: String) {
        val draft = _state.value.drafts.firstOrNull { it.id == draftId } ?: repository.readSnapshot().drafts.firstOrNull { it.id == draftId } ?: return
        val path = draft.attachmentPath ?: return
        overlay.update { it.copy(ocrBusyDraftId = draftId, extractionNotice = null) }
        try {
            val lines = container.ocr.recognize(path)
            if (lines.isEmpty()) {
                overlay.update { it.copy(extractionNotice = "图片已收下，但本机没有读出文字。可以手输文字、重选一张更清楚的截图，或直接手动记一条。") }
            } else {
                val prepared = autoSelectOcrLines(lines)
                repository.updateDraftLines(draftId, prepared, currentNow())
                val selectedCount = prepared.count { it.selected }
                overlay.update {
                    it.copy(
                        extractionNotice = if (selectedCount == 0) {
                            "已在本机读出 ${lines.size} 行，但没有认出明确要做的事。可以自己勾选或修改文字，再点「用 AI 整理所选文字」。"
                        } else {
                            "已在本机读出 ${lines.size} 行，先勾选了 $selectedCount 行像任务的内容；聊天界面文字已先取消勾选，可以再改。"
                        },
                    )
                }
            }
        } catch (_: Exception) {
            overlay.update { it.copy(extractionNotice = "本机识字没有成功，图片已保存。可以重试、手输文字，或手动记一条。") }
        } finally {
            overlay.update { it.copy(ocrBusyDraftId = null) }
        }
    }

    fun retryOcr(draftId: String) {
        viewModelScope.launch { runOcr(draftId) }
    }

    /**
     * 截图 OCR 会读到状态栏、群名、输入框和“合成演示数据”等界面文字。
     * 默认只先勾选像任务/通知的行，其余保留但取消勾选，用户仍可手动改。
     */
    private fun autoSelectOcrLines(lines: List<DraftLine>): List<DraftLine> {
        val noisePatterns = listOf(
            Regex("^\\d{1,2}[:：]\\d{2}$"),
            Regex("^昨天.*\\d{1,2}[:：]\\d{2}$"),
            Regex("^演示截图$"),
            Regex("^发消息.*$"),
            Regex("^[+＋]+$"),
            Regex("^.*[（(]\\d+[)）]$"),
            Regex("^合成演示数据.*$"),
            Regex("^请相互转告.*$"),
        )
        val actionWords = listOf(
            "通知", "归还", "交", "取", "带", "窗口", "截止", "记得", "提交", "打印", "领",
            "预约", "还", "借", "报名", "确认", "回复", "完成", "扫码", "会议", "上课", "作业", "材料",
        )
        fun isNoise(text: String): Boolean = noisePatterns.any { it.matches(text.trim()) }
        val selectedIndices = lines.mapIndexedNotNull { index, line ->
            val text = line.text.trim()
            if (text.length >= 4 && !isNoise(text) && actionWords.any { it in text }) index else null
        }.toSet()
        if (selectedIndices.isNotEmpty()) {
            return lines.map { line -> line.copy(selected = line.index in selectedIndices) }
        }
        val fallbackIndices = lines.filter { it.text.trim().length >= 4 && !isNoise(it.text) }.map { it.index }.toSet()
        if (fallbackIndices.isNotEmpty()) {
            return lines.map { it.copy(selected = it.index in fallbackIndices) }
        }
        return lines.map { it.copy(selected = !isNoise(it.text)) }
    }

    fun toggleDraftLineSelected(draftId: String, index: Int) {
        launchOp(busy = false) {
            val draft = _state.value.drafts.firstOrNull { it.id == draftId } ?: return@launchOp
            val lines = draft.lines.map { if (it.index == index) it.copy(selected = !it.selected) else it }
            repository.updateDraftLines(draftId, lines, currentNow())
            overlay.update { it.copy(extractionNotice = null) }
        }
    }

    fun updateDraftLineText(draftId: String, index: Int, text: String) {
        launchOp(busy = false) {
            val draft = _state.value.drafts.firstOrNull { it.id == draftId } ?: return@launchOp
            val lines = draft.lines.map { if (it.index == index) it.copy(text = text) else it }
            repository.updateDraftLines(draftId, lines, currentNow())
        }
    }

    fun deleteDraft(draftId: String) {
        launchOp {
            repository.deleteDraft(draftId)
            overlay.update { it.copy(extractionNotice = null) }
            _navigation.emit(AppNavigation.Back)
        }
    }

    fun discardDraft(draftId: String) {
        launchOp {
            repository.discardDraft(draftId, currentNow())
            overlay.update { it.copy(extractionNotice = null) }
            _navigation.emit(AppNavigation.Back)
        }
    }

    fun runExtraction(draftId: String) {
        viewModelScope.launch {
            if (overlay.value.extractingDraftId != null) return@launch
            val current = _state.value
            val draft = current.drafts.firstOrNull { it.id == draftId } ?: return@launch
            if (!current.prefs.aiEnabled) {
                overlay.update { it.copy(extractionNotice = "AI 整理已关闭。所选文字还在本机，可以手动整理，或到设置里重新开启。") }
                return@launch
            }
            val selectedText = draft.selectedLines.joinToString("\n") { it.text }.trim()
            if (selectedText.isBlank()) {
                overlay.update { it.copy(extractionNotice = "先选中至少一行文字，再点 AI 整理。") }
                return@launch
            }
            overlay.update { it.copy(extractingDraftId = draftId, extractionNotice = null) }
            try {
                val prefs = preferences.preferences.first()
                val request = ExtractionRequest(
                    requestId = UUID.randomUUID().toString(),
                    schemaVersion = 1,
                    text = selectedText,
                    timezone = draft.timezone,
                    capturedAt = draft.receivedAt.toString(),
                    sourceSentAt = draft.sourceSentAt?.toString(),
                    sourceLabel = draft.sourceLabel,
                )
                val result = withContext(Dispatchers.IO) {
                    ExtractionClient(prefs.extractionBaseUrl).extractTask(request)
                }
                val now = currentNow()
                when (result) {
                    is ExtractionResult.Success -> {
                        val mapped = mapExtractionResponse(draft, result.response, now)
                        if (mapped.isEmpty()) {
                            repository.replaceCandidatesForDraft(draftId, emptyList(), ExtractionState.AI_READY, now)
                            overlay.update { it.copy(extractionNotice = "AI 没有找到可确认的事项。可以重选文字、手动成单，或稍后重试。") }
                        } else {
                            repository.replaceCandidatesForDraft(draftId, mapped, ExtractionState.AI_READY, now)
                            overlay.update { it.copy(extractionNotice = "已找到 ${mapped.size} 项候选；逐项核对后再收下。") }
                        }
                    }
                    is ExtractionResult.Failure -> {
                        repository.updateDraftExtractionState(draftId, ExtractionState.FAILED, now)
                        overlay.update { it.copy(extractionNotice = result.message) }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                overlay.update { it.copy(extractionNotice = "AI 暂时不可用，文字和你的修改都还在。可稍后重试，或手动成单。") }
            } finally {
                overlay.update { it.copy(extractingDraftId = null) }
            }
        }
    }

    fun dismissExtractionNotice() {
        overlay.update { it.copy(extractionNotice = null) }
    }

    fun updateCandidate(candidate: Candidate) {
        launchOp(busy = false) {
            repository.updateCandidate(candidate, currentNow())
        }
    }

    fun setCandidateSelection(candidateId: String, selection: CandidateSelection) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                candidate.copy(selection = selection)
            }
        }
    }

    fun toggleMaterialReady(candidateId: String, materialIndex: Int) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                val materials = candidate.materials.mapIndexed { index, material ->
                    if (index == materialIndex) material.copy(ready = !material.ready) else material
                }
                candidate.copy(materials = materials)
            }
        }
    }

    fun adjustCandidateMinutes(candidateId: String, field: String, delta: Int) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                when (field) {
                    "walk" -> candidate.copy(walkMinutes = adjust(candidate.walkMinutes, delta, default = 10))
                    "queue" -> candidate.copy(queueMinutes = (candidate.queueMinutes + delta).coerceIn(0, 180))
                    "handling" -> candidate.copy(handlingMinutes = adjust(candidate.handlingMinutes, delta, default = 10))
                    else -> candidate
                }
            }
        }
    }

    private fun adjust(current: Int?, delta: Int, default: Int): Int {
        if (current == null) return if (delta > 0) default else 0
        return (current + delta).coerceIn(0, 240)
    }

    fun setCandidateDeadline(candidateId: String, deadline: LocalDateTime?, precision: DeadlinePrecision) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                val cleanedNeeds = candidate.needsConfirmation.filterNot { it == ConfirmationField.DEADLINE }
                candidate.copy(
                    deadline = deadline,
                    deadlinePrecision = if (deadline == null) DeadlinePrecision.NONE else precision,
                    needsConfirmation = cleanedNeeds,
                )
            }
        }
    }

    fun setCandidateWindow(candidateId: String, start: LocalDateTime?, end: LocalDateTime?) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                val cleanedNeeds = candidate.needsConfirmation.filterNot { it == ConfirmationField.WINDOW }
                candidate.copy(windowStart = start, windowEnd = end, needsConfirmation = cleanedNeeds)
            }
        }
    }

    fun updateCandidateIdentity(candidateId: String, title: String, owner: String?, location: String?) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                candidate.copy(
                    title = title.trim(),
                    owner = owner?.trim()?.takeIf { it.isNotBlank() },
                    location = location?.trim()?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    fun saveCandidateEdits(
        candidateId: String,
        title: String,
        owner: String?,
        location: String?,
        deadline: LocalDateTime?,
        deadlinePrecision: DeadlinePrecision,
        windowStart: LocalDateTime?,
        windowEnd: LocalDateTime?,
    ) {
        launchOp(busy = false) {
            repository.mutateCandidate(candidateId, currentNow()) { candidate ->
                val needs = candidate.needsConfirmation.filterNot { field ->
                    (field == ConfirmationField.DEADLINE && deadline != null) ||
                        (field == ConfirmationField.WINDOW && windowStart != null && windowEnd != null) ||
                        (field == ConfirmationField.LOCATION && !location.isNullOrBlank()) ||
                        (field == ConfirmationField.OWNER && !owner.isNullOrBlank())
                }
                candidate.copy(
                    title = title.trim(),
                    owner = owner?.trim()?.takeIf { it.isNotBlank() },
                    location = location?.trim()?.takeIf { it.isNotBlank() },
                    deadline = deadline,
                    deadlinePrecision = if (deadline == null) DeadlinePrecision.NONE else deadlinePrecision,
                    windowStart = windowStart,
                    windowEnd = windowEnd,
                    needsConfirmation = needs,
                )
            }
            overlay.update { it.copy(extractionNotice = null) }
        }
    }

    fun setDraftRawText(draftId: String, text: String) {
        launchOp(busy = false) {
            val lines = text.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .mapIndexed { index, line -> DraftLine(index = index, text = line, selected = true) }
            repository.updateDraftLines(draftId, lines, currentNow(), ExtractionState.NOT_REQUESTED)
            overlay.update { it.copy(extractionNotice = if (lines.isEmpty()) null else "文字已保存在草稿里。选中要用的行，再点「用 AI 整理所选文字」。") }
        }
    }

    fun setDraftSourceSentAt(draftId: String, date: LocalDate?) {
        launchOp {
            val now = currentNow()
            if (date == null) {
                repository.updateDraftSourceSentAt(draftId, null, now)
                setMessage("消息日期先标为待定；仍可先存为待办，之后再补。")
                return@launchOp
            }
            val sentAt = date.atStartOfDay()
            repository.updateDraftSourceSentAt(draftId, sentAt, now)
            val candidates = _state.value.candidates.filter { it.draftId == draftId }
            var resolvedCount = 0
            for (candidate in candidates) {
                var updated = candidate
                if (updated.deadline == null && !updated.deadlineText.isNullOrBlank()) {
                    RelativeDates.resolveDeadline(updated.deadlineText!!, date)?.let { resolved ->
                        updated = updated.copy(deadline = resolved.dateTime, deadlinePrecision = resolved.precision)
                        resolvedCount++
                    }
                }
                if (updated.windowStart == null && updated.windowEnd == null) {
                    val windowQuote = updated.evidence.firstOrNull { it.field == EvidenceField.WINDOW }?.quote
                    if (windowQuote != null) {
                        val anchor = updated.deadline?.toLocalDate() ?: date
                        RelativeDates.resolveWindow(windowQuote, anchor)?.let { (start, end) ->
                            updated = updated.copy(windowStart = start, windowEnd = end)
                        }
                    }
                }
                updated = updated.copy(
                    needsConfirmation = updated.needsConfirmation.filterNot {
                        it == ConfirmationField.SOURCE_SENT_AT ||
                            (it == ConfirmationField.DEADLINE && updated.deadline != null) ||
                            (it == ConfirmationField.WINDOW && updated.windowStart != null && updated.windowEnd != null)
                    },
                )
                if (updated != candidate) repository.updateCandidate(updated, now)
            }
            setMessage(
                if (resolvedCount > 0) "已按 ${date.monthValue}月${date.dayOfMonth}日 的来信日期回填 $resolvedCount 个期限，请再核对。"
                else "已记下消息日期 ${date.monthValue}月${date.dayOfMonth}日；没有把握的字段仍可手动补。",
            )
        }
    }

    fun confirmDraft(draftId: String, adoptCandidateId: String? = null, reminderOptions: ReminderOptions = ReminderOptions()) {
        launchOp {
            val current = _state.value
            val review = current.review(draftId)
            if (review == null) {
                setMessage("这份草稿已经不在了。")
                return@launchOp
            }
            val selected = review.candidates.filter { it.selection == CandidateSelection.MINE }
            if (selected.isEmpty()) {
                setMessage("先为至少一项选择「是我的」，再收下。")
                return@launchOp
            }
            val adopt = adoptCandidateId?.let { id -> selected.firstOrNull { it.id == id } }
            val preview = adopt?.let { review.previews[it.id] }
            if (adopt != null && (preview == null || preview.status != ScheduleStatus.READY || preview.suggestedStart == null || preview.suggestedEnd == null)) {
                setMessage(preview?.reasons?.firstOrNull() ?: "按现在的条件，还不能采用这个时段；可以先存为待办，补齐后再安排。")
                return@launchOp
            }
            val result = repository.confirmDraft(
                ConfirmDraftRequest(
                    draftId = draftId,
                    candidateIds = selected.map { it.id }.toSet(),
                    adoptCandidateId = adopt?.id,
                    adoptStart = if (adopt != null) preview?.suggestedStart else null,
                    adoptEnd = if (adopt != null) preview?.suggestedEnd else null,
                    expectedScheduleVersion = if (adopt != null) current.scheduleVersion else null,
                    reminderOptions = reminderOptions,
                    now = currentNow(),
                ),
            )
            if (result.success) {
                overlay.update { it.copy(extractionNotice = null) }
                reconcileReminders()
                if (result.adjustmentId != null && result.adoptedTaskId != null) {
                    setMessageWithUndo(result.message, result.adjustmentId)
                } else {
                    setMessage(result.message)
                }
                _navigation.emit(AppNavigation.ToToday)
            } else {
                setMessage(result.message)
            }
        }
    }

    fun saveManualTask(input: ManualTaskInput) {
        launchOp {
            val result = repository.createManualTask(input, currentNow())
            if (result.success) {
                reconcileReminders()
                setMessage(result.message)
                _navigation.emit(AppNavigation.Back)
            } else {
                setMessage(result.message)
            }
        }
    }

    // ------------------------------------------------------------------
    // 主场景快捷操作与清理
    // ------------------------------------------------------------------

    fun addDemoMeeting() {
        val today = _state.value.today
        addFixedBlock(
            FixedBlockInput(
                title = "临时会议",
                kind = BlockKind.MEETING,
                start = today.atTime(16, 0),
                end = today.atTime(16, 30),
                locked = true,
                note = "演示：同一教学楼临时加会",
                isDemo = _state.value.prefs.demoMode,
            ),
        )
    }

    fun extendDemoMeetingTo1645() {
        launchOp {
            val today = _state.value.today
            val meeting = _state.value.blocks.firstOrNull {
                it.date == today && it.kind == BlockKind.MEETING && it.title.contains("临时会议")
            }
            if (meeting == null) {
                val result = repository.addFixedBlock(
                    FixedBlockInput(
                        title = "临时会议",
                        kind = BlockKind.MEETING,
                        start = today.atTime(16, 0),
                        end = today.atTime(16, 45),
                        locked = true,
                        note = "演示：同一教学楼临时加会",
                        isDemo = _state.value.prefs.demoMode,
                    ),
                    currentNow(),
                )
                handleBlockMutation(result)
            } else {
                val result = repository.updateFixedBlock(
                    blockId = meeting.id,
                    title = meeting.title,
                    start = meeting.start,
                    end = today.atTime(16, 45),
                    locked = true,
                    now = currentNow(),
                )
                handleBlockMutation(result)
            }
        }
    }

    fun deleteTask(taskId: String) {
        launchOp {
            val result = repository.deleteTask(taskId, currentNow())
            if (result.success) {
                reconcileReminders()
                setMessage(result.message)
                _navigation.emit(AppNavigation.Back)
            } else {
                setMessage(result.message)
            }
        }
    }

    fun redactExcerpt(taskId: String) {
        launchOp {
            val result = repository.redactExcerpt(taskId, currentNow())
            setMessage(result.message)
        }
    }

    fun openTask(taskId: String) {
        viewModelScope.launch { _navigation.emit(AppNavigation.OpenTask(taskId)) }
    }

    fun openManual() {
        viewModelScope.launch { _navigation.emit(AppNavigation.OpenManual) }
    }

    companion object {
        fun modeLabel(mode: RhythmMode): String = when (mode) {
            RhythmMode.NORMAL -> "照常"
            RhythmMode.EASY -> "轻松"
            RhythmMode.FOCUS -> "集中"
        }

        fun factory(container: AppContainer): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(container) as T
        }
    }
}
