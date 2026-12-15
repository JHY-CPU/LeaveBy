package com.aidaily.app.data

import com.aidaily.core.model.AdjustmentRecord
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.FollowUp
import com.aidaily.core.model.ReminderIntent
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskEvent
import java.time.LocalDateTime

data class DataSnapshot(
    val drafts: List<SourceDraft> = emptyList(),
    val candidates: List<Candidate> = emptyList(),
    val tasks: List<Task> = emptyList(),
    val followUps: List<FollowUp> = emptyList(),
    val blocks: List<ScheduleBlock> = emptyList(),
    val adjustments: List<AdjustmentRecord> = emptyList(),
    val events: List<TaskEvent> = emptyList(),
    val reminders: List<ReminderIntent> = emptyList(),
    val scheduleVersion: Int = 0,
)

data class ReminderOptions(
    val planDeparture: Boolean = true,
    val latestDeparture: Boolean = true,
)

data class ConfirmDraftRequest(
    val draftId: String,
    val candidateIds: Set<String>,
    val adoptCandidateId: String? = null,
    val adoptStart: LocalDateTime? = null,
    val adoptEnd: LocalDateTime? = null,
    val expectedScheduleVersion: Int? = null,
    val reminderOptions: ReminderOptions = ReminderOptions(),
    val now: LocalDateTime,
)

data class OperationResult(
    val success: Boolean,
    val message: String,
    val adjustmentId: String? = null,
    val taskIds: List<String> = emptyList(),
    val adoptedTaskId: String? = null,
    val revisionConflict: Boolean = false,
)

data class ManualTaskInput(
    val title: String,
    val detail: String = "",
    val deadline: LocalDateTime? = null,
    val deadlinePrecision: DeadlinePrecision = DeadlinePrecision.NONE,
    val location: String? = null,
    val materialsText: String = "",
    val walkMinutes: Int? = null,
    val queueMinutes: Int = 0,
    val handlingMinutes: Int? = null,
    val reminderAtDeadline: Boolean = false,
)

data class FollowUpSchedule(
    val nextContactAt: LocalDateTime,
    val waitingFor: String,
    val note: String = "",
)

data class FixedBlockInput(
    val title: String,
    val kind: BlockKind,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val locked: Boolean = true,
    val note: String = "",
    val isDemo: Boolean = false,
)

data class TaskTimingInput(
    val walkMinutes: Int?,
    val queueMinutes: Int,
    val handlingMinutes: Int?,
    val windowStart: LocalDateTime?,
    val windowEnd: LocalDateTime?,
)
