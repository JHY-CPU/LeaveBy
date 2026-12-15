package com.aidaily.app.domain

import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.model.SourceKind
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.network.ExtractedCandidateDto
import com.aidaily.core.network.ExtractionResponse
import com.aidaily.app.data.mapExtractionResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TaskFactoryTest {
    private val now = LocalDateTime.of(2026, 12, 10, 8, 10)
    private val draft = SourceDraft(
        id = "draft-test",
        title = "器材通知",
        sourceKind = SourceKind.SCREENSHOT,
        sourceLabel = "器材群",
        rawText = "器材室通知：明天 18:00 前归还相机。\nB203 窗口 16:00–17:00，记得带电池和借用单。\n另外，请各组长周五前把纸质版交到 B203。",
        receivedAt = now,
        sourceSentAt = LocalDateTime.of(2026, 12, 9, 20, 40),
        lines = listOf(DraftLine(0, "器材室通知：明天 18:00 前归还相机。", true)),
        createdAt = now,
        updatedAt = now,
    )

    private fun candidate(id: String, selection: CandidateSelection, owner: String? = "我", taskId: String? = null) = Candidate(
        id = id,
        draftId = draft.id,
        title = "归还相机",
        owner = owner,
        selection = selection,
        taskId = taskId,
        createdAt = now,
        updatedAt = now,
    )

    @Test
    fun selectingOnlyOneCandidateKeepsOtherCandidatesPending() {
        val status = deriveDraftStatus(
            listOf(
                candidate("1", CandidateSelection.CONFIRMED, taskId = "t1"),
                candidate("2", CandidateSelection.LATER, owner = "组长"),
            ),
        )
        assertEquals(DraftStatus.PARTIALLY_CONFIRMED, status)
    }

    @Test
    fun allDiscardedDraftIsResolvedAsDiscarded() {
        val status = deriveDraftStatus(
            listOf(candidate("1", CandidateSelection.DISCARD), candidate("2", CandidateSelection.DISCARD)),
        )
        assertEquals(DraftStatus.DISCARDED, status)
    }

    @Test
    fun allConfirmedDraftIsResolved() {
        val status = deriveDraftStatus(
            listOf(candidate("1", CandidateSelection.CONFIRMED, taskId = "t1"), candidate("2", CandidateSelection.DISCARD)),
        )
        assertEquals(DraftStatus.RESOLVED, status)
    }

    @Test
    fun taskDueTomorrowIsNotForcedIntoTodaysTimeline() {
        val task = candidate("1", CandidateSelection.MINE).toTask(draft, "t1", now).copy(
            deadline = LocalDateTime.of(2026, 12, 11, 15, 0),
            deadlinePrecision = DeadlinePrecision.DATE_TIME,
            status = TaskStatus.TODO,
        )
        assertFalse(task.isTodayPlannable(LocalDate.of(2026, 12, 10)))
        assertTrue(task.isTodayPlannable(LocalDate.of(2026, 12, 11)))
    }

    @Test
    fun taskWithNoDeadlineCanStillBeJudgedOnAnyDay() {
        val task = candidate("1", CandidateSelection.MINE).toTask(draft, "t1", now)
        assertTrue(task.isTodayPlannable(LocalDate.of(2026, 12, 10)))
    }

    @Test
    fun cloudCandidatesBecomeReviewProposalsNotAutoConfirmedTasks() {
        val response = ExtractionResponse(
            requestId = "r1",
            candidates = listOf(
                ExtractedCandidateDto(
                    candidateId = "item-1",
                    title = "归还相机",
                    owner = "我",
                    deadline = "2026-12-10T18:00:00",
                    deadlineText = "明天 18:00 前",
                    deadlinePrecision = "DATE_TIME",
                    windowStart = "2026-12-10T16:00:00",
                    windowEnd = "2026-12-10T17:00:00",
                    location = "B203",
                    materials = listOf("电池", "借用单"),
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                    needsConfirmation = emptyList(),
                ),
                ExtractedCandidateDto(
                    candidateId = "item-2",
                    title = "交纸质版",
                    owner = "组长",
                    deadline = "2026-12-11T23:59:00",
                    deadlineText = "周五前",
                    deadlinePrecision = "DATE",
                    location = "B203",
                    evidence = mapOf("title" to "把纸质版交到 B203", "owner" to "各组长"),
                ),
            ),
        )
        val mapped = mapExtractionResponse(draft, response, now)
        assertEquals(2, mapped.size)
        assertEquals(CandidateSelection.MINE, mapped[0].selection)
        assertEquals(CandidateSelection.LATER, mapped[1].selection)
        assertTrue(mapped[0].taskId == null)
        assertTrue(mapped[0].materials.all { !it.ready })
        assertEquals(DeadlinePrecision.DATE, mapped[1].deadlinePrecision)
        assertEquals(2, mapped[0].evidence.size)
        assertNull(mapped[0].taskId)
    }
}
