package com.aidaily.core.scheduling

import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Material
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * planTask 的规则单测（A、C、D、E、F、G、J）。
 * 所有输入都使用 2026-12-10 的固定本地时间，不读取系统时钟。
 */
class PlanTaskTest {
    private val engine = SchedulingEngine()

    // ------------------------------------------------------------------------------------------
    // A. 周四还能还上相机吗：主场景
    // ------------------------------------------------------------------------------------------

    @Test
    fun `A main scenario - 16 00 to 16 25 with 35 minutes margin`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals("camera", proposal.taskId)
        assertEquals(DEMO_DATE, proposal.date)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertEquals(CloseSource.WINDOW_END, proposal.closeSource)
        assertEquals(35, proposal.remainingMarginMinutes)
        assertEquals(25, proposal.requiredMinutes)
        assertEquals(emptyList(), proposal.missingInfo)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)

        // 主原因句必须与设计稿中的示例一致，且附带可复算的用时拆分。
        assertTrue(proposal.hasReason("16:00–16:25 可办理，办完距 17:00 关门还有 35 分钟。"))
        assertTrue(proposal.hasReason("共 25 分钟"))
        assertTrue(proposal.reasons.none { it.contains("23:59") })
    }

    @Test
    fun `A own TASK block is ignored when recomputing the same task`() {
        // 自己的旧块 16:00–16:25 如果在结果里仍算占用，会错误地把建议推到 16:25–16:50。
        val blocks = baselineBlocks() + cameraOldBlock()
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(35, proposal.remainingMarginMinutes)
    }

    @Test
    fun `A other TASK blocks occupy time and blocks on other dates are ignored`() {
        // 另一个未锁定 TASK 块 16:00–16:25 仍然占用；次日的大块不应影响当天。
        val otherTaskBlock = demoBlock(
            id = "pickup-block",
            title = "取快递",
            start = demoAt(16, 0),
            end = demoAt(16, 25),
            kind = BlockKind.TASK,
            taskId = "pickup",
            locked = false,
        )
        val tomorrowBlock = demoBlock(
            id = "tomorrow-course",
            title = "明天的课",
            start = demoAt(NEXT_DAY, 0, 0),
            end = demoAt(NEXT_DAY, 23, 59),
            kind = BlockKind.COURSE,
            locked = true,
            date = NEXT_DAY,
        )
        val proposal = engine.planTask(
            cameraTask(),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks() + otherTaskBlock + tomorrowBlock,
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 25), proposal.suggestedStart)
        assertEquals(demoAt(16, 50), proposal.suggestedEnd)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(10, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("16:25–16:50 可办理，办完距 17:00 关门还有 10 分钟。"))
    }

    // ------------------------------------------------------------------------------------------
    // C. 最晚出发取 min(截止, 窗口)
    // ------------------------------------------------------------------------------------------

    @Test
    fun `C deadline 16 50 is earlier than window 17 00 - effective close and latest departure`() {
        val proposal = engine.planTask(
            cameraTask(deadline = demoAt(16, 50)),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 50), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(16, 25), proposal.latestDeparture)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(25, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("16:00–16:25 可办理，办完距 16:50 截止还有 25 分钟。"))
    }

    @Test
    fun `C deadline 18 00 loses to window 17 00 - latest departure is 16 35`() {
        val proposal = engine.planTask(
            cameraTask(deadline = demoAt(18, 0)),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertEquals(CloseSource.WINDOW_END, proposal.closeSource)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(35, proposal.remainingMarginMinutes)
    }

    @Test
    fun `C equal deadline and window end - tie is reported as DEADLINE`() {
        val proposal = engine.planTask(
            cameraTask(deadline = demoAt(17, 0)),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(35, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("办完距 17:00 截止还有 35 分钟。"))
    }

    // ------------------------------------------------------------------------------------------
    // D. 连续空档：绝不拼接
    // ------------------------------------------------------------------------------------------

    @Test
    fun `D a 15 minute gap plus a class plus a 10 minute gap cannot satisfy 25 minutes`() {
        val task = cameraTask(
            windowStart = demoAt(12, 15),
            windowEnd = demoAt(17, 0),
            deadline = demoAt(18, 0),
        )
        val blocks = listOf(
            // 12:15–12:30 空 15 分钟，12:30–16:50 有课，16:50–17:00 空 10 分钟；17:00 之后另有安排。
            demoBlock("long-course", "长实验课", demoAt(12, 30), demoAt(16, 50), BlockKind.COURSE, locked = true),
            demoBlock("evening", "晚间安排", demoAt(17, 0), NEXT_DAY.atStartOfDay(), BlockKind.REST, locked = true),
        )
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.suggestedEnd)
        assertNull(proposal.remainingMarginMinutes)
        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(25, proposal.requiredMinutes)
        // 15 + 10 两段都放不下，而且到当天结束都没有更长的连续空档 -> 两者可空。
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)
        assertTrue(proposal.hasReason("今天已没有足够的连续时间（需 25 分钟）。"))
    }

    @Test
    fun `D a single 20 minute gap is still not enough for 25 minutes`() {
        val task = cameraTask(
            windowStart = demoAt(12, 15),
            windowEnd = demoAt(17, 0),
            deadline = demoAt(18, 0),
        )
        val blocks = listOf(
            demoBlock("long-course", "长实验课", demoAt(12, 35), demoAt(16, 50), BlockKind.COURSE, locked = true),
            demoBlock("evening", "晚间安排", demoAt(17, 0), NEXT_DAY.atStartOfDay(), BlockKind.REST, locked = true),
        )
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)
        assertTrue(proposal.hasReason("今天已没有足够的连续时间（需 25 分钟）。"))
    }

    @Test
    fun `D meeting until 16 45 - earliest finish is 17 10 and overrun is 10 minutes`() {
        val blocks = baselineBlocks() +
            meetingBlock(start = demoAt(16, 0), end = demoAt(16, 45)) +
            cameraOldBlock()
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.suggestedEnd)
        assertNull(proposal.remainingMarginMinutes)
        assertEquals(demoAt(17, 10), proposal.earliestFinishIfInfeasible)
        assertEquals(10, proposal.overrunMinutes)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertTrue(proposal.hasReason("最早 17:10 办完，比 17:00 关门晚 10 分钟。"))
        assertTrue(proposal.reasons.any { it.contains("10 分钟") })
    }

    @Test
    fun `D gaps are not stitched around a class and a meeting`() {
        // 12:15–12:45 有 30 分钟、16:45–17:00 有 15 分钟，中间隔着课和会议。
        // 12:15 出发到得太早（开门 16:00、步行 10 分钟），而 16:45 之后只剩 15 分钟；
        // 两段不能拼起来，所以只能得到 16:45 出发、17:10 办完。
        val blocks = listOf(
            // 12:45–16:00 有课
            demoBlock("afternoon", "下午课", demoAt(12, 45), demoAt(16, 0), BlockKind.COURSE, locked = true),
            meetingBlock(start = demoAt(16, 0), end = demoAt(16, 45)),
        )
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertEquals(demoAt(17, 10), proposal.earliestFinishIfInfeasible)
        assertEquals(10, proposal.overrunMinutes)
    }

    // ------------------------------------------------------------------------------------------
    // E. 去程可以早于开门，但最早出发仍按 max(空档, now, windowStart - walk)
    // ------------------------------------------------------------------------------------------

    @Test
    fun `E with no class the start is 15 50 and service finishes at 16 15`() {
        val proposal = engine.planTask(
            cameraTask(),
            DEMO_DATE,
            demoAt(12, 15),
            listOf(lunchBlock(), readingBlock()), // 没有 14:00–16:00 的课
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(15, 50), proposal.suggestedStart)
        assertEquals(demoAt(16, 15), proposal.suggestedEnd)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(45, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("15:50–16:15 可办理，办完距 17:00 关门还有 45 分钟。"))
    }

    @Test
    fun `E with a class until 16 00 the start is pushed to 16 00`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(35, proposal.remainingMarginMinutes)
    }

    @Test
    fun `E with no course and an earlier now the trip is still delayed until 15 50`() {
        val proposal = engine.planTask(
            cameraTask(),
            DEMO_DATE,
            demoAt(9, 0),
            listOf(lunchBlock(), readingBlock()),
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(15, 50), proposal.suggestedStart)
        assertEquals(demoAt(16, 15), proposal.suggestedEnd)
    }

    // ------------------------------------------------------------------------------------------
    // F. 资料不齐 -> NEEDS_INFO；日期级截止不虚构 23:59；walk=0 可用
    // ------------------------------------------------------------------------------------------

    @Test
    fun `F missing walk minutes needs info and never schedules`() {
        val proposal = engine.planTask(
            cameraTask(walkMinutes = null),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status)
        assertEquals(listOf("路程用时"), proposal.missingInfo)
        assertNull(proposal.requiredMinutes)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.suggestedEnd)
        assertNull(proposal.latestDeparture)
        assertNull(proposal.remainingMarginMinutes)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)
        assertEquals(demoAt(17, 0), proposal.effectiveClose)
        assertEquals(CloseSource.WINDOW_END, proposal.closeSource)
        assertTrue(proposal.hasReason("路程用时"))
        assertTrue(proposal.reasons.any { it.contains("还缺") })
    }

    @Test
    fun `F missing handling minutes needs info and never schedules`() {
        val proposal = engine.planTask(
            cameraTask(handlingMinutes = null),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status)
        assertEquals(listOf("办理用时"), proposal.missingInfo)
        assertNull(proposal.requiredMinutes)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.latestDeparture)
        assertNull(proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("办理用时"))
    }

    @Test
    fun `F missing or blank location needs info and never schedules`() {
        for (location in listOf(null, "", "   ")) {
            val proposal = engine.planTask(
                cameraTask(location = location),
                DEMO_DATE,
                demoAt(12, 15),
                baselineBlocks(),
            )

            assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status, "location=$location")
            assertEquals(listOf("办理地点"), proposal.missingInfo, "location=$location")
            assertEquals(25, proposal.requiredMinutes)
            assertNull(proposal.suggestedStart)
            assertNull(proposal.latestDeparture)
            assertNull(proposal.earliestFinishIfInfeasible)
            assertTrue(proposal.reasons.any { it.contains("办理地点") })
        }
    }

    @Test
    fun `F unready materials need info and never schedule`() {
        val proposal = engine.planTask(
            cameraTask(
                materials = listOf(
                    Material("电池", ready = true),
                    Material("发票", ready = false),
                    Material("借用单", ready = false),
                ),
            ),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status)
        assertEquals(listOf("备齐材料：发票", "备齐材料：借用单"), proposal.missingInfo)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.suggestedEnd)
        assertNull(proposal.latestDeparture)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("备齐材料：发票"))
    }

    @Test
    fun `F no deadline and no window needs info`() {
        val proposal = engine.planTask(
            cameraTask(deadline = null, windowStart = null, windowEnd = null),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status)
        assertEquals(listOf("截止时间或办理窗口"), proposal.missingInfo)
        assertEquals(25, proposal.requiredMinutes)
        assertNull(proposal.effectiveClose)
        assertEquals(CloseSource.NONE, proposal.closeSource)
        assertNull(proposal.latestDeparture)
        assertNull(proposal.suggestedStart)
        assertTrue(proposal.hasReason("截止时间或办理窗口"))
    }

    @Test
    fun `F combined missing fields report all of them in a stable order`() {
        val task = cameraTask(
            walkMinutes = null,
            handlingMinutes = null,
            location = "  ",
            materials = listOf(Material("发票", ready = false)),
            deadline = null,
            deadlinePrecision = DeadlinePrecision.NONE,
            windowStart = null,
            windowEnd = null,
        )
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.NEEDS_INFO, proposal.status)
        assertEquals(
            listOf("路程用时", "办理用时", "办理地点", "备齐材料：发票", "截止时间或办理窗口"),
            proposal.missingInfo,
        )
        assertNull(proposal.requiredMinutes)
        assertNull(proposal.effectiveClose)
        assertEquals(CloseSource.NONE, proposal.closeSource)
        assertNull(proposal.latestDeparture)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.earliestFinishIfInfeasible)
    }

    @Test
    fun `F date-only deadline is ready without ever claiming a 23 59 deadline`() {
        val task = cameraTask(
            // 即使字段里带了 18:00，DATE 精度也只按“当天截止”处理，内部边界取当天末尾。
            deadline = demoAt(18, 0),
            deadlinePrecision = DeadlinePrecision.DATE,
            windowStart = null,
            windowEnd = null,
            materials = emptyList(),
        )
        val proposal = engine.planTask(
            task,
            DEMO_DATE,
            demoAt(12, 15),
            listOf(lunchBlock(), readingBlock()),
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(12, 45), proposal.suggestedStart)
        assertEquals(demoAt(13, 10), proposal.suggestedEnd)
        assertEquals(demoAt(23, 59), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(23, 34), proposal.latestDeparture)
        assertEquals(649, proposal.remainingMarginMinutes)
        assertEquals(25, proposal.requiredMinutes)
        assertTrue(proposal.reasons.none { it.contains("23:59") })
        assertTrue(proposal.reasons.none { it.contains("18:00") })
        assertTrue(proposal.hasReason("当天"))
        assertTrue(proposal.hasReason("12:45–13:10 可办理"))
    }

    @Test
    fun `F zero walk for an online task is allowed and queue defaults to zero`() {
        val task = cameraTask(
            walkMinutes = 0,
            queueMinutes = 0,
            handlingMinutes = 15,
            location = "线上",
            materials = emptyList(),
        )
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(15, proposal.requiredMinutes)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 15), proposal.suggestedEnd)
        assertEquals(demoAt(16, 45), proposal.latestDeparture)
        assertEquals(45, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("16:00–16:15 可办理，办完距 17:00 关门还有 45 分钟。"))
    }

    // ------------------------------------------------------------------------------------------
    // G. margin == 0 的提示；INFEASIBLE 原因里的超出分钟数
    // ------------------------------------------------------------------------------------------

    @Test
    fun `G zero margin against the deadline warns about on-site queueing`() {
        val proposal = engine.planTask(
            cameraTask(deadline = demoAt(16, 50)),
            DEMO_DATE,
            demoAt(16, 25),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 25), proposal.suggestedStart)
        assertEquals(demoAt(16, 50), proposal.suggestedEnd)
        assertEquals(0, proposal.remainingMarginMinutes)
        assertEquals(demoAt(16, 50), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertTrue(proposal.hasReason("恰在截止前办完"))
        assertTrue(proposal.hasReason("余量为 0，现场排队可能超时"))
    }

    @Test
    fun `G zero margin against window end warns about on-site queueing`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(16, 35), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 35), proposal.suggestedStart)
        assertEquals(demoAt(17, 0), proposal.suggestedEnd)
        assertEquals(0, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("恰在关门前办完"))
        assertTrue(proposal.hasReason("余量为 0，现场排队可能超时"))
        assertTrue(proposal.hasReason("17:00 关门"))
    }

    @Test
    fun `G infeasible reasons include the overrun minutes`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 45))
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertEquals(10, proposal.overrunMinutes)
        assertNotNull(proposal.reasons.firstOrNull { it.contains("17:10") && it.contains("10 分钟") })
    }

    // ------------------------------------------------------------------------------------------
    // J. 时间边界
    // ------------------------------------------------------------------------------------------

    @Test
    fun `J now equals latest departure - still ready with zero margin ending exactly at close`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(16, 35), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(demoAt(16, 35), proposal.suggestedStart)
        assertEquals(demoAt(17, 0), proposal.suggestedEnd)
        assertEquals(0, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("余量为 0"))
        assertTrue(proposal.hasReason("现场排队可能超时"))
    }

    @Test
    fun `J one minute after latest departure is infeasible with a one minute overrun`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(16, 36), baselineBlocks())

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(demoAt(17, 1), proposal.earliestFinishIfInfeasible)
        assertEquals(1, proposal.overrunMinutes)
        assertTrue(proposal.hasReason("最早 17:01 办完，比 17:00 关门晚 1 分钟。"))
    }

    @Test
    fun `J now before the available slot still gets the earliest slot`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(9, 0), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(35, proposal.remainingMarginMinutes)
    }

    @Test
    fun `J after the window closes earliest finish and overrun ignore the closing limit`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(17, 5), baselineBlocks())

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertEquals(demoAt(17, 30), proposal.earliestFinishIfInfeasible)
        assertEquals(30, proposal.overrunMinutes)
        assertTrue(proposal.hasReason("最早 17:30 办完，比 17:00 关门晚 30 分钟。"))
    }

    @Test
    fun `J at the closing minute earliest finish is five minutes late`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(17, 0), baselineBlocks())

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertEquals(demoAt(17, 25), proposal.earliestFinishIfInfeasible)
        assertEquals(25, proposal.overrunMinutes)
    }

    @Test
    fun `J no continuous slot before midnight leaves earliest finish empty`() {
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(23, 50), baselineBlocks())

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertTrue(proposal.hasReason("今天已没有足够的连续时间（需 25 分钟）。"))
    }

    @Test
    fun `J a block ending exactly at the suggested start is allowed (half-open intervals)`() {
        val blocks = baselineBlocks() + meetingBlock(start = demoAt(16, 25), end = demoAt(16, 40))
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(35, proposal.remainingMarginMinutes)
    }

    @Test
    fun `J a deadline on an earlier date means already closed`() {
        val deadlineYesterday = demoAt(LocalDate.of(2026, 12, 9), 18, 0)
        val proposal = engine.planTask(
            cameraTask(deadline = deadlineYesterday),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertEquals(deadlineYesterday, proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(LocalDate.of(2026, 12, 9), 17, 35), proposal.latestDeparture)
        assertEquals(demoAt(16, 25), proposal.earliestFinishIfInfeasible)
        assertEquals(1345, proposal.overrunMinutes)
        assertTrue(proposal.reasons.any { it.contains("1345 分钟") })
    }

    @Test
    fun `J a window that closed on an earlier date means already closed`() {
        val yesterday = LocalDate.of(2026, 12, 9)
        val task = cameraTask(
            windowStart = demoAt(yesterday, 16, 0),
            windowEnd = demoAt(yesterday, 17, 0),
            deadline = demoAt(18, 0),
        )
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertEquals(demoAt(yesterday, 17, 0), proposal.effectiveClose)
        assertEquals(CloseSource.WINDOW_END, proposal.closeSource)
        assertEquals(demoAt(yesterday, 16, 35), proposal.latestDeparture)
        assertEquals(demoAt(13, 10), proposal.earliestFinishIfInfeasible)
        assertEquals(1210, proposal.overrunMinutes)
        assertTrue(proposal.reasons.any { it.contains("1210 分钟") })
    }

    @Test
    fun `J a same-day deadline that already passed means closed`() {
        // 截止 12:00，now 12:15；窗口虽在今天 16:00–17:00，但较早的截止已过 -> 按截止关闭。
        val proposal = engine.planTask(
            cameraTask(deadline = demoAt(12, 0)),
            DEMO_DATE,
            demoAt(12, 15),
            baselineBlocks(),
        )

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertEquals(demoAt(12, 0), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(11, 35), proposal.latestDeparture)
        assertEquals(demoAt(16, 25), proposal.earliestFinishIfInfeasible)
        assertEquals(265, proposal.overrunMinutes)
        assertTrue(proposal.reasons.any { it.contains("265 分钟") })
    }

    @Test
    fun `J a deadline without any window still schedules against that deadline`() {
        val task = cameraTask(windowStart = null, windowEnd = null)
        val proposal = engine.planTask(task, DEMO_DATE, demoAt(12, 15), baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        // 没有开门约束：午饭后的第一段可用时间就是 12:45。
        assertEquals(demoAt(12, 45), proposal.suggestedStart)
        assertEquals(demoAt(13, 10), proposal.suggestedEnd)
        assertEquals(demoAt(18, 0), proposal.effectiveClose)
        assertEquals(CloseSource.DEADLINE, proposal.closeSource)
        assertEquals(demoAt(17, 35), proposal.latestDeparture)
        assertEquals(290, proposal.remainingMarginMinutes)
        assertTrue(proposal.hasReason("12:45–13:10 可办理，办完距 18:00 截止还有 290 分钟。"))
    }

    @Test
    fun `J now can be on the previous day while planning the target date`() {
        val previousEvening = demoAt(LocalDate.of(2026, 12, 9), 20, 0)
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, previousEvening, baselineBlocks())

        assertEquals(ScheduleStatus.READY, proposal.status)
        assertEquals(demoAt(16, 0), proposal.suggestedStart)
        assertEquals(demoAt(16, 25), proposal.suggestedEnd)
        assertEquals(35, proposal.remainingMarginMinutes)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
    }

    @Test
    fun `J a fully occupied day is infeasible and leaves earliest finish empty`() {
        // 全天都被安排占满：没有任何可用空档，earliest 与 overrun 均应为空。
        val blocks = listOf(
            demoBlock(
                "all-day",
                "全天安排",
                DEMO_DATE.atStartOfDay(),
                NEXT_DAY.atStartOfDay(),
                BlockKind.REST,
                locked = true,
            ),
        )
        val proposal = engine.planTask(cameraTask(), DEMO_DATE, demoAt(12, 15), blocks)

        assertEquals(ScheduleStatus.INFEASIBLE, proposal.status)
        assertNull(proposal.suggestedStart)
        assertNull(proposal.earliestFinishIfInfeasible)
        assertNull(proposal.overrunMinutes)
        assertEquals(demoAt(16, 35), proposal.latestDeparture)
        assertTrue(proposal.hasReason("今天已没有足够的连续时间（需 25 分钟）。"))
    }
}
