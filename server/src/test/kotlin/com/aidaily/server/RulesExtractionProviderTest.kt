package com.aidaily.server

import com.aidaily.server.extract.RulesExtractionProvider
import com.aidaily.server.model.DeadlinePrecision
import com.aidaily.server.model.ExtractRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesExtractionProviderTest {
    private val provider = RulesExtractionProvider()

    private fun extract(request: ExtractRequest = sampleRequest()) =
        runBlocking { provider.extract(request) }

    @Test
    fun designSampleResolvesCameraAndGroupLeaderTasks() {
        val candidates = extract()
        assertEquals(2, candidates.size)

        val camera = candidates[0]
        assertEquals("归还相机", camera.title)
        assertEquals("我", camera.owner)
        assertEquals("2026-12-10T18:00:00", camera.deadline)
        assertEquals("明天 18:00 前", camera.deadlineText)
        assertEquals(DeadlinePrecision.DATE_TIME, camera.deadlinePrecision)
        assertEquals("2026-12-10T16:00:00", camera.windowStart)
        assertEquals("2026-12-10T17:00:00", camera.windowEnd)
        assertEquals("B203", camera.location)
        assertEquals(listOf("电池", "借用单"), camera.materials)
        assertEquals("归还相机", camera.evidence["title"])
        assertEquals("明天 18:00 前", camera.evidence["deadline"])
        assertEquals("16:00–17:00", camera.evidence["window"])
        assertEquals("B203", camera.evidence["location"])
        assertEquals("带电池和借用单", camera.evidence["materials"])
        assertFalse(camera.evidence.containsKey("owner"))
        assertEquals(emptyList<String>(), camera.needsConfirmation)
        assertEquals("create", camera.action)

        val leader = candidates[1]
        assertEquals("交纸质版", leader.title)
        assertEquals("组长", leader.owner)
        assertEquals("2026-12-11T23:59:00", leader.deadline)
        assertEquals("周五前", leader.deadlineText)
        assertEquals(DeadlinePrecision.DATE, leader.deadlinePrecision)
        assertNull(leader.windowStart)
        assertNull(leader.windowEnd)
        assertEquals("B203", leader.location)
        assertEquals(emptyList<String>(), leader.materials)
        assertEquals("各组长", leader.evidence["owner"])
        assertEquals("周五前", leader.evidence["deadline"])
        assertEquals("B203", leader.evidence["location"])
        assertTrue(leader.evidence["title"]!!.contains("纸质版"))
        assertEquals(emptyList<String>(), leader.needsConfirmation)
    }

    @Test
    fun everyEvidenceValueIsAVerbatimSubstringOfTheSelectedText() {
        for (request in listOf(sampleRequest(), sampleRequest(sourceSentAt = null))) {
            for (candidate in extract(request)) {
                assertTrue("candidate ${candidate.title} must have evidence", candidate.evidence.isNotEmpty())
                for ((field, excerpt) in candidate.evidence) {
                    assertTrue("evidence[$field]='$excerpt' must be verbatim", request.text.contains(excerpt))
                }
            }
        }
    }

    @Test
    fun missingSourceSentAtNeverResolvesRelativeDates() {
        val candidates = extract(sampleRequest(sourceSentAt = null))
        assertEquals(2, candidates.size)

        val camera = candidates[0]
        assertEquals("归还相机", camera.title)
        assertNull(camera.deadline)
        assertEquals("明天 18:00 前", camera.deadlineText)
        assertEquals(DeadlinePrecision.NONE, camera.deadlinePrecision)
        assertNull(camera.windowStart)
        assertNull(camera.windowEnd)
        assertEquals("B203", camera.location)
        assertEquals(listOf("电池", "借用单"), camera.materials)
        assertTrue(camera.evidence.containsKey("window"))
        assertEquals("16:00–17:00", camera.evidence["window"])
        assertTrue(camera.needsConfirmation.contains("sourceSentAt"))
        assertTrue(camera.needsConfirmation.contains("deadline"))
        assertTrue(camera.needsConfirmation.contains("window"))

        val leader = candidates[1]
        assertNull(leader.deadline)
        assertEquals("周五前", leader.deadlineText)
        assertEquals(DeadlinePrecision.NONE, leader.deadlinePrecision)
        assertEquals("组长", leader.owner)
        assertTrue(leader.needsConfirmation.contains("sourceSentAt"))
        assertTrue(leader.needsConfirmation.contains("deadline"))
    }

    @Test
    fun weekdayAndNextMondayUseTheMessageSentDate() {
        // 2026-12-09 is a Wednesday.
        val nextMonday = extract(
            sampleRequest(
                text = "下周一 10:00 前提交报名表",
                sourceSentAt = "2026-12-09T20:40",
            ),
        )
        assertEquals(1, nextMonday.size)
        assertEquals("2026-12-14T10:00:00", nextMonday[0].deadline)
        assertEquals("下周一 10:00 前", nextMonday[0].deadlineText)
        assertEquals(DeadlinePrecision.DATE_TIME, nextMonday[0].deadlinePrecision)
        assertEquals("我", nextMonday[0].owner)
        assertTrue(nextMonday[0].needsConfirmation.isEmpty())

        val thisFriday = extract(
            sampleRequest(
                text = "本周五 15:00 前提交电子版",
                sourceSentAt = "2026-12-09T20:40",
            ),
        )
        assertEquals(1, thisFriday.size)
        assertEquals("2026-12-11T15:00:00", thisFriday[0].deadline)

        val bareFriday = extract(
            sampleRequest(
                text = "周五前把纸质版交到 B203",
                sourceSentAt = "2026-12-09T20:40",
            ),
        )
        assertEquals(1, bareFriday.size)
        assertEquals("2026-12-11T23:59:00", bareFriday[0].deadline)
        assertEquals("周五前", bareFriday[0].deadlineText)
        assertEquals(DeadlinePrecision.DATE, bareFriday[0].deadlinePrecision)
        assertEquals("B203", bareFriday[0].location)
        assertEquals("我", bareFriday[0].owner)
    }

    @Test
    fun relativeDaysAndChinesePointTimesResolveInRequestTimezone() {
        val candidates = extract(
            sampleRequest(
                text = "今天 15:00 前交实验报告。明天上午 9 点开会。后天下午 3 点半到 A101 集合。",
                sourceSentAt = "2026-12-09T20:40",
            ),
        )
        assertEquals(3, candidates.size)
        assertEquals("2026-12-09T15:00:00", candidates[0].deadline)
        assertEquals("交实验报告", candidates[0].title)
        assertEquals("2026-12-10T09:00:00", candidates[1].deadline)
        assertEquals("开会", candidates[1].title)
        assertEquals("2026-12-11T15:30:00", candidates[2].deadline)
        assertEquals("集合", candidates[2].title)
        assertEquals("A101", candidates[2].location)
        assertTrue(candidates.all { it.needsConfirmation.isEmpty() })

        // "下午 3 点" is resolved explicitly, without inventing a clock for an ambiguous "H点".
        val afternoon = extract(sampleRequest(text = "明天下午 3 点前提交材料", sourceSentAt = "2026-12-09T20:40"))
        assertEquals("2026-12-10T15:00:00", afternoon[0].deadline)
        assertTrue(afternoon[0].needsConfirmation.isEmpty())

        // A bare "3 点" is 03:00 literally, flagged for confirmation because AM/PM is absent.
        val bare = extract(sampleRequest(text = "明天 3 点前提交材料", sourceSentAt = "2026-12-09T20:40"))
        assertEquals("2026-12-10T03:00:00", bare[0].deadline)
        assertTrue(bare[0].needsConfirmation.contains("deadline"))
    }

    @Test
    fun timezoneComesFromTheRequestNotTheServerDefault() {
        // 2026-12-09T23:30 in Los Angeles is still Dec 9 locally, so "明天" is Dec 10 there.
        val request = sampleRequest(
            text = "明天 18:00 前归还相机",
            timezone = "America/Los_Angeles",
            capturedAt = "2026-12-10T08:10",
            sourceSentAt = "2026-12-09T23:30",
        )
        val candidates = extract(request)
        assertEquals(1, candidates.size)
        assertEquals("2026-12-10T18:00:00", candidates[0].deadline)
    }

    @Test
    fun multiplePeopleAndMultipleTasksBecomeSeparateCandidates() {
        val text = "请各组长周五前把纸质版交到 B203，组员周五前交电子版。" +
            "请张三明天下午 3 点前到 A101 领材料，请李四后天上午 9 点前把借用单还到 B203。"
        val candidates = extract(sampleRequest(text = text, sourceSentAt = "2026-12-09T20:40"))
        assertEquals(4, candidates.size)
        assertEquals(listOf("组长", "组员", "张三", "李四"), candidates.map { it.owner })
        assertTrue(candidates[0].title.contains("纸质版"))
        assertEquals("交电子版", candidates[1].title)
        assertEquals("领材料", candidates[2].title)
        assertEquals("A101", candidates[2].location)
        assertEquals("2026-12-10T15:00:00", candidates[2].deadline)
        assertTrue(candidates[3].title.contains("借用单"))
        assertEquals("B203", candidates[3].location)
        assertEquals("2026-12-11T09:00:00", candidates[3].deadline)
        assertTrue(candidates.all { it.needsConfirmation.isEmpty() })
    }

    @Test
    fun pickupCodeIsKeptOnlyAsVerbatimEvidence() {
        val text = "周五前凭取件码 A-12-3456 到菜鸟驿站取件"
        val candidates = extract(sampleRequest(text = text, sourceSentAt = "2026-12-09T20:40"))
        assertEquals(1, candidates.size)
        val pickup = candidates[0]
        assertEquals("取件", pickup.title)
        assertEquals("菜鸟驿站", pickup.location)
        assertEquals("2026-12-11T23:59:00", pickup.deadline)
        assertEquals("取件码 A-12-3456", pickup.evidence["pickupCode"])
        assertFalse(pickup.title.contains("A-12-3456"))
        assertFalse(pickup.materials.any { it.contains("A-12-3456") })
        assertTrue(text.contains(pickup.evidence["pickupCode"]!!))
    }

    @Test
    fun explicitWindowDateWithoutDeadlineIsResolved() {
        val text = "周四 16:00–17:00 到 B203 办理"
        val candidates = extract(sampleRequest(text = text, sourceSentAt = "2026-12-09T20:40"))
        assertEquals(1, candidates.size)
        val c = candidates[0]
        assertEquals("2026-12-10T16:00:00", c.windowStart)
        assertEquals("2026-12-10T17:00:00", c.windowEnd)
        assertNull(c.deadline)
        assertNull(c.deadlineText)
        assertEquals(DeadlinePrecision.NONE, c.deadlinePrecision)
        assertEquals("B203", c.location)
        assertEquals("办理", c.title)
        assertTrue(c.needsConfirmation.isEmpty())
    }

    @Test
    fun timeOnlyDeadlineAnchorsToSourceDateAndNeedsConfirmation() {
        val withSource = extract(sampleRequest(text = "18:00 前归还相机", sourceSentAt = "2026-12-09T20:40"))
        assertEquals(1, withSource.size)
        assertEquals("2026-12-09T18:00:00", withSource[0].deadline)
        assertEquals("18:00 前", withSource[0].deadlineText)
        assertTrue(withSource[0].needsConfirmation.contains("deadline"))

        val withoutSource = extract(sampleRequest(text = "18:00 前归还相机", sourceSentAt = null))
        assertEquals(1, withoutSource.size)
        assertNull(withoutSource[0].deadline)
        assertEquals("18:00 前", withoutSource[0].deadlineText)
        assertTrue(withoutSource[0].needsConfirmation.contains("sourceSentAt"))
        assertTrue(withoutSource[0].needsConfirmation.contains("deadline"))
    }

    @Test
    fun informationalNoticesAndGreetingsDoNotBecomeTasks() {
        val texts = listOf(
            "各位同学：周五下午器材室暂停开放，请大家注意休息。",
            "报名已结束，请关注后续通知。",
            "通知：本周五下午器材室暂停开放。",
            "今天天气不错，大家注意休息。",
        )
        for (text in texts) {
            val candidates = extract(sampleRequest(text = text))
            assertTrue("no tasks expected for: $text, got ${candidates.map { it.title }}", candidates.isEmpty())
        }
    }

    @Test
    fun unresolvedFieldsStayNullAndAskForConfirmationInsteadOfGuessing() {
        val candidates = extract(
            sampleRequest(
                text = "请各组长把纸质版交到 B203",
                sourceSentAt = null,
            ),
        )
        assertEquals(1, candidates.size)
        val c = candidates[0]
        assertEquals("组长", c.owner)
        assertNull(c.deadline)
        assertNull(c.deadlineText)
        assertNull(c.windowStart)
        assertNull(c.windowEnd)
        assertEquals("B203", c.location)
        assertEquals(DeadlinePrecision.NONE, c.deadlinePrecision)
        assertTrue(c.evidence.containsKey("location"))
        assertNotNull(c.evidence["title"])
    }
}
