package com.aidaily.app.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.aidaily.app.domain.deriveDraftStatus
import com.aidaily.app.domain.effectiveCloseOrNull
import com.aidaily.app.domain.toTask
import com.aidaily.core.database.AdjustmentEntity
import com.aidaily.core.database.BlockEntity
import com.aidaily.core.database.CandidateEntity
import com.aidaily.core.database.DailyDao
import com.aidaily.core.database.DailyDatabase
import com.aidaily.core.database.DraftEntity
import com.aidaily.core.database.EventEntity
import com.aidaily.core.database.ReminderEntity
import com.aidaily.core.database.ScheduleMetaEntity
import com.aidaily.core.database.TaskEntity
import com.aidaily.core.database.toDomain
import com.aidaily.core.database.toEntity
import com.aidaily.core.model.AdjustmentKind
import com.aidaily.core.model.AdjustmentRecord
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.ExtractionState
import com.aidaily.core.model.FollowUp
import com.aidaily.core.model.FollowUpResult
import com.aidaily.core.model.Material
import com.aidaily.core.model.ReminderIntent
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.model.ReminderType
import com.aidaily.core.model.RhythmPreferences
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.SourceKind
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskEventKind
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ApplyFailure
import com.aidaily.core.scheduling.ApplySelectionRequest
import com.aidaily.core.scheduling.ReplanProposal
import com.aidaily.core.scheduling.ReplanRequest
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.SchedulingEngine
import com.aidaily.core.scheduling.TaskScheduleProposal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

private data class CoreSnapshot(
    val drafts: List<SourceDraft>,
    val candidates: List<Candidate>,
    val tasks: List<Task>,
    val followUps: List<com.aidaily.core.model.FollowUp>,
    val blocks: List<ScheduleBlock>,
)

private data class AuxSnapshot(
    val scheduleVersion: Int,
    val adjustments: List<AdjustmentRecord>,
    val events: List<com.aidaily.core.model.TaskEvent>,
    val reminders: List<ReminderIntent>,
)

/**
 * 单机版 Repository：所有计划有效的写入都先在 Room 事务内复查版本/占用，再落日程、变更与提醒意图。
 * 系统闹钟的实际注册由 ReminderScheduler 在事务成功后负责；重复对账是安全的。
 */
class DailyRepository(
    private val context: Context,
    private val database: DailyDatabase,
    private val engine: SchedulingEngine,
) {
    private val dao: DailyDao = database.dailyDao()
    private val filesDir: File = context.filesDir

    val snapshot: Flow<DataSnapshot> = combine(
        combine(
            dao.observeDrafts(),
            dao.observeCandidates(),
            dao.observeTasks(),
            dao.observeFollowUps(),
            dao.observeBlocks(),
        ) { drafts, candidates, tasks, followUps, blocks ->
            CoreSnapshot(
                drafts = drafts.map { it.toDomain() },
                candidates = candidates.map { it.toDomain() },
                tasks = tasks.map { it.toDomain() },
                followUps = followUps.map { it.toDomain() },
                blocks = blocks.map { it.toDomain() },
            )
        },
        combine(
            dao.observeMeta(),
            dao.observeAdjustments(),
            dao.observeEvents(),
            dao.observeReminders(),
        ) { meta, adjustments, events, reminders ->
            AuxSnapshot(
                scheduleVersion = meta?.version ?: 0,
                adjustments = adjustments.map { it.toDomain() },
                events = events.map { it.toDomain() },
                reminders = reminders.map { it.toDomain() },
            )
        },
    ) { core, aux ->
        DataSnapshot(
            drafts = core.drafts,
            candidates = core.candidates,
            tasks = core.tasks,
            followUps = core.followUps,
            blocks = core.blocks,
            adjustments = aux.adjustments,
            events = aux.events,
            reminders = aux.reminders,
            scheduleVersion = aux.scheduleVersion,
        )
    }

    suspend fun ensureMeta() {
        if (dao.getMeta() == null) {
            dao.upsertMeta(ScheduleMetaEntity(id = 0, version = 0))
        }
    }

    suspend fun seedDemo() {
        DemoSeeder.seed(database)
    }

    // ---------------------------------------------------------------------
    // 草稿：先收下、识字结果、原文与附件
    // ---------------------------------------------------------------------

    suspend fun createDraftFromText(
        rawText: String,
        sourceLabel: String,
        sourceKind: SourceKind = SourceKind.SHARED_TEXT,
        sourceSentAt: LocalDateTime? = null,
        now: LocalDateTime,
        title: String? = null,
        isDemo: Boolean = false,
    ): String {
        val id = newId("draft")
        val normalized = rawText.trim()
        val lines = if (normalized.isBlank()) emptyList() else normalized.lines().filter { it.isNotBlank() }.mapIndexed { index, text ->
            DraftLine(index = index, text = text.trim(), selected = true)
        }
        val derivedTitle = title?.takeIf { it.isNotBlank() }
            ?: lines.firstOrNull()?.text?.take(22)?.ifBlank { null }
            ?: "收下的文字"
        val draft = SourceDraft(
            id = id,
            title = derivedTitle,
            sourceKind = sourceKind,
            sourceLabel = sourceLabel.ifBlank { "分享的文字" },
            rawText = normalized,
            receivedAt = now,
            timezone = "Asia/Shanghai",
            sourceSentAt = sourceSentAt,
            lines = lines,
            attachmentPath = null,
            imageKept = false,
            status = DraftStatus.NEEDS_REVIEW,
            extractionState = ExtractionState.NOT_REQUESTED,
            isDemo = isDemo,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertDraft(draft.toEntity())
        return id
    }

    suspend fun importImageDraft(
        uri: Uri,
        now: LocalDateTime,
        displayName: String? = null,
        sourceLabel: String = "相册截图",
        isDemo: Boolean = false,
    ): String? = withContext(Dispatchers.IO) {
        val id = newId("draft")
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val extension = when {
            mime.contains("png") -> ".png"
            mime.contains("webp") -> ".webp"
            mime.contains("heic") || mime.contains("heif") -> ".heic"
            else -> ".jpg"
        }
        val dir = File(filesDir, "drafts").apply { mkdirs() }
        val target = File(dir, "$id$extension")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            } ?: error("无法打开所选图片")
        }.isSuccess
        if (!copied || target.length() == 0L) {
            target.delete()
            return@withContext null
        }
        val title = displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }?.take(24) ?: "相册截图"
        val draft = SourceDraft(
            id = id,
            title = title,
            sourceKind = SourceKind.SCREENSHOT,
            sourceLabel = sourceLabel,
            rawText = "",
            receivedAt = now,
            timezone = "Asia/Shanghai",
            sourceSentAt = null,
            lines = emptyList(),
            attachmentPath = target.absolutePath,
            imageKept = false,
            status = DraftStatus.NEEDS_REVIEW,
            extractionState = ExtractionState.NOT_REQUESTED,
            isDemo = isDemo,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertDraft(draft.toEntity())
        id
    }

    suspend fun importDemoScreenshotDraft(now: LocalDateTime): String? = withContext(Dispatchers.IO) {
        val id = newId("draft")
        val dir = File(filesDir, "drafts").apply { mkdirs() }
        val target = File(dir, "$id.png")
        val copied = runCatching {
            context.assets.open("demo_camera_notice.png").use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        }.isSuccess
        if (!copied || target.length() == 0L) {
            target.delete()
            return@withContext null
        }
        val draft = SourceDraft(
            id = id,
            title = "器材归还通知（示例截图）",
            sourceKind = SourceKind.SCREENSHOT,
            sourceLabel = "器材群",
            rawText = "",
            receivedAt = now,
            timezone = "Asia/Shanghai",
            sourceSentAt = null,
            lines = emptyList(),
            attachmentPath = target.absolutePath,
            imageKept = false,
            status = DraftStatus.NEEDS_REVIEW,
            extractionState = ExtractionState.NOT_REQUESTED,
            isDemo = true,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertDraft(draft.toEntity())
        id
    }

    suspend fun updateDraftLines(draftId: String, lines: List<DraftLine>, now: LocalDateTime, extractionState: ExtractionState? = null) {
        val draft = dao.getDraft(draftId) ?: return
        val normalized = lines.mapIndexed { i, l -> l.copy(index = i, text = l.text.trim(), selected = l.selected && l.text.isNotBlank()) }
            .filter { it.text.isNotBlank() }
        val updated = draft.toDomain().copy(
            lines = normalized,
            rawText = normalized.joinToString("\n") { it.text },
            updatedAt = now,
            extractionState = extractionState ?: draft.extractionState,
        )
        dao.upsertDraft(updated.toEntity())
    }

    suspend fun updateDraftSourceSentAt(draftId: String, sentAt: LocalDateTime?, now: LocalDateTime) {
        val draft = dao.getDraft(draftId) ?: return
        dao.upsertDraft(draft.toDomain().copy(sourceSentAt = sentAt, updatedAt = now).toEntity())
    }

    suspend fun updateDraftTitle(draftId: String, title: String, now: LocalDateTime) {
        val draft = dao.getDraft(draftId) ?: return
        dao.upsertDraft(draft.toDomain().copy(title = title.trim().ifBlank { draft.title }, updatedAt = now).toEntity())
    }

    suspend fun updateDraftExtractionState(draftId: String, state: ExtractionState, now: LocalDateTime) {
        val draft = dao.getDraft(draftId) ?: return
        dao.upsertDraft(draft.toDomain().copy(extractionState = state, updatedAt = now).toEntity())
    }

    suspend fun deleteDraft(draftId: String) {
        val draft = dao.getDraft(draftId)
        database.withTransaction {
            dao.deleteCandidatesForDraft(draftId)
            dao.deleteDraft(draftId)
        }
        draft?.attachmentPath?.let { safeDeleteAttachment(it) }
    }

    /** 丢弃草稿不等于删除已收下的任务；只清掉尚未确认的候选。 */
    suspend fun discardDraft(draftId: String, now: LocalDateTime) {
        val draft = dao.getDraft(draftId) ?: return
        val candidates = dao.getCandidatesForDraft(draftId).map { it.toDomain() }
        val confirmed = candidates.filter { it.taskId != null }
        if (confirmed.isEmpty()) {
            deleteDraft(draftId)
        } else {
            dao.deleteCandidatesForDraft(draftId)
            dao.upsertDraft(
                draft.toDomain().copy(
                    status = DraftStatus.RESOLVED,
                    updatedAt = now,
                ).toEntity(),
            )
            if (!draft.imageKept) {
                draft.attachmentPath?.let { safeDeleteAttachment(it) }
                dao.upsertDraft(draft.toDomain().copy(status = DraftStatus.RESOLVED, updatedAt = now, attachmentPath = null).toEntity())
            }
        }
    }

    suspend fun mutateCandidate(candidateId: String, now: LocalDateTime, transform: (Candidate) -> Candidate) {
        val current = dao.getCandidate(candidateId)?.toDomain() ?: return
        updateCandidate(transform(current), now)
    }

    suspend fun updateCandidate(candidate: Candidate, now: LocalDateTime) {
        val draftEntity = dao.getDraft(candidate.draftId) ?: return
        database.withTransaction {
            val normalized = candidate.copy(
                title = candidate.title.trim(),
                queueMinutes = candidate.queueMinutes.coerceAtLeast(0),
                walkMinutes = candidate.walkMinutes?.coerceAtLeast(0),
                handlingMinutes = candidate.handlingMinutes?.coerceAtLeast(0),
                updatedAt = now,
            )
            dao.upsertCandidate(normalized.toEntity())
            val all = dao.getCandidatesForDraft(candidate.draftId).map { it.toDomain() }
            val draft = draftEntity.toDomain()
            val status = when {
                draft.status == DraftStatus.RESOLVED && all.any { it.selection == CandidateSelection.CONFIRMED } -> deriveDraftStatus(all)
                else -> deriveDraftStatus(all)
            }
            val finalStatus = if (status == DraftStatus.DISCARDED) DraftStatus.DISCARDED else status
            dao.upsertDraft(draft.copy(status = finalStatus, updatedAt = now).toEntity())
            if (finalStatus == DraftStatus.RESOLVED || finalStatus == DraftStatus.DISCARDED) {
                // 图片副本的清理在事务外进行
            }
        }
        val draft = dao.getDraft(candidate.draftId)?.toDomain()
        if (draft != null && (draft.status == DraftStatus.RESOLVED || draft.status == DraftStatus.DISCARDED) && !draft.imageKept) {
            draft.attachmentPath?.let { safeDeleteAttachment(it) }
            dao.upsertDraft(draft.copy(attachmentPath = null, updatedAt = now).toEntity())
        }
    }

    suspend fun replaceCandidatesForDraft(
        draftId: String,
        candidates: List<Candidate>,
        extractionState: ExtractionState,
        now: LocalDateTime,
    ) {
        val draft = dao.getDraft(draftId) ?: return
        database.withTransaction {
            dao.deleteCandidatesForDraft(draftId)
            if (candidates.isNotEmpty()) dao.upsertCandidates(candidates.map { it.toEntity() })
            dao.upsertDraft(
                draft.toDomain().copy(
                    extractionState = extractionState,
                    status = DraftStatus.NEEDS_REVIEW,
                    updatedAt = now,
                ).toEntity(),
            )
        }
    }

    suspend fun setDraftImageKept(draftId: String, keep: Boolean) {
        val draft = dao.getDraft(draftId) ?: return
        dao.upsertDraft(draft.toDomain().copy(imageKept = keep).toEntity())
    }

    // ---------------------------------------------------------------------
    // 确认：只把用户选中的候选落成任务；采用安排与写提醒在同一个事务
    // ---------------------------------------------------------------------

    suspend fun confirmDraft(request: ConfirmDraftRequest): OperationResult {
        var attachmentToDelete: String? = null
        val result = database.withTransaction {
            val draftEntity = dao.getDraft(request.draftId)
                ?: return@withTransaction OperationResult(false, "这份草稿已经不在了。")
            val draft = draftEntity.toDomain()
            val allCandidates = dao.getCandidatesForDraft(request.draftId).map { it.toDomain() }
            val selected = allCandidates.filter { it.id in request.candidateIds }
            if (selected.isEmpty()) {
                return@withTransaction OperationResult(false, "请先选择要收下的事项。")
            }
            if (selected.any { it.title.isBlank() }) {
                return@withTransaction OperationResult(false, "还有事项没有写清楚“做什么”，补上标题后再收下。")
            }
            if (selected.any { it.selection == CandidateSelection.DISCARD }) {
                return@withTransaction OperationResult(false, "被丢弃的事项不会收下，请重新选择。")
            }

            val now = request.now
            val blocks = dao.getAllBlocks().map { it.toDomain() }
            val existingTasks = dao.getAllTasks().map { it.toDomain() }.associateBy { it.id }
            val existingMeta = dao.getMeta()
            val currentVersion = existingMeta?.version ?: 0
            val operationId = newId("op")
            val createdTaskIds = mutableListOf<String>()
            val newCandidateRows = mutableMapOf<String, CandidateEntity>()
            val newEvents = mutableListOf<EventEntity>()
            var adoptedTaskId: String? = null
            var adjustmentId: String? = null
            var successMessage = ""
            var revisionConflict = false
            var failure: OperationResult? = null
            val existingConfirmedTaskIds = selected.mapNotNull { it.taskId }.toSet()
            val alreadyAllConfirmed = selected.all { it.taskId != null && existingTasks.containsKey(it.taskId) }
            val adoptCandidate = request.adoptCandidateId?.let { id -> selected.firstOrNull { it.id == id } }

            // 幂等：重复点确认（同一批候选都已确认）不重复建任务、不重复写日程。
            if (alreadyAllConfirmed) {
                val ownedTasks = existingConfirmedTaskIds.mapNotNull { existingTasks[it] }
                val adoptId = adoptCandidate?.taskId
                if (request.adoptCandidateId != null && adoptId != null) {
                    val existingBlock = blocks.firstOrNull { it.taskId == adoptId && it.kind == BlockKind.TASK }
                    if (existingBlock == null) {
                        return@withTransaction OperationResult(false, "这件事已经收下，但安排状态有变化，请重新打开核对。", revisionConflict = true)
                    }
                    return@withTransaction OperationResult(
                        success = true,
                        message = "这件事已经收下并安排好了，没有重复创建。",
                        adjustmentId = null,
                        taskIds = ownedTasks.map { it.id },
                        adoptedTaskId = adoptId,
                    )
                }
                return@withTransaction OperationResult(
                    success = true,
                    message = "这件事已经收下了，没有重复创建。",
                    taskIds = ownedTasks.map { it.id },
                )
            }

            if (request.adoptCandidateId != null && adoptCandidate == null) {
                return@withTransaction OperationResult(false, "要采用安排的事项不在这次选择里，请重新核对。")
            }
            if (request.adoptCandidateId != null && request.expectedScheduleVersion != null &&
                request.expectedScheduleVersion != currentVersion
            ) {
                return@withTransaction OperationResult(
                    success = false,
                    message = "安排刚有变化，重新看一下。",
                    revisionConflict = true,
                )
            }

            // 先把非采用的新任务建好（同一个 ID 用于之后的采用）
            val preparedTasks = mutableMapOf<String, Task>()
            for (candidate in selected) {
                val existingTask = candidate.taskId?.let { existingTasks[it] }
                if (existingTask != null) {
                    createdTaskIds += existingTask.id
                    continue
                }
                val taskId = newId("task")
                val task = candidate.toTask(draft, taskId, now)
                preparedTasks[candidate.id] = task
                createdTaskIds += taskId
            }

            if (request.adoptCandidateId != null) {
                val adopt = adoptCandidate!!
                val task = preparedTasks[adopt.id] ?: adopt.taskId?.let { existingTasks[it] }
                    ?: return@withTransaction OperationResult(false, "要采用安排的事项还没有准备好，请重新核对。")
                val baseVersion = request.expectedScheduleVersion ?: currentVersion
                if (baseVersion != currentVersion) {
                    return@withTransaction OperationResult(false, "安排刚有变化，重新看一下。", revisionConflict = true)
                }
                val proposal = engine.planTask(task, now.toLocalDate(), now, blocks)
                val proposedStart = proposal.suggestedStart
                val proposedEnd = proposal.suggestedEnd
                if (proposal.status != ScheduleStatus.READY || proposedStart == null || proposedEnd == null) {
                    failure = OperationResult(
                        success = false,
                        message = proposal.reasons.firstOrNull() ?: "按现在的条件，无法采用这个时段，请重新看一下。",
                        revisionConflict = true,
                    )
                } else if ((request.adoptStart != null && request.adoptStart != proposedStart) ||
                    (request.adoptEnd != null && request.adoptEnd != proposedEnd)
                ) {
                    failure = OperationResult(false, "安排刚有变化，重新看一下。", revisionConflict = true)
                } else {
                    val blockId = newId("block")
                    val block = ScheduleBlock(
                        id = blockId,
                        date = now.toLocalDate(),
                        start = proposedStart,
                        end = proposedEnd,
                        kind = BlockKind.TASK,
                        title = task.title,
                        taskId = task.id,
                        locked = false,
                        origin = BlockOrigin.PLAN,
                        note = "",
                        isDemo = task.isDemo,
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                    )
                    val reminders = planningReminders(
                        task = task,
                        block = block,
                        latestDeparture = proposal.latestDeparture,
                        closeAt = proposal.effectiveClose,
                        options = request.reminderOptions,
                        operationId = operationId,
                        now = now,
                    )
                    val change = ScheduleChange(
                        id = "plan-${task.id}",
                        taskId = task.id,
                        taskTitle = task.title,
                        oldBlockId = blockId,
                        oldStart = null,
                        oldEnd = null,
                        newStart = block.start,
                        newEnd = block.end,
                        reason = "采用建议时段：${hhmm(block.start)} 出发，${hhmm(block.end)} 办完。",
                        remainingMarginMinutes = proposal.remainingMarginMinutes,
                    )
                    val nextVersion = currentVersion + 1
                    val adjustment = AdjustmentRecord(
                        id = newId("adj"),
                        operationId = operationId,
                        kind = AdjustmentKind.PLAN_APPLY,
                        title = "采用安排：${task.title}",
                        reason = proposal.reasons.firstOrNull().orEmpty(),
                        taskId = task.id,
                        taskTitle = task.title,
                        baseVersion = currentVersion,
                        targetVersion = nextVersion,
                        createdAt = now,
                        beforeStatus = null,
                        afterStatus = null,
                        changes = listOf(change),
                        isDemo = task.isDemo,
                    )
                    dao.upsertBlocks(listOf(block.toEntity()))
                    dao.upsertReminders(reminders)
                    dao.insertAdjustment(adjustment.toEntity())
                    dao.upsertMeta(ScheduleMetaEntity(0, nextVersion))
                    newEvents += EventEntity(
                        id = newId("evt"),
                        taskId = task.id,
                        occurredAt = now,
                        kind = TaskEventKind.SCHEDULED,
                        title = "采用安排",
                        detail = "${hhmm(block.start)} 出发，${hhmm(block.end)} 办完${proposal.remainingMarginMinutes?.let { "，余量 $it 分钟" }.orEmpty()}。",
                        isDemo = task.isDemo,
                    )
                    adoptedTaskId = task.id
                    adjustmentId = adjustment.id
                    successMessage = "已采用 ${hhmm(block.start)}–${hhmm(block.end)}" +
                        if (reminders.isNotEmpty()) "，已登记 ${reminders.size} 个提醒" else ""
                }
            }
            if (failure != null) return@withTransaction failure!!

            for ((candidateId, task) in preparedTasks) {
                dao.upsertTask(task.toEntity())
                newEvents += EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.CONFIRMED,
                    title = "收下为待办",
                    detail = listOfNotNull(
                        task.deadlineTextSummary(),
                        task.location?.let { "地点：$it" },
                        task.materials.takeIf { it.isNotEmpty() }?.joinToString("、") { it.name }?.let { "材料：$it" },
                    ).joinToString("；"),
                    isDemo = task.isDemo,
                )
            }
            for (candidate in selected) {
                val taskId = candidate.taskId ?: preparedTasks[candidate.id]?.id ?: continue
                newCandidateRows[candidate.id] = candidate.copy(
                    selection = CandidateSelection.CONFIRMED,
                    taskId = taskId,
                    updatedAt = now,
                ).toEntity()
            }
            if (newCandidateRows.isNotEmpty()) dao.upsertCandidates(newCandidateRows.values.toList())
            if (newEvents.isNotEmpty()) dao.insertEvents(newEvents)

            val updatedCandidates = dao.getCandidatesForDraft(request.draftId).map { it.toDomain() }
            val newStatus = deriveDraftStatus(updatedCandidates)
            var updatedDraft = draft.copy(status = newStatus, updatedAt = now)
            if ((newStatus == DraftStatus.RESOLVED || newStatus == DraftStatus.DISCARDED) && !draft.imageKept) {
                attachmentToDelete = draft.attachmentPath
                updatedDraft = updatedDraft.copy(attachmentPath = null)
            }
            dao.upsertDraft(updatedDraft.toEntity())

            val message = when {
                successMessage.isNotBlank() -> successMessage
                createdTaskIds.isEmpty() -> "已处理，没有新增任务。"
                else -> "已收下 ${createdTaskIds.size} 件待办"
            }
            OperationResult(
                success = true,
                message = message,
                adjustmentId = adjustmentId,
                taskIds = createdTaskIds,
                adoptedTaskId = adoptedTaskId,
            )
        }
        if (result.success) attachmentToDelete?.let { safeDeleteAttachment(it) }
        return result
    }

    suspend fun createManualTask(input: ManualTaskInput, now: LocalDateTime): OperationResult {
        if (input.title.isBlank()) return OperationResult(false, "先写下要做什么。")
        val taskId = newId("task")
        val deadline = input.deadline
        val precision = if (deadline == null) DeadlinePrecision.NONE else input.deadlinePrecision
        val materials = input.materialsText.split(',', '，', '、', ';', '；', '\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { Material(name = it, ready = true, fromSource = false) }
        val task = Task(
            id = taskId,
            title = input.title.trim(),
            detail = input.detail.trim(),
            owner = "我",
            sourceDraftId = null,
            sourceLabel = "手动记录",
            sourceKind = null,
            sourceSentAt = null,
            sourceText = null,
            evidence = emptyList(),
            sourceExcerptRedacted = false,
            deadline = deadline,
            deadlinePrecision = precision,
            timezone = "Asia/Shanghai",
            windowStart = null,
            windowEnd = null,
            location = input.location?.trim()?.takeIf { it.isNotBlank() },
            materials = materials,
            walkMinutes = input.walkMinutes?.coerceAtLeast(0),
            queueMinutes = input.queueMinutes.coerceAtLeast(0),
            handlingMinutes = input.handlingMinutes?.coerceAtLeast(0),
            nextAction = null,
            status = TaskStatus.TODO,
            deferred = false,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            version = 1,
            isDemo = false,
        )
        database.withTransaction {
            dao.upsertTask(task.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.CONFIRMED,
                    title = "记一件事",
                    detail = task.deadlineTextSummary().ifBlank { "先记下来，时间和材料可以之后补。" },
                    isDemo = false,
                ),
            )
            if (input.reminderAtDeadline && deadline != null && precision == DeadlinePrecision.DATE_TIME) {
                dao.upsertReminder(
                    ReminderEntity(
                        id = newId("rem"),
                        taskId = taskId,
                        type = ReminderType.DEADLINE,
                        triggerAt = deadline,
                        title = "截止提醒：${task.title}",
                        body = "今天是截止日 ${hhmm(deadline)}，记得留出办理时间。",
                        status = ReminderStatus.PENDING_REGISTER,
                        operationId = newId("op"),
                        createdAt = now,
                        updatedAt = now,
                        isDemo = false,
                    ),
                )
            }
        }
        return OperationResult(true, "已记下「${task.title}」", taskIds = listOf(taskId))
    }

    // ---------------------------------------------------------------------
    // 内部工具
    // ---------------------------------------------------------------------

    private fun newId(prefix: String): String = "$prefix-${UUID.randomUUID()}"

    private fun hhmm(value: LocalDateTime): String = value.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    private fun Task.deadlineTextSummary(): String {
        val d = deadline ?: return ""
        return when (deadlinePrecision) {
            DeadlinePrecision.DATE -> "截止 ${d.monthValue}月${d.dayOfMonth}日（仅日期）"
            DeadlinePrecision.DATE_TIME -> "截止 ${d.monthValue}月${d.dayOfMonth}日 ${hhmm(d)}"
            DeadlinePrecision.NONE -> ""
        }
    }

    private fun planningReminders(
        task: Task,
        block: ScheduleBlock,
        latestDeparture: LocalDateTime?,
        closeAt: LocalDateTime?,
        options: ReminderOptions,
        operationId: String,
        now: LocalDateTime,
    ): List<ReminderEntity> {
        val list = mutableListOf<ReminderEntity>()
        val materialNames = task.materials.joinToString("、") { it.name }
        val location = task.location?.takeIf { it.isNotBlank() }
        val publicBody = buildString {
            append("${hhmm(block.start)} 从出发地动身")
            if (location != null) append("，去 $location")
            if (materialNames.isNotBlank()) append("，带好 $materialNames")
            append("。")
        }
        if (options.planDeparture) {
            list += ReminderEntity(
                id = newId("rem"),
                taskId = task.id,
                type = ReminderType.PLANNED_DEPARTURE,
                triggerAt = block.start,
                title = "该出发了：${task.title}",
                body = publicBody,
                status = ReminderStatus.PENDING_REGISTER,
                operationId = operationId,
                createdAt = now,
                updatedAt = now,
                isDemo = task.isDemo,
            )
        }
        val latest = latestDeparture
        if (options.latestDeparture && latest != null && latest.isAfter(now)) {
            list += ReminderEntity(
                id = newId("rem"),
                taskId = task.id,
                type = ReminderType.LATEST_DEPARTURE,
                triggerAt = latest,
                title = "最晚该出发了：${task.title}",
                body = "最晚 ${hhmm(latest)} 出发" + (closeAt?.let { "，才能在 ${hhmm(it)} 前办完。" } ?: "。"),
                status = ReminderStatus.PENDING_REGISTER,
                operationId = operationId,
                createdAt = now,
                updatedAt = now,
                isDemo = task.isDemo,
            )
        }
        return list.distinctBy { it.triggerAt }
    }

    // ---------------------------------------------------------------------
    // 固定安排、局部重排与采用建议
    // ---------------------------------------------------------------------

    suspend fun readSnapshot(): DataSnapshot {
        val meta = dao.getMeta()
        return DataSnapshot(
            drafts = dao.getAllDrafts().map { it.toDomain() },
            candidates = dao.getAllCandidates().map { it.toDomain() },
            tasks = dao.getAllTasks().map { it.toDomain() },
            followUps = dao.getAllFollowUps().map { it.toDomain() },
            blocks = dao.getAllBlocks().map { it.toDomain() },
            adjustments = dao.getAllAdjustments().map { it.toDomain() },
            events = dao.getAllEvents().map { it.toDomain() },
            reminders = dao.getAllReminders().map { it.toDomain() },
            scheduleVersion = meta?.version ?: 0,
        )
    }

    suspend fun computeReplan(rhythm: RhythmPreferences, now: LocalDateTime): ReplanProposal {
        val current = readSnapshot()
        return engine.replan(
            ReplanRequest(
                now = now,
                date = now.toLocalDate(),
                tasks = current.tasks.filter { it.isActive },
                blocks = current.blocks,
                baseVersion = current.scheduleVersion,
                rhythm = rhythm,
            ),
        )
    }

    suspend fun addFixedBlock(input: FixedBlockInput, now: LocalDateTime): OperationResult {
        val title = input.title.trim()
        if (title.isBlank()) return OperationResult(false, "先给这个安排起个名字。")
        if (!input.end.isAfter(input.start)) return OperationResult(false, "结束时间要晚于开始时间。")
        if (input.start.toLocalDate() != input.end.toLocalDate()) {
            return OperationResult(false, "比赛版先支持同一天内的固定安排。")
        }
        database.withTransaction {
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val block = ScheduleBlock(
                id = newId("block"),
                date = input.start.toLocalDate(),
                start = input.start,
                end = input.end,
                kind = input.kind,
                title = title,
                taskId = null,
                locked = input.locked,
                origin = BlockOrigin.USER,
                note = input.note.trim(),
                isDemo = input.isDemo,
                createdAt = now,
                updatedAt = now,
                version = 1,
            )
            val nextVersion = meta.version + 1
            dao.upsertBlock(block.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertAdjustment(
                AdjustmentRecord(
                    id = newId("adj"),
                    operationId = newId("op"),
                    kind = AdjustmentKind.MEETING_ADDED,
                    title = "加入${kindLabel(input.kind)}：$title",
                    reason = "${hhmm(input.start)}–${hhmm(input.end)}，${if (input.locked) "已锁定为硬约束" else "可手动调整"}。",
                    baseVersion = meta.version,
                    targetVersion = nextVersion,
                    createdAt = now,
                    isDemo = input.isDemo,
                ).toEntity(),
            )
        }
        return OperationResult(true, "已加入「$title」${hhmm(input.start)}–${hhmm(input.end)}")
    }

    suspend fun updateFixedBlock(
        blockId: String,
        title: String,
        start: LocalDateTime,
        end: LocalDateTime,
        locked: Boolean,
        now: LocalDateTime,
    ): OperationResult {
        val block = dao.getBlock(blockId)?.toDomain() ?: return OperationResult(false, "这个安排已经不在了。")
        if (block.kind == BlockKind.TASK) return OperationResult(false, "任务时段请在调整预览里修改。")
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return OperationResult(false, "先给这个安排起个名字。")
        if (!end.isAfter(start)) return OperationResult(false, "结束时间要晚于开始时间。")
        if (start.toLocalDate() != end.toLocalDate()) return OperationResult(false, "比赛版先支持同一天内的固定安排。")
        database.withTransaction {
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            val updated = block.copy(
                date = start.toLocalDate(),
                start = start,
                end = end,
                title = cleanTitle,
                locked = locked,
                updatedAt = now,
                version = block.version + 1,
            )
            dao.upsertBlock(updated.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertAdjustment(
                AdjustmentRecord(
                    id = newId("adj"),
                    operationId = newId("op"),
                    kind = AdjustmentKind.MEETING_CHANGED,
                    title = "调整${kindLabel(block.kind)}：$cleanTitle",
                    reason = "${hhmm(block.start)}–${hhmm(block.end)} → ${hhmm(start)}–${hhmm(end)}。",
                    baseVersion = meta.version,
                    targetVersion = nextVersion,
                    createdAt = now,
                    isDemo = block.isDemo,
                ).toEntity(),
            )
        }
        return OperationResult(true, "已更新「$cleanTitle」${hhmm(start)}–${hhmm(end)}")
    }

    suspend fun removeFixedBlock(blockId: String, now: LocalDateTime): OperationResult {
        val block = dao.getBlock(blockId)?.toDomain() ?: return OperationResult(false, "这个安排已经不在了。")
        if (block.kind == BlockKind.TASK) return OperationResult(false, "任务时段请通过完成、取消或调整来处理。")
        if (block.origin != BlockOrigin.USER) {
            return OperationResult(false, "演示中的固定安排不能单独删除；可在设置里重置演示。")
        }
        database.withTransaction {
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            dao.deleteBlock(block.id)
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertAdjustment(
                AdjustmentRecord(
                    id = newId("adj"),
                    operationId = newId("op"),
                    kind = AdjustmentKind.MEETING_CHANGED,
                    title = "移除${kindLabel(block.kind)}：${block.title}",
                    reason = "释放 ${hhmm(block.start)}–${hhmm(block.end)}。",
                    baseVersion = meta.version,
                    targetVersion = nextVersion,
                    createdAt = now,
                    isDemo = block.isDemo,
                ).toEntity(),
            )
        }
        return OperationResult(true, "已移除「${block.title}」，相关建议会重新计算。")
    }

    suspend fun applyReplan(
        proposal: ReplanProposal,
        selectedChangeIds: Set<String>,
        now: LocalDateTime,
    ): OperationResult {
        if (selectedChangeIds.isEmpty()) return OperationResult(false, "先勾选要采用的调整。")
        val result = database.withTransaction {
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val currentVersion = meta.version
            val blocks = dao.getAllBlocks().map { it.toDomain() }
            val tasks = dao.getAllTasks().map { it.toDomain() }
            val apply = engine.applySelection(
                ApplySelectionRequest(
                    proposal = proposal,
                    selectedChangeIds = selectedChangeIds,
                    currentBlocks = blocks,
                    tasks = tasks,
                    currentVersion = currentVersion,
                    now = now,
                ),
            )
            if (!apply.success) {
                val conflict = apply.failure == ApplyFailure.VERSION_CONFLICT ||
                    apply.failure == ApplyFailure.STALE_BLOCK ||
                    apply.failure == ApplyFailure.NEW_CONFLICT
                return@withTransaction OperationResult(
                    success = false,
                    message = if (conflict) "安排刚有变化，重新看一下。" else apply.message.ifBlank { "这次调整没有采用。" },
                    revisionConflict = conflict,
                )
            }
            val changes = proposal.changes.filter { it.id in selectedChangeIds }
            if (changes.isEmpty()) {
                return@withTransaction OperationResult(false, "选中的调整已经不存在，重新看一下。", revisionConflict = true)
            }
            val taskById = tasks.associateBy { it.id }
            val allReminders = dao.getAllReminders().map { it.toDomain() }
            val operationId = newId("op")
            val nextVersion = currentVersion + 1
            val updatedBlocks = apply.blocks
            val newEvents = mutableListOf<EventEntity>()
            var reusedReminderCount = 0
            for (change in changes) {
                val task = taskById[change.taskId] ?: continue
                val reminderPool = allReminders.filter { it.taskId == task.id }
                val reminderTypes = reminderPool
                    .filter { it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE }
                    .map { it.type }
                    .toSet()
                reminderPool
                    .filter { it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE }
                    .filter { it.status == ReminderStatus.PENDING_REGISTER || it.status == ReminderStatus.REGISTERED || it.status == ReminderStatus.PENDING_CANCEL }
                    .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
                val movedBlock = updatedBlocks.firstOrNull { it.id == change.oldBlockId } ?: updatedBlocks.firstOrNull { it.taskId == task.id && it.kind == BlockKind.TASK }
                if (movedBlock != null && reminderTypes.isNotEmpty()) {
                    val withoutOwn = updatedBlocks.filterNot { it.taskId == task.id && it.kind == BlockKind.TASK }
                    val plan = engine.planTask(task, now.toLocalDate(), now, withoutOwn)
                    val options = ReminderOptions(
                        planDeparture = ReminderType.PLANNED_DEPARTURE in reminderTypes,
                        latestDeparture = ReminderType.LATEST_DEPARTURE in reminderTypes,
                    )
                    val rebuilt = planningReminders(
                        task = task,
                        block = movedBlock,
                        latestDeparture = plan.latestDeparture,
                        closeAt = plan.effectiveClose,
                        options = options,
                        operationId = operationId,
                        now = now,
                    )
                    if (rebuilt.isNotEmpty()) {
                        dao.upsertReminders(rebuilt)
                        reusedReminderCount += rebuilt.size
                    }
                }
                newEvents += EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.REPLANNED,
                    title = "调整安排",
                    detail = "${rangeLabel(change.oldStart, change.oldEnd)} → ${rangeLabel(change.newStart, change.newEnd)}。${change.reason}",
                    isDemo = task.isDemo,
                )
            }
            val first = changes.first()
            val single = changes.size == 1
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = operationId,
                kind = AdjustmentKind.REPLAN_APPLY,
                title = if (single) "调整安排：${first.taskTitle}" else "调整 ${changes.size} 项安排",
                reason = changes.joinToString("；") { it.reason },
                taskId = if (single) first.taskId else null,
                taskTitle = if (single) first.taskTitle else null,
                baseVersion = currentVersion,
                targetVersion = nextVersion,
                createdAt = now,
                changes = changes,
                isDemo = changes.all { taskById[it.taskId]?.isDemo == true },
            )
            dao.upsertBlocks(updatedBlocks.map { it.toEntity() })
            if (newEvents.isNotEmpty()) dao.insertEvents(newEvents)
            dao.insertAdjustment(adjustment.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            val message = if (single) {
                "已调整：${first.taskTitle} ${hhmm(first.newStart!!)}–${hhmm(first.newEnd!!)}" +
                    if (reusedReminderCount > 0) "，提醒已更新" else ""
            } else {
                "已采用 ${changes.size} 项调整" + if (reusedReminderCount > 0) "，提醒已更新" else ""
            }
            OperationResult(
                success = true,
                message = message,
                adjustmentId = adjustment.id,
                taskIds = changes.map { it.taskId },
            )
        }
        return result
    }

    suspend fun adoptTaskPlan(
        taskId: String,
        adoptStart: LocalDateTime,
        adoptEnd: LocalDateTime,
        expectedVersion: Int,
        reminderOptions: ReminderOptions,
        now: LocalDateTime,
    ): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束，不需要再安排。")
            if (task.status == TaskStatus.WAITING) return@withTransaction OperationResult(false, "还在等材料或回复，先记录收到结果再安排办理。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            if (meta.version != expectedVersion) {
                return@withTransaction OperationResult(false, "安排刚有变化，重新看一下。", revisionConflict = true)
            }
            val blocks = dao.getAllBlocks().map { it.toDomain() }
            if (blocks.any { it.taskId == taskId && it.kind == BlockKind.TASK }) {
                return@withTransaction OperationResult(false, "这件事已经有时段了；如需移动，请在计划里查看调整预览。")
            }
            val proposal = engine.planTask(task, now.toLocalDate(), now, blocks)
            if (proposal.status != ScheduleStatus.READY || proposal.suggestedStart == null || proposal.suggestedEnd == null) {
                return@withTransaction OperationResult(false, proposal.reasons.firstOrNull() ?: "按现在的条件还排不进去。", revisionConflict = true)
            }
            if (proposal.suggestedStart != adoptStart || proposal.suggestedEnd != adoptEnd) {
                return@withTransaction OperationResult(false, "安排刚有变化，重新看一下。", revisionConflict = true)
            }
            val operationId = newId("op")
            val nextVersion = meta.version + 1
            val block = ScheduleBlock(
                id = newId("block"),
                date = now.toLocalDate(),
                start = adoptStart,
                end = adoptEnd,
                kind = BlockKind.TASK,
                title = task.title,
                taskId = task.id,
                locked = false,
                origin = BlockOrigin.PLAN,
                note = "",
                isDemo = task.isDemo,
                createdAt = now,
                updatedAt = now,
                version = 1,
            )
            val reminders = planningReminders(task, block, proposal.latestDeparture, proposal.effectiveClose, reminderOptions, operationId, now)
            val change = ScheduleChange(
                id = "plan-${task.id}",
                taskId = task.id,
                taskTitle = task.title,
                oldBlockId = block.id,
                oldStart = null,
                oldEnd = null,
                newStart = block.start,
                newEnd = block.end,
                reason = "采用建议时段：${hhmm(block.start)} 出发，${hhmm(block.end)} 办完。",
                remainingMarginMinutes = proposal.remainingMarginMinutes,
            )
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = operationId,
                kind = AdjustmentKind.PLAN_APPLY,
                title = "采用安排：${task.title}",
                reason = proposal.reasons.firstOrNull().orEmpty(),
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = nextVersion,
                createdAt = now,
                changes = listOf(change),
                isDemo = task.isDemo,
            )
            val updatedTask = task.copy(
                deferred = false,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.upsertTask(updatedTask.toEntity())
            dao.upsertBlock(block.toEntity())
            dao.upsertReminders(reminders)
            dao.insertAdjustment(adjustment.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.SCHEDULED,
                    title = "采用安排",
                    detail = "${hhmm(block.start)} 出发，${hhmm(block.end)} 办完" +
                        (proposal.remainingMarginMinutes?.let { "，余量 $it 分钟" } ?: "") + "。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(
                success = true,
                message = "已采用 ${hhmm(block.start)}–${hhmm(block.end)}" + if (reminders.isNotEmpty()) "，已登记 ${reminders.size} 个提醒" else "",
                adjustmentId = adjustment.id,
                taskIds = listOf(task.id),
                adoptedTaskId = task.id,
            )
        }
    }

    // ---------------------------------------------------------------------
    // 完成、取消、等待与跟进
    // ---------------------------------------------------------------------

    suspend fun completeTask(taskId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(true, "这件事已经结束了。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            val taskBlocks = dao.getBlocksForTask(taskId).map { it.toDomain() }
            val changes = taskBlocks.map { block ->
                ScheduleChange(
                    id = "complete-${block.id}",
                    taskId = task.id,
                    taskTitle = task.title,
                    oldBlockId = block.id,
                    oldStart = block.start,
                    oldEnd = block.end,
                    newStart = null,
                    newEnd = null,
                    reason = "办完时释放时段。",
                )
            }
            val allReminders = dao.getRemindersForTask(taskId).map { it.toDomain() }
            allReminders.filter { it.isLive() }.forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            dao.getFollowUpsForTask(taskId).map { it.toDomain() }.filter { it.active }.forEach { followUp ->
                dao.upsertFollowUp(
                    followUp.copy(active = false, lastResult = FollowUpResult.CANCELLED, updatedAt = now, isDemo = task.isDemo).toEntity(),
                )
            }
            val updated = task.copy(
                status = TaskStatus.DONE,
                completedAt = now,
                updatedAt = now,
                version = task.version + 1,
                nextAction = null,
                deferred = false,
            )
            dao.upsertTask(updated.toEntity())
            taskBlocks.forEach { dao.deleteBlock(it.id) }
            dao.upsertMeta(meta.copy(version = nextVersion))
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.COMPLETE,
                title = "已完成：${task.title}",
                reason = "释放办理时段并撤掉未来提醒；误点可撤销。",
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = nextVersion,
                createdAt = now,
                beforeStatus = task.status,
                afterStatus = TaskStatus.DONE,
                changes = changes,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.COMPLETED,
                    title = "已办完：${task.title}",
                    detail = "${hhmm(now)} 标记完成，未来提醒已撤下。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(
                success = true,
                message = "已完成「${task.title}」",
                adjustmentId = adjustment.id,
                taskIds = listOf(task.id),
            )
        }
    }

    suspend fun cancelTask(taskId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(true, "这件事已经结束了。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            val taskBlocks = dao.getBlocksForTask(taskId).map { it.toDomain() }
            val changes = taskBlocks.map { block ->
                ScheduleChange(
                    id = "cancel-${block.id}",
                    taskId = task.id,
                    taskTitle = task.title,
                    oldBlockId = block.id,
                    oldStart = block.start,
                    oldEnd = block.end,
                    newStart = null,
                    newEnd = null,
                    reason = "结束此事时释放时段。",
                )
            }
            dao.getRemindersForTask(taskId).map { it.toDomain() }.filter { it.isLive() }.forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            dao.getFollowUpsForTask(taskId).map { it.toDomain() }.filter { it.active }.forEach { followUp ->
                dao.upsertFollowUp(followUp.copy(active = false, lastResult = FollowUpResult.CANCELLED, updatedAt = now).toEntity())
            }
            val updated = task.copy(
                status = TaskStatus.CANCELLED,
                updatedAt = now,
                version = task.version + 1,
                nextAction = null,
                deferred = false,
            )
            dao.upsertTask(updated.toEntity())
            taskBlocks.forEach { dao.deleteBlock(it.id) }
            dao.upsertMeta(meta.copy(version = nextVersion))
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.CANCEL,
                title = "结束此事：${task.title}",
                reason = "释放时段并撤掉未来提醒；误点可撤销。",
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = nextVersion,
                createdAt = now,
                beforeStatus = task.status,
                afterStatus = TaskStatus.CANCELLED,
                changes = changes,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.CANCELLED,
                    title = "结束此事：${task.title}",
                    detail = "用户明确结束，未来提醒已撤下。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(true, "已结束「${task.title}」", adjustmentId = adjustment.id, taskIds = listOf(task.id))
        }
    }

    suspend fun markFollowUpAsked(taskId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束，不需要再跟进。")
            val followUps = dao.getFollowUpsForTask(taskId).map { it.toDomain() }
            val active = followUps.firstOrNull { it.active }
                ?: return@withTransaction OperationResult(false, "现在没有约好的跟进；可以再约一次。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val updatedFollowUp = active.copy(
                active = false,
                lastContactedAt = now,
                lastResult = FollowUpResult.STILL_WAITING,
                updatedAt = now,
            )
            dao.upsertFollowUp(updatedFollowUp.toEntity())
            dao.getRemindersForTask(taskId).map { it.toDomain() }
                .filter { it.type == ReminderType.FOLLOW_UP && it.isLive() }
                .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            val nextText = if (task.title.contains("报销")) "等小周回复发票" else "等对方回复"
            val updatedTask = task.copy(nextAction = nextText, updatedAt = now, version = task.version + 1)
            dao.upsertTask(updatedTask.toEntity())
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.FOLLOW_UP,
                title = "跟进一次：${task.title}",
                reason = "已问过一次，仍在等${active.waitingFor}；主任务仍未办结。",
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = meta.version,
                createdAt = now,
                beforeStatus = task.status,
                afterStatus = task.status,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.FOLLOW_UP_ASKED,
                    title = "已问过一次进度",
                    detail = "已联系，仍在等${active.waitingFor}。跟进提醒结束，但主任务继续保持“等待中”。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(true, "已记下这次跟进，仍在等${active.waitingFor}。", taskIds = listOf(task.id))
        }
    }

    suspend fun scheduleFollowUp(taskId: String, nextContactAt: LocalDateTime, note: String, now: LocalDateTime): OperationResult {
        if (!nextContactAt.isAfter(now)) return OperationResult(false, "下一次跟进要约在现在之后。")
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束，不需要再跟进。")
            val existing = dao.getFollowUpsForTask(taskId).map { it.toDomain() }.maxByOrNull { it.createdAt }
            val waitingFor = existing?.waitingFor?.takeIf { it.isNotBlank() }
                ?: task.materials.filter { !it.ready }.joinToString("、") { it.name }.ifBlank { "对方的回复" }
            val followUp = if (existing != null) {
                existing.copy(
                    active = true,
                    nextContactAt = nextContactAt,
                    lastResult = FollowUpResult.PENDING,
                    note = note.ifBlank { existing.note },
                    updatedAt = now,
                )
            } else {
                FollowUp(
                    id = newId("fu"),
                    taskId = taskId,
                    waitingFor = waitingFor,
                    nextContactAt = nextContactAt,
                    note = note,
                    active = true,
                    lastResult = FollowUpResult.PENDING,
                    createdAt = now,
                    updatedAt = now,
                    isDemo = task.isDemo,
                )
            }
            dao.getRemindersForTask(taskId).map { it.toDomain() }
                .filter { it.type == ReminderType.FOLLOW_UP && it.isLive() }
                .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            dao.upsertFollowUp(followUp.toEntity())
            dao.upsertReminder(
                ReminderEntity(
                    id = newId("rem"),
                    taskId = taskId,
                    type = ReminderType.FOLLOW_UP,
                    triggerAt = nextContactAt,
                    title = "再问一次：${task.title}",
                    body = "约好的跟进时间到了：${waitingFor}。问完记得记下结果。",
                    status = ReminderStatus.PENDING_REGISTER,
                    operationId = newId("op"),
                    createdAt = now,
                    updatedAt = now,
                    isDemo = task.isDemo,
                ),
            )
            val nextAction = if (task.title.contains("报销")) "问发票进度" else "跟进${task.title}"
            val updatedTask = task.copy(
                status = TaskStatus.WAITING,
                nextAction = nextAction,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.upsertTask(updatedTask.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.UPDATED,
                    title = "约了下次跟进",
                    detail = "${nextContactAt.monthValue}月${nextContactAt.dayOfMonth}日 ${hhmm(nextContactAt)} 再跟进一次：${followUp.waitingFor}。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(
                success = true,
                message = "已约好 ${nextContactAt.monthValue}月${nextContactAt.dayOfMonth}日 ${hhmm(nextContactAt)} 再跟进。",
                taskIds = listOf(taskId),
            )
        }
    }

    suspend fun markMaterialsReceived(taskId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束，不需要再收材料。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val unready = task.materials.filter { !it.ready }
            if (task.status != TaskStatus.WAITING && unready.isEmpty()) {
                return@withTransaction OperationResult(true, "材料已经齐了，可以直接继续办理。")
            }
            val updatedMaterials = task.materials.map { it.copy(ready = true) }
            val nextText = if (task.title.contains("报销")) "提交报销单" else "继续办理"
            val updated = task.copy(
                detail = if (task.title.contains("报销")) "发票已收到，下一步提交报销单；提交前预留 10 分钟。" else task.detail,
                materials = updatedMaterials,
                status = TaskStatus.TODO,
                nextAction = nextText,
                deferred = false,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.getFollowUpsForTask(taskId).map { it.toDomain() }.filter { it.active }.forEach { followUp ->
                dao.upsertFollowUp(
                    followUp.copy(active = false, lastResult = FollowUpResult.RECEIVED, updatedAt = now).toEntity(),
                )
            }
            dao.getRemindersForTask(taskId).map { it.toDomain() }
                .filter { it.type == ReminderType.FOLLOW_UP && it.isLive() }
                .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            dao.upsertTask(updated.toEntity())
            val title = if (task.title.contains("报销")) "已收到发票" else "材料已收到"
            val detail = "下一步：$nextText。" + (task.deadline?.let {
                "原截止不变：${it.monthValue}月${it.dayOfMonth}日 ${hhmm(it)}。"
            } ?: "")
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.MATERIALS_RECEIVED,
                    title = title,
                    detail = detail,
                    isDemo = task.isDemo,
                ),
            )
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.RECEIVE_MATERIALS,
                title = "$title：${task.title}",
                reason = "材料备齐后从“等待中”回到“待办”，可继续安排办理；原截止保留。",
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = meta.version,
                createdAt = now,
                beforeStatus = task.status,
                afterStatus = TaskStatus.TODO,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            OperationResult(
                success = true,
                message = "$title，下一步：$nextText" + (task.deadline?.let { "（截止 ${it.monthValue}月${it.dayOfMonth}日 ${hhmm(it)} 不变）" } ?: ""),
                adjustmentId = adjustment.id,
                taskIds = listOf(taskId),
            )
        }
    }

    suspend fun deferTask(taskId: String, now: LocalDateTime): OperationResult {
        val task = dao.getTask(taskId)?.toDomain() ?: return OperationResult(false, "这件事已经不在了。")
        if (task.isTerminal) return OperationResult(false, "这件事已经结束。")
        val updated = task.copy(
            deferred = true,
            nextAction = "暂待处理",
            updatedAt = now,
            version = task.version + 1,
        )
        database.withTransaction {
            dao.upsertTask(updated.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.UPDATED,
                    title = "暂待处理",
                    detail = "保留原截止、原句和当前安排记录，稍后可在收件箱里找回。",
                    isDemo = task.isDemo,
                ),
            )
        }
        return OperationResult(true, "已暂待处理，原截止与摘录都还在。", taskIds = listOf(taskId))
    }

    suspend fun resumeTask(taskId: String, now: LocalDateTime): OperationResult {
        val task = dao.getTask(taskId)?.toDomain() ?: return OperationResult(false, "这件事已经不在了。")
        if (task.isTerminal) return OperationResult(false, "这件事已经结束。")
        val updated = task.copy(
            deferred = false,
            nextAction = if (task.nextAction == "暂待处理") null else task.nextAction,
            updatedAt = now,
            version = task.version + 1,
        )
        database.withTransaction {
            dao.upsertTask(updated.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.UPDATED,
                    title = "重新处理",
                    detail = "重新纳入今天的判断。",
                    isDemo = task.isDemo,
                ),
            )
        }
        return OperationResult(true, "已重新纳入今天的判断。", taskIds = listOf(taskId))
    }

    suspend fun updateTaskTiming(taskId: String, input: TaskTimingInput, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            val oldBlocks = dao.getBlocksForTask(taskId).map { it.toDomain() }
            val changes = oldBlocks.map { block ->
                ScheduleChange(
                    id = "timing-${block.id}",
                    taskId = task.id,
                    taskTitle = task.title,
                    oldBlockId = block.id,
                    oldStart = block.start,
                    oldEnd = block.end,
                    newStart = null,
                    newEnd = null,
                    reason = "补充用时或条件后，沿用旧时段不再可靠，先放回待安排。",
                )
            }
            dao.getRemindersForTask(taskId).map { it.toDomain() }
                .filter {
                    (it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE) && it.isLive()
                }
                .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            oldBlocks.forEach { dao.deleteBlock(it.id) }
            val updated = task.copy(
                walkMinutes = input.walkMinutes?.coerceAtLeast(0),
                queueMinutes = input.queueMinutes.coerceAtLeast(0),
                handlingMinutes = input.handlingMinutes?.coerceAtLeast(0),
                windowStart = input.windowStart,
                windowEnd = input.windowEnd,
                nextAction = if (task.status == TaskStatus.WAITING) task.nextAction else "按新条件重新安排",
                deferred = false,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.upsertTask(updated.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.UPDATED,
                    title = "补充用时与条件",
                    detail = "步行 ${input.walkMinutes ?: "待补"}′ · 排队 ${input.queueMinutes}′ · 办理 ${input.handlingMinutes ?: "待补"}′" +
                        (input.windowStart?.let { "；窗口 ${hhmm(it)}–${input.windowEnd?.let { end -> hhmm(end) } ?: "?"}" } ?: ""),
                    isDemo = task.isDemo,
                ),
            )
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.RESCHEDULE,
                title = "补充条件：${task.title}",
                reason = "用时或办理窗口变化后，重新核对最晚出发；旧时段已放回待安排。",
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = nextVersion,
                createdAt = now,
                changes = changes,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            OperationResult(true, "已更新用时与条件，按新的信息重新判断。", adjustmentId = adjustment.id, taskIds = listOf(taskId))
        }
    }

    suspend fun recordNewPromise(
        taskId: String,
        newDeadline: LocalDateTime,
        note: String,
        now: LocalDateTime,
    ): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            if (task.isTerminal) return@withTransaction OperationResult(false, "这件事已经结束。")
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val nextVersion = meta.version + 1
            val oldBlocks = dao.getBlocksForTask(taskId).map { it.toDomain() }
            val changes = oldBlocks.map { block ->
                ScheduleChange(
                    id = "promise-${block.id}",
                    taskId = task.id,
                    taskTitle = task.title,
                    oldBlockId = block.id,
                    oldStart = block.start,
                    oldEnd = block.end,
                    newStart = null,
                    newEnd = null,
                    reason = "记录新约定后，旧时段需要重新安排。",
                )
            }
            val sameDateWindowStart = task.windowStart?.takeIf { it.toLocalDate() == newDeadline.toLocalDate() && it.isBefore(newDeadline) }
            val hadWindow = task.windowStart != null || task.windowEnd != null
            val updated = task.copy(
                deadline = newDeadline,
                deadlinePrecision = DeadlinePrecision.DATE_TIME,
                windowStart = sameDateWindowStart,
                windowEnd = if (hadWindow) newDeadline else task.windowEnd,
                nextAction = "按新约定重新安排",
                deferred = false,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.getRemindersForTask(taskId).map { it.toDomain() }
                .filter {
                    (it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE) && it.isLive()
                }
                .forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            oldBlocks.forEach { dao.deleteBlock(it.id) }
            dao.upsertTask(updated.toEntity())
            dao.upsertMeta(meta.copy(version = nextVersion))
            val adjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = newId("op"),
                kind = AdjustmentKind.RESCHEDULE,
                title = "记录新约定：${task.title}",
                reason = "与对方确认新的约定，原时段释放，等待重新安排。${note.trim()}".trim(),
                taskId = task.id,
                taskTitle = task.title,
                baseVersion = meta.version,
                targetVersion = nextVersion,
                createdAt = now,
                changes = changes,
                isDemo = task.isDemo,
            )
            dao.insertAdjustment(adjustment.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = task.id,
                    occurredAt = now,
                    kind = TaskEventKind.UPDATED,
                    title = "记下新约定",
                    detail = "${newDeadline.monthValue}月${newDeadline.dayOfMonth}日 ${hhmm(newDeadline)} 前再去。${note.trim()}".trim(),
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(
                success = true,
                message = "已记下新约定：${newDeadline.monthValue}月${newDeadline.dayOfMonth}日 ${hhmm(newDeadline)} 前。去首页看新的安排。",
                adjustmentId = adjustment.id,
                taskIds = listOf(task.id),
            )
        }
    }

    suspend fun deleteTask(taskId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            val meta = dao.getMeta()
            val hadBlocks = dao.getBlocksForTask(taskId).isNotEmpty()
            dao.deleteBlocksForTask(taskId)
            dao.deleteRemindersForTask(taskId)
            dao.deleteFollowUpsForTask(taskId)
            dao.deleteEventsForTask(taskId)
            dao.deleteAdjustmentsForTask(taskId)
            dao.deleteTask(taskId)
            if (meta != null && hadBlocks) dao.upsertMeta(meta.copy(version = meta.version + 1))
            OperationResult(true, "已删除「${task.title}」。", taskIds = listOf(taskId))
        }
    }

    suspend fun redactExcerpt(taskId: String, now: LocalDateTime): OperationResult {
        var attachmentToDelete: String? = null
        val result = database.withTransaction {
            val task = dao.getTask(taskId)?.toDomain() ?: return@withTransaction OperationResult(false, "这件事已经不在了。")
            val sourceDraftId = task.sourceDraftId
            if (sourceDraftId != null) {
                attachmentToDelete = dao.getDraft(sourceDraftId)?.attachmentPath
                dao.deleteCandidatesForDraft(sourceDraftId)
                dao.deleteDraft(sourceDraftId)
            }
            val updated = task.copy(
                sourceText = null,
                evidence = emptyList(),
                sourceDraftId = null,
                sourceExcerptRedacted = true,
                updatedAt = now,
                version = task.version + 1,
            )
            dao.upsertTask(updated.toEntity())
            dao.insertEvent(
                EventEntity(
                    id = newId("evt"),
                    taskId = taskId,
                    occurredAt = now,
                    kind = TaskEventKind.EXCERPT_DELETED,
                    title = "删除原文与截图",
                    detail = "只保留你确认过的字段；关联的截图副本、候选和原文摘录一并清除。",
                    isDemo = task.isDemo,
                ),
            )
            OperationResult(true, "已删除原文与截图副本，只保留确认过的字段。", taskIds = listOf(taskId))
        }
        if (result.success) attachmentToDelete?.let { safeDeleteAttachment(it) }
        return result
    }

    suspend fun clearDemoData(): Int {
        val demoAttachments = dao.getAllDrafts().filter { it.isDemo }.mapNotNull { it.attachmentPath }
        var removed = 0
        database.withTransaction {
            removed = dao.getAllTasks().count { it.isDemo } + dao.getAllDrafts().count { it.isDemo }
            val meta = dao.getMeta()
            dao.clearDemoAdjustments()
            dao.clearDemoEvents()
            dao.clearDemoReminders()
            dao.clearDemoBlocks()
            dao.clearDemoFollowUps()
            dao.clearDemoCandidates()
            dao.clearDemoDrafts()
            dao.clearDemoTasks()
            if (meta != null) dao.upsertMeta(meta.copy(version = meta.version + 1))
        }
        demoAttachments.forEach { safeDeleteAttachment(it) }
        return removed
    }

    suspend fun clearAllData() {
        val attachments = dao.getAllDrafts().mapNotNull { it.attachmentPath }
        withContext(Dispatchers.IO) { database.clearAllTables() }
        attachments.forEach { safeDeleteAttachment(it) }
        ensureMeta()
    }

    suspend fun undoAdjustment(adjustmentId: String, now: LocalDateTime): OperationResult {
        return database.withTransaction {
            val adjEntity = dao.getAdjustment(adjustmentId)
                ?: return@withTransaction OperationResult(false, "这条变更记录已经不在了。")
            val adj = adjEntity.toDomain()
            if (adj.undone) return@withTransaction OperationResult(false, "这次变更已经撤销过了。")
            if (adj.kind == AdjustmentKind.UNDO) {
                return@withTransaction OperationResult(false, "撤销记录不能再撤销。")
            }
            if (adj.kind !in setOf(AdjustmentKind.PLAN_APPLY, AdjustmentKind.REPLAN_APPLY, AdjustmentKind.COMPLETE, AdjustmentKind.CANCEL)) {
                return@withTransaction OperationResult(false, "这次操作只留作记录，没有可撤销的时间安排。")
            }
            val meta = dao.getMeta() ?: ScheduleMetaEntity(0, 0).also { dao.upsertMeta(it) }
            val currentVersion = meta.version
            val blocks = dao.getAllBlocks().map { it.toDomain() }.toMutableList()
            val tasks = dao.getAllTasks().map { it.toDomain() }.associateBy { it.id }.toMutableMap()
            val allReminders = dao.getAllReminders().map { it.toDomain() }
            val changes = adj.changes

            // 先核对“撤销”的目标仍是当前有效状态。若后来又被改过，不能覆盖最新安排。
            for (change in changes) {
                val current = blocks.firstOrNull { it.id == change.oldBlockId }
                when {
                    change.isCreate || change.isMove -> {
                        if (current == null || current.start != change.newStart || current.end != change.newEnd) {
                            return@withTransaction OperationResult(
                                false,
                                "这个安排后来又被改过，请先在任务详情里核对最新变更。",
                            )
                        }
                    }
                    change.isRemove -> {
                        if (current != null) {
                            return@withTransaction OperationResult(
                                false,
                                "这个时段后来又被占用，请先核对当前安排。",
                            )
                        }
                    }
                }
            }

            val nextVersion = currentVersion + 1
            val operationId = newId("op")
            val inverseChanges = mutableListOf<ScheduleChange>()
            val touchedTasks = linkedSetOf<String>()
            val restoredBlockIds = mutableSetOf<String>()
            var restoredCount = 0
            var unscheduledCount = 0

            for (change in changes) {
                val task = tasks[change.taskId] ?: continue
                touchedTasks += task.id
                val currentBlock = blocks.firstOrNull { it.id == change.oldBlockId }
                if (currentBlock != null) blocks.removeAll { it.id == currentBlock.id }

                if (change.isCreate) {
                    inverseChanges += ScheduleChange(
                        id = "undo-${change.id}",
                        taskId = task.id,
                        taskTitle = task.title,
                        oldBlockId = change.oldBlockId,
                        oldStart = change.newStart,
                        oldEnd = change.newEnd,
                        newStart = null,
                        newEnd = null,
                        reason = "撤销这次采用，放回待安排。",
                    )
                    continue
                }
                val oldStart = change.oldStart
                val oldEnd = change.oldEnd
                if (oldStart != null && oldEnd != null && canRestoreBlock(task, oldStart, oldEnd, blocks, now)) {
                    val restoredId = change.oldBlockId ?: newId("block")
                    blocks += ScheduleBlock(
                        id = restoredId,
                        date = oldStart.toLocalDate(),
                        start = oldStart,
                        end = oldEnd,
                        kind = BlockKind.TASK,
                        title = task.title,
                        taskId = task.id,
                        locked = false,
                        origin = BlockOrigin.REPLAN,
                        note = "撤销恢复",
                        isDemo = task.isDemo,
                        createdAt = now,
                        updatedAt = now,
                        version = 1,
                    )
                    restoredBlockIds += restoredId
                    restoredCount++
                    inverseChanges += if (change.isMove) {
                        ScheduleChange(
                            id = "undo-${change.id}",
                            taskId = task.id,
                            taskTitle = task.title,
                            oldBlockId = change.oldBlockId,
                            oldStart = change.newStart,
                            oldEnd = change.newEnd,
                            newStart = oldStart,
                            newEnd = oldEnd,
                            reason = "撤销：恢复原安排。",
                        )
                    } else {
                        ScheduleChange(
                            id = "undo-${change.id}",
                            taskId = task.id,
                            taskTitle = task.title,
                            oldBlockId = change.oldBlockId,
                            oldStart = null,
                            oldEnd = null,
                            newStart = oldStart,
                            newEnd = oldEnd,
                            reason = "撤销：恢复原时段。",
                        )
                    }
                } else {
                    unscheduledCount++
                    inverseChanges += ScheduleChange(
                        id = "undo-${change.id}",
                        taskId = task.id,
                        taskTitle = task.title,
                        oldBlockId = change.oldBlockId,
                        oldStart = if (change.isMove) change.newStart else null,
                        oldEnd = if (change.isMove) change.newEnd else null,
                        newStart = null,
                        newEnd = null,
                        reason = "撤销：原时段已不可用，放回待安排。",
                    )
                }
            }

            // 先撤掉所涉及任务的旧发/最新出发提醒，再按恢复后的时段重建同类型的提醒。
            for (taskId in touchedTasks) {
                allReminders.filter {
                    it.taskId == taskId &&
                        (it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE) &&
                        it.isLive()
                }.forEach { dao.updateReminderStatus(it.id, ReminderStatus.CANCELLED, now) }
            }

            if (adj.kind == AdjustmentKind.COMPLETE || adj.kind == AdjustmentKind.CANCEL) {
                val taskId = adj.taskId ?: changes.firstOrNull()?.taskId
                val task = taskId?.let { tasks[it] }
                if (task != null) {
                    val restoredStatus = adj.beforeStatus ?: TaskStatus.TODO
                    val updatedTask = task.copy(
                        status = restoredStatus,
                        completedAt = null,
                        deferred = false,
                        updatedAt = now,
                        version = task.version + 1,
                        nextAction = if (restoredStatus == TaskStatus.WAITING) {
                            if (task.title.contains("报销")) "问发票进度" else "跟进${task.title}"
                        } else {
                            null
                        },
                    )
                    tasks[task.id] = updatedTask
                    dao.upsertTask(updatedTask.toEntity())
                    touchedTasks += task.id
                    if (restoredStatus == TaskStatus.WAITING) {
                        val recent = dao.getFollowUpsForTask(task.id).map { it.toDomain() }.maxByOrNull { it.updatedAt }
                        if (recent != null) {
                            dao.upsertFollowUp(
                                recent.copy(
                                    active = true,
                                    lastResult = FollowUpResult.PENDING,
                                    nextContactAt = recent.nextContactAt ?: now,
                                    updatedAt = now,
                                ).toEntity(),
                            )
                        }
                    }
                }
            }

            for (block in blocks.filter { it.id in restoredBlockIds }) {
                val task = tasks[block.taskId] ?: continue
                val reminderTypes = allReminders.filter {
                    it.taskId == task.id &&
                        (it.type == ReminderType.PLANNED_DEPARTURE || it.type == ReminderType.LATEST_DEPARTURE)
                }.map { it.type }.toSet()
                if (reminderTypes.isEmpty()) continue
                val withoutOwn = blocks.filterNot { it.taskId == task.id && it.kind == BlockKind.TASK }
                val plan = engine.planTask(task, block.date, now, withoutOwn)
                val rebuilt = planningReminders(
                    task = task,
                    block = block,
                    latestDeparture = plan.latestDeparture,
                    closeAt = plan.effectiveClose,
                    options = ReminderOptions(
                        planDeparture = ReminderType.PLANNED_DEPARTURE in reminderTypes,
                        latestDeparture = ReminderType.LATEST_DEPARTURE in reminderTypes,
                    ),
                    operationId = operationId,
                    now = now,
                )
                if (rebuilt.isNotEmpty()) dao.upsertReminders(rebuilt)
            }

            val reason = when {
                changes.isEmpty() -> "已撤回这次操作，未涉及时间安排。"
                restoredCount > 0 && unscheduledCount > 0 -> "恢复了 $restoredCount 项；另有 $unscheduledCount 项的原时段已被占用或已过去，已放回待安排。"
                restoredCount > 0 -> "已恢复 $restoredCount 项原安排，没有覆盖后来的新安排。"
                unscheduledCount > 0 -> "原时段已被占用或已过去，$unscheduledCount 项放回待安排，没有覆盖新安排。"
                else -> "已撤回这次安排，任务放回待安排。"
            }
            val undoTitle = "撤销：${adj.title}"
            val undoAdjustment = AdjustmentRecord(
                id = newId("adj"),
                operationId = operationId,
                kind = AdjustmentKind.UNDO,
                title = undoTitle,
                reason = reason,
                taskId = adj.taskId,
                taskTitle = adj.taskTitle,
                baseVersion = currentVersion,
                targetVersion = nextVersion,
                createdAt = now,
                beforeStatus = adj.afterStatus,
                afterStatus = adj.beforeStatus,
                changes = inverseChanges,
                undoOf = adj.id,
                isDemo = adj.isDemo,
            )
            dao.upsertBlocks(blocks.map { it.toEntity() })
            dao.setAdjustmentUndone(adj.id, true)
            dao.upsertMeta(meta.copy(version = nextVersion))
            dao.insertAdjustment(undoAdjustment.toEntity())
            touchedTasks.forEach { taskId ->
                dao.insertEvent(
                    EventEntity(
                        id = newId("evt"),
                        taskId = taskId,
                        occurredAt = now,
                        kind = TaskEventKind.UNDONE,
                        title = undoTitle,
                        detail = reason,
                        isDemo = adj.isDemo,
                    ),
                )
            }
            OperationResult(
                success = true,
                message = reason,
                adjustmentId = undoAdjustment.id,
                taskIds = touchedTasks.toList(),
            )
        }
    }

    private fun canRestoreBlock(
        task: Task,
        start: LocalDateTime,
        end: LocalDateTime,
        blocks: List<ScheduleBlock>,
        now: LocalDateTime,
    ): Boolean {
        if (start.isBefore(now)) return false
        if (!end.isAfter(start)) return false
        val close = task.effectiveCloseOrNull()
        if (close != null && end.isAfter(close)) return false
        if (blocks.any { it.start.isBefore(end) && it.end.isAfter(start) }) return false
        return true
    }

    private fun kindLabel(kind: BlockKind): String = when (kind) {
        BlockKind.COURSE -> "课程"
        BlockKind.MEETING -> "会议"
        BlockKind.REST -> "休息"
        BlockKind.TASK -> "任务"
    }

    private fun rangeLabel(start: LocalDateTime?, end: LocalDateTime?): String {
        return when {
            start == null && end == null -> "未安排"
            start != null && end != null -> "${start.monthValue}月${start.dayOfMonth}日 ${hhmm(start)}–${hhmm(end)}"
            start != null -> "${start.monthValue}月${start.dayOfMonth}日 ${hhmm(start)}"
            else -> "未安排"
        }
    }

    private fun safeDeleteAttachment(path: String) {
        runCatching {
            val file = File(path).canonicalFile
            val allowed = File(filesDir, "drafts").canonicalFile
            if (file.path.startsWith(allowed.path + File.separator) && file.exists()) file.delete()
        }
    }
}

private fun ReminderIntent.isLive(): Boolean =
    status == ReminderStatus.PENDING_REGISTER ||
        status == ReminderStatus.REGISTERED ||
        status == ReminderStatus.PENDING_CANCEL
