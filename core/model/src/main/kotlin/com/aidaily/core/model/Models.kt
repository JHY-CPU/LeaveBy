package com.aidaily.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 任务状态。超期不是状态，而是按截止与当前时间计算出的风险。 */
enum class TaskStatus { TODO, WAITING, DONE, CANCELLED }

/** 只有日期时保留日期精度，排程器不得把它补成某个具体钟点。 */
enum class DeadlinePrecision { NONE, DATE, DATE_TIME }

enum class EvidenceField(val label: String) {
    TITLE("做什么"),
    OWNER("谁来做"),
    DEADLINE("哪天到期"),
    WINDOW("办理窗口"),
    LOCATION("地点"),
    MATERIALS("要带什么"),
    OTHER("其他"),
}

data class Evidence(
    val field: EvidenceField,
    val quote: String,
    val lineIndex: Int? = null,
) {
    fun cleaned(): Evidence = copy(quote = quote.trim())
}

data class Material(
    val name: String,
    val ready: Boolean = true,
    /** 取件码等只留本机的信息，锁屏通知不展示。 */
    val privateNote: String? = null,
    val fromSource: Boolean = false,
)

data class TextBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class DraftLine(
    val index: Int,
    val text: String,
    val selected: Boolean = true,
    val box: TextBox? = null,
)

enum class SourceKind { SHARED_TEXT, SCREENSHOT, DEMO }

enum class DraftStatus { NEEDS_REVIEW, PARTIALLY_CONFIRMED, RESOLVED, DISCARDED }

enum class ExtractionState { NOT_REQUESTED, LOCAL_RULES, AI_READY, FAILED }

enum class CandidateSelection { UNDECIDED, MINE, LATER, DISCARD, CONFIRMED }

enum class CandidateAction { CREATE, UPDATE, CANCEL }

enum class ConfirmationField(val label: String) {
    SOURCE_SENT_AT("消息发出的日期"),
    DEADLINE("到期日期"),
    OWNER("谁来做"),
    WINDOW("办理窗口"),
    LOCATION("地点"),
    MATERIALS("要带的材料"),
    DURATION("路程与办理用时"),
}

data class SourceDraft(
    val id: String,
    val title: String,
    val sourceKind: SourceKind,
    val sourceLabel: String,
    val rawText: String,
    val receivedAt: LocalDateTime,
    val timezone: String = "Asia/Shanghai",
    val sourceSentAt: LocalDateTime? = null,
    val lines: List<DraftLine> = emptyList(),
    /** 仅指向应用私有目录，不指向相册原件。 */
    val attachmentPath: String? = null,
    val imageKept: Boolean = false,
    val status: DraftStatus = DraftStatus.NEEDS_REVIEW,
    val extractionState: ExtractionState = ExtractionState.NOT_REQUESTED,
    val isDemo: Boolean = false,
    val createdAt: LocalDateTime = receivedAt,
    val updatedAt: LocalDateTime = receivedAt,
) {
    val selectedLines: List<DraftLine> get() = lines.filter { it.selected }
    val selectedText: String get() = selectedLines.joinToString("\n") { it.text }
}

data class Candidate(
    val id: String,
    val draftId: String,
    val title: String,
    val owner: String? = null,
    val deadline: LocalDateTime? = null,
    /** 原句中的期限措辞，如“明天 18:00 前”“周五前”。 */
    val deadlineText: String? = null,
    val deadlinePrecision: DeadlinePrecision = DeadlinePrecision.NONE,
    val windowStart: LocalDateTime? = null,
    val windowEnd: LocalDateTime? = null,
    val location: String? = null,
    val materials: List<Material> = emptyList(),
    /** 本人确认的步行、排队与办理用时；从通知抽取不出来，由人在确认页补全。 */
    val walkMinutes: Int? = null,
    val queueMinutes: Int = 0,
    val handlingMinutes: Int? = null,
    val evidence: List<Evidence> = emptyList(),
    val needsConfirmation: List<ConfirmationField> = emptyList(),
    val selection: CandidateSelection = CandidateSelection.UNDECIDED,
    val taskId: String? = null,
    val action: CandidateAction = CandidateAction.CREATE,
    /** 更正/取消时指向旧任务。 */
    val targetTaskId: String? = null,
    val notes: String? = null,
    val isDemo: Boolean = false,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime = createdAt,
)

data class Task(
    val id: String,
    val title: String,
    val detail: String = "",
    /** 谁要做；“我”表示本人，其他姓名只作展示，不会自动给别人建任务。 */
    val owner: String? = null,
    val sourceDraftId: String? = null,
    val sourceLabel: String? = null,
    val sourceKind: SourceKind? = null,
    val sourceSentAt: LocalDateTime? = null,
    val sourceText: String? = null,
    val evidence: List<Evidence> = emptyList(),
    val sourceExcerptRedacted: Boolean = false,
    val deadline: LocalDateTime? = null,
    val deadlinePrecision: DeadlinePrecision = DeadlinePrecision.NONE,
    val timezone: String = "Asia/Shanghai",
    val windowStart: LocalDateTime? = null,
    val windowEnd: LocalDateTime? = null,
    val location: String? = null,
    val materials: List<Material> = emptyList(),
    /** 从出发地走到办理地点的时间；线上办理显式填 0。 */
    val walkMinutes: Int? = null,
    val queueMinutes: Int = 0,
    val handlingMinutes: Int? = null,
    val nextAction: String? = null,
    val status: TaskStatus = TaskStatus.TODO,
    /** 用户选择“暂待处理”：保留任务与摘录，但不再占据首页主卡片。 */
    val deferred: Boolean = false,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime = createdAt,
    val completedAt: LocalDateTime? = null,
    val version: Int = 1,
    val isDemo: Boolean = false,
) {
    val isTerminal: Boolean get() = status == TaskStatus.DONE || status == TaskStatus.CANCELLED
    val isActive: Boolean get() = !isTerminal
    val hasKnownTotalDuration: Boolean get() = walkMinutes != null && handlingMinutes != null
    val totalEffortMinutes: Int? get() = if (hasKnownTotalDuration) walkMinutes!! + queueMinutes + handlingMinutes!! else null
    val needsMaterials: List<Material> get() = materials.filter { !it.ready }
}

data class FollowUp(
    val id: String,
    val taskId: String,
    val waitingFor: String,
    val nextContactAt: LocalDateTime? = null,
    val lastContactedAt: LocalDateTime? = null,
    val note: String = "",
    val active: Boolean = true,
    val lastResult: FollowUpResult = FollowUpResult.PENDING,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime = createdAt,
    val isDemo: Boolean = false,
)

enum class FollowUpResult { PENDING, STILL_WAITING, RECEIVED, CANCELLED }

enum class BlockKind { COURSE, MEETING, REST, TASK }

enum class BlockOrigin { USER, DEMO_SEED, PLAN, REPLAN, CALENDAR }

data class ScheduleBlock(
    val id: String,
    val date: LocalDate,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val kind: BlockKind,
    val title: String,
    val taskId: String? = null,
    val locked: Boolean = false,
    val origin: BlockOrigin = BlockOrigin.USER,
    val note: String = "",
    val isDemo: Boolean = false,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime = createdAt,
    val version: Int = 1,
) {
    val isFixed: Boolean get() = kind != BlockKind.TASK
}

enum class TaskEventKind {
    CAPTURED,
    CONFIRMED,
    SCHEDULED,
    REPLANNED,
    FOLLOW_UP_ASKED,
    MATERIALS_RECEIVED,
    COMPLETED,
    CANCELLED,
    UPDATED,
    UNDONE,
    REOPENED,
    EXCERPT_DELETED,
}

data class TaskEvent(
    val id: String,
    val taskId: String,
    val occurredAt: LocalDateTime,
    val kind: TaskEventKind,
    val title: String,
    val detail: String = "",
    val isDemo: Boolean = false,
)

/**
 * 一次时间调整的差异。排程预览、确认落库、撤销与变更记录都使用同一结构。
 * newStart/newEnd 为 null 表示移除该时段（例如完成/取消时释放占用）。
 */
data class ScheduleChange(
    val id: String,
    val taskId: String,
    val taskTitle: String,
    val oldBlockId: String? = null,
    val oldStart: LocalDateTime? = null,
    val oldEnd: LocalDateTime? = null,
    val newStart: LocalDateTime? = null,
    val newEnd: LocalDateTime? = null,
    val reason: String = "",
    val remainingMarginMinutes: Int? = null,
    val isBroaderScope: Boolean = false,
) {
    val isMove: Boolean get() = oldStart != null && newStart != null
    val isCreate: Boolean get() = oldStart == null && newStart != null
    val isRemove: Boolean get() = newStart == null
}

enum class AdjustmentKind {
    PLAN_APPLY,
    REPLAN_APPLY,
    COMPLETE,
    CANCEL,
    FOLLOW_UP,
    RECEIVE_MATERIALS,
    MEETING_ADDED,
    MEETING_CHANGED,
    RESCHEDULE,
    UNDO,
}

data class AdjustmentRecord(
    val id: String,
    val operationId: String,
    val kind: AdjustmentKind,
    val title: String,
    val reason: String = "",
    val taskId: String? = null,
    val taskTitle: String? = null,
    val baseVersion: Int = 0,
    val targetVersion: Int = 0,
    val createdAt: LocalDateTime,
    val beforeStatus: TaskStatus? = null,
    val afterStatus: TaskStatus? = null,
    val changes: List<ScheduleChange> = emptyList(),
    val undone: Boolean = false,
    val undoOf: String? = null,
    val isDemo: Boolean = false,
)

enum class ReminderType {
    PLANNED_DEPARTURE,
    LATEST_DEPARTURE,
    DEADLINE,
    FOLLOW_UP,
}

enum class ReminderStatus { PENDING_REGISTER, REGISTERED, PENDING_CANCEL, CANCELLED, DELIVERED, EXPIRED, FAILED }

data class ReminderIntent(
    val id: String,
    val taskId: String,
    val type: ReminderType,
    val triggerAt: LocalDateTime,
    val title: String,
    val body: String,
    val status: ReminderStatus = ReminderStatus.PENDING_REGISTER,
    val operationId: String = "",
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime = createdAt,
    val isDemo: Boolean = false,
)

enum class RhythmMode { NORMAL, EASY, FOCUS }

/**
 * “仅今天”的设置只在 todayModeDate 当天生效，到次日自动恢复默认。
 */
data class RhythmPreferences(
    val defaultMode: RhythmMode = RhythmMode.NORMAL,
    val todayMode: RhythmMode? = null,
    val todayModeDate: LocalDate? = null,
    val normalOptionalCap: Int = 3,
    val easyOptionalCap: Int = 2,
    val focusOptionalCap: Int = 4,
    val normalBufferMinutes: Int = 0,
    val easyBufferMinutes: Int = 10,
    val focusBufferMinutes: Int = 0,
    val quietStart: LocalTime = LocalTime.of(22, 30),
    val quietEnd: LocalTime = LocalTime.of(8, 0),
    val suggestionsEnabled: Boolean = true,
    val suggestionBudget: Int = 2,
) {
    fun modeFor(date: LocalDate): RhythmMode =
        if (todayModeDate == date && todayMode != null) todayMode else defaultMode

    fun optionalCapFor(mode: RhythmMode): Int = when (mode) {
        RhythmMode.NORMAL -> normalOptionalCap
        RhythmMode.EASY -> easyOptionalCap
        RhythmMode.FOCUS -> focusOptionalCap
    }

    fun bufferMinutesFor(mode: RhythmMode): Int = when (mode) {
        RhythmMode.NORMAL -> normalBufferMinutes
        RhythmMode.EASY -> easyBufferMinutes
        RhythmMode.FOCUS -> focusBufferMinutes
    }
}

/** 演示时钟的固定检查点，用于现场复现整条故事线。 */
data class DemoCheckpoint(
    val label: String,
    val time: LocalTime,
    val hint: String,
)

val DEMO_DATE: LocalDate = LocalDate.of(2026, 12, 10)
val DEMO_TIMEZONE: String = "Asia/Shanghai"
