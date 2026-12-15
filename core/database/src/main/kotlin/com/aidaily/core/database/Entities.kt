package com.aidaily.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aidaily.core.model.AdjustmentKind
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.CandidateAction
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.Evidence
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.ExtractionState
import com.aidaily.core.model.FollowUpResult
import com.aidaily.core.model.Material
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.model.ReminderType
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.SourceKind
import com.aidaily.core.model.TaskEventKind
import com.aidaily.core.model.TaskStatus
import java.time.LocalDate
import java.time.LocalDateTime

@Entity(tableName = "source_drafts", indices = [Index("receivedAt"), Index("status")])
data class DraftEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceKind: SourceKind,
    val sourceLabel: String,
    val rawText: String,
    val receivedAt: LocalDateTime,
    val timezone: String,
    val sourceSentAt: LocalDateTime?,
    val lines: List<DraftLine>,
    val attachmentPath: String?,
    val imageKept: Boolean,
    val status: DraftStatus,
    val extractionState: ExtractionState,
    val isDemo: Boolean,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
)

@Entity(tableName = "candidates", indices = [Index("draftId"), Index("taskId")])
data class CandidateEntity(
    @PrimaryKey val id: String,
    val draftId: String,
    val title: String,
    val owner: String?,
    val deadline: LocalDateTime?,
    val deadlineText: String?,
    val deadlinePrecision: DeadlinePrecision,
    val windowStart: LocalDateTime?,
    val windowEnd: LocalDateTime?,
    val location: String?,
    val materials: List<Material>,
    val walkMinutes: Int?,
    val queueMinutes: Int,
    val handlingMinutes: Int?,
    val evidence: List<Evidence>,
    val needsConfirmation: List<ConfirmationField>,
    val selection: CandidateSelection,
    val taskId: String?,
    val action: CandidateAction,
    val targetTaskId: String?,
    val notes: String?,
    val isDemo: Boolean,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
)

@Entity(tableName = "tasks", indices = [Index("status"), Index("deadline"), Index("sourceDraftId")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val detail: String,
    val owner: String?,
    val sourceDraftId: String?,
    val sourceLabel: String?,
    val sourceKind: SourceKind?,
    val sourceSentAt: LocalDateTime?,
    val sourceText: String?,
    val evidence: List<Evidence>,
    val sourceExcerptRedacted: Boolean,
    val deadline: LocalDateTime?,
    val deadlinePrecision: DeadlinePrecision,
    val timezone: String,
    val windowStart: LocalDateTime?,
    val windowEnd: LocalDateTime?,
    val location: String?,
    val materials: List<Material>,
    val walkMinutes: Int?,
    val queueMinutes: Int,
    val handlingMinutes: Int?,
    val nextAction: String?,
    val status: TaskStatus,
    val deferred: Boolean = false,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val completedAt: LocalDateTime?,
    val version: Int,
    val isDemo: Boolean,
)

@Entity(tableName = "follow_ups", indices = [Index("taskId"), Index("active")])
data class FollowUpEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val waitingFor: String,
    val nextContactAt: LocalDateTime?,
    val lastContactedAt: LocalDateTime?,
    val note: String,
    val active: Boolean,
    val lastResult: FollowUpResult,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val isDemo: Boolean,
)

@Entity(tableName = "schedule_blocks", indices = [Index("date"), Index("taskId")])
data class BlockEntity(
    @PrimaryKey val id: String,
    val date: LocalDate,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val kind: BlockKind,
    val title: String,
    val taskId: String?,
    val locked: Boolean,
    val origin: BlockOrigin,
    val note: String,
    val isDemo: Boolean,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val version: Int,
)

@Entity(tableName = "adjustments", indices = [Index("createdAt"), Index("taskId"), Index("operationId")])
data class AdjustmentEntity(
    @PrimaryKey val id: String,
    val operationId: String,
    val kind: AdjustmentKind,
    val title: String,
    val reason: String,
    val taskId: String?,
    val taskTitle: String?,
    val baseVersion: Int,
    val targetVersion: Int,
    val createdAt: LocalDateTime,
    val beforeStatus: TaskStatus?,
    val afterStatus: TaskStatus?,
    val changes: List<ScheduleChange>,
    val undone: Boolean,
    val undoOf: String?,
    val isDemo: Boolean,
)

@Entity(tableName = "task_events", indices = [Index("taskId"), Index("occurredAt")])
data class EventEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val occurredAt: LocalDateTime,
    val kind: TaskEventKind,
    val title: String,
    val detail: String,
    val isDemo: Boolean,
)

@Entity(tableName = "reminders", indices = [Index("taskId"), Index("status")])
data class ReminderEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val type: ReminderType,
    val triggerAt: LocalDateTime,
    val title: String,
    val body: String,
    val status: ReminderStatus,
    val operationId: String,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val isDemo: Boolean,
)

@Entity(tableName = "schedule_meta")
data class ScheduleMetaEntity(
    @PrimaryKey val id: Int = 0,
    val version: Int = 0,
)
