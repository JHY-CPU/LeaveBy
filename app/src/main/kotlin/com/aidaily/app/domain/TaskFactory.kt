package com.aidaily.app.domain

import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import java.time.LocalDate
import java.time.LocalDateTime

/** 把核对后的候选转成任务。用于确认落库，也用于确认页的实时排程预览。 */
fun Candidate.toTask(draft: SourceDraft, taskId: String, now: LocalDateTime): Task = Task(
    id = taskId,
    title = title.trim(),
    detail = notes.orEmpty(),
    owner = owner,
    sourceDraftId = draft.id,
    sourceLabel = draft.sourceLabel,
    sourceKind = draft.sourceKind,
    sourceSentAt = draft.sourceSentAt,
    sourceText = draft.rawText.takeIf { it.isNotBlank() },
    evidence = evidence,
    sourceExcerptRedacted = false,
    deadline = deadline,
    deadlinePrecision = deadlinePrecision,
    timezone = draft.timezone,
    windowStart = windowStart,
    windowEnd = windowEnd,
    location = location,
    materials = materials,
    walkMinutes = walkMinutes,
    queueMinutes = queueMinutes,
    handlingMinutes = handlingMinutes,
    nextAction = null,
    status = TaskStatus.TODO,
    deferred = false,
    createdAt = now,
    updatedAt = now,
    completedAt = null,
    version = 1,
    isDemo = draft.isDemo,
)

fun deriveDraftStatus(candidates: List<Candidate>): DraftStatus {
    if (candidates.isEmpty()) return DraftStatus.NEEDS_REVIEW
    val hasConfirmed = candidates.any { it.selection == CandidateSelection.CONFIRMED }
    val hasPending = candidates.any { it.selection == CandidateSelection.MINE || it.selection == CandidateSelection.UNDECIDED }
    val hasLater = candidates.any { it.selection == CandidateSelection.LATER }
    return when {
        candidates.all { it.selection == CandidateSelection.DISCARD } -> DraftStatus.DISCARDED
        hasConfirmed && (hasPending || hasLater) -> DraftStatus.PARTIALLY_CONFIRMED
        hasConfirmed -> DraftStatus.RESOLVED
        else -> DraftStatus.NEEDS_REVIEW
    }
}

fun Task.effectiveCloseOrNull(): LocalDateTime? {
    val d = deadline
    val w = windowEnd
    return when {
        d != null && w != null -> if (d.isBefore(w)) d else w
        d != null -> d
        w != null -> w
        else -> null
    }
}

fun Task.isOptionalByRhythm(): Boolean = deadlinePrecision != DeadlinePrecision.DATE_TIME

/** 比赛版按“当天时间轴”排程；截止在更晚日期的事项留到当天再算最晚出发。 */
fun Task.isTodayPlannable(today: LocalDate): Boolean {
    val deadlineDate = deadline?.toLocalDate()
    return deadlineDate == null ||
        deadlineDate == today ||
        windowStart?.toLocalDate() == today ||
        windowEnd?.toLocalDate() == today
}

fun LocalDate.isSameDay(other: LocalDate?): Boolean = this == other
