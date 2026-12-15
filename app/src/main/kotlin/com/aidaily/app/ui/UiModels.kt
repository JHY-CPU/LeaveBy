package com.aidaily.app.ui

import com.aidaily.app.data.AppPreferences
import com.aidaily.app.reminder.DemoDelivery
import com.aidaily.core.model.AdjustmentRecord
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.FollowUp
import com.aidaily.core.model.ReminderIntent
import com.aidaily.core.model.RhythmPreferences
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskEvent
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.scheduling.ReplanProposal
import com.aidaily.core.scheduling.TaskScheduleProposal
import java.time.LocalDate
import java.time.LocalDateTime

data class DraftReview(
    val draft: SourceDraft,
    val candidates: List<Candidate>,
    /** 对已选“是我的”的候选，按当前条件实时计算出的排程建议。 */
    val previews: Map<String, TaskScheduleProposal>,
)

data class PendingReplan(
    val proposal: ReplanProposal,
    val selectedChangeIds: Set<String>,
    val triggerMessage: String = "",
    val usingBroaderAlternative: Boolean = false,
) {
    val activeChanges: List<ScheduleChange>
        get() = if (usingBroaderAlternative) proposal.broaderAlternative?.changes.orEmpty() else proposal.changes

    val canAdopt: Boolean get() = selectedChangeIds.isNotEmpty()

    val title: String
        get() = when {
            usingBroaderAlternative -> proposal.broaderAlternative?.title ?: "扩大范围后的调整"
            proposal.changes.isNotEmpty() -> "只动需要动的事"
            proposal.broaderAlternative != null -> "现在这一项挪不开"
            else -> "需要你决定"
        }
}

data class UiMessage(
    val id: Long,
    val text: String,
    val undoAdjustmentId: String? = null,
    val actionLabel: String? = if (undoAdjustmentId != null) "撤销" else null,
)

enum class AiHealth { Unknown, Checking, Reachable, Unreachable }

sealed interface AppNavigation {
    data object ToToday : AppNavigation
    data object Back : AppNavigation
    data class OpenDraft(val draftId: String) : AppNavigation
    data class OpenTask(val taskId: String) : AppNavigation
    data object OpenManual : AppNavigation
}

data class TaskConflict(
    val hasRepair: Boolean,
    val earliestFinish: LocalDateTime? = null,
    val overrunMinutes: Int? = null,
    val message: String,
)

sealed interface TodayFocus {
    data class ReviewDraft(val draft: SourceDraft, val candidateCount: Int) : TodayFocus
    data class TaskFocus(
        val task: Task,
        val proposal: TaskScheduleProposal,
        val block: ScheduleBlock?,
        val conflict: TaskConflict? = null,
        val missed: Boolean = false,
    ) : TodayFocus

    data object Calm : TodayFocus
}

data class AppUiState(
    val loaded: Boolean = false,
    val now: LocalDateTime = LocalDateTime.of(2026, 12, 10, 8, 10),
    val today: LocalDate = LocalDate.of(2026, 12, 10),
    val prefs: AppPreferences = AppPreferences(),
    val rhythm: RhythmPreferences = RhythmPreferences(),
    val drafts: List<SourceDraft> = emptyList(),
    val candidates: List<Candidate> = emptyList(),
    val tasks: List<Task> = emptyList(),
    val followUps: List<FollowUp> = emptyList(),
    val blocks: List<ScheduleBlock> = emptyList(),
    val adjustments: List<AdjustmentRecord> = emptyList(),
    val events: List<TaskEvent> = emptyList(),
    val reminders: List<ReminderIntent> = emptyList(),
    val scheduleVersion: Int = 0,
    val draftReviews: List<DraftReview> = emptyList(),
    val taskProposals: Map<String, TaskScheduleProposal> = emptyMap(),
    val todayFocus: TodayFocus = TodayFocus.Calm,
    val pendingReplan: PendingReplan? = null,
    val message: UiMessage? = null,
    val busy: Boolean = false,
    val ocrBusyDraftId: String? = null,
    val extractingDraftId: String? = null,
    val extractionNotice: String? = null,
    val aiHealth: AiHealth = AiHealth.Unknown,
    val notificationsAllowed: Boolean = false,
    val exactAlarmsAllowed: Boolean = false,
    val demoDeliveries: List<DemoDelivery> = emptyList(),
) {
    fun review(draftId: String): DraftReview? = draftReviews.firstOrNull { it.draft.id == draftId }

    fun task(taskId: String): Task? = tasks.firstOrNull { it.id == taskId }

    fun activeFollowUp(taskId: String): FollowUp? = followUps.firstOrNull { it.taskId == taskId && it.active }

    fun candidateDraft(candidate: Candidate): SourceDraft? = drafts.firstOrNull { it.id == candidate.draftId }

    val activeTasks: List<Task> get() = tasks.filter { it.isActive }

    val pendingDraftCount: Int get() = drafts.count { it.status == com.aidaily.core.model.DraftStatus.NEEDS_REVIEW }

    val todoCount: Int get() = tasks.count { it.status == com.aidaily.core.model.TaskStatus.TODO && !it.deferred }

    val waitingCount: Int get() = tasks.count { it.status == com.aidaily.core.model.TaskStatus.WAITING }

    val doneCount: Int get() = tasks.count { it.status == com.aidaily.core.model.TaskStatus.DONE || it.status == com.aidaily.core.model.TaskStatus.CANCELLED }
}
