package com.aidaily.core.scheduling

import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * replan 的规则单测（B、I 及“只动冲突项”的边界）。
 */
class ReplanTest {
    private val engine = SchedulingEngine()
    private val baseVersion = 7
    private val now = demoAt(12, 15)

    private val defaultTasks: List<Task> = listOf(cameraTask(), readingTask(), printTask())

    private fun replan(
        blocks: List<ScheduleBlock>,
        tasks: List<Task> = defaultTasks,
    ): ReplanProposal = engine.replan(
        ReplanRequest(
            now = now,
            date = DEMO_DATE,
            tasks = tasks,
            blocks = blocks,
            baseVersion = baseVersion,
        ),
    )

    // ------------------------------------------------------------------------------------------
    // B. 临时加会 16:00–16:30：只动还相机到 16:30–16:55
    // ------------------------------------------------------------------------------------------

    @Test
    fun `B meeting until 16 30 - only the camera block moves to 16 30-16 55 with margin 5`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertEquals(baseVersion, proposal.baseVersion)
        assertEquals(DEMO_DATE, proposal.date)
        assertEquals(1, proposal.changes.size)
        assertEquals(emptyList(), proposal.unresolvedTaskIds)
        assertNull(proposal.broaderAlternative)
        assertTrue(proposal.hasChanges)
        assertTrue(proposal.hasConflict)

        val change = proposal.changes.single()
        assertEquals("replan-camera-camera-old", change.id)
        assertEquals("camera", change.taskId)
        assertEquals("还相机", change.taskTitle)
        assertEquals("camera-old", change.oldBlockId)
        assertEquals(demoAt(16, 0), change.oldStart)
        assertEquals(demoAt(16, 25), change.oldEnd)
        assertEquals(demoAt(16, 30), change.newStart)
        assertEquals(demoAt(16, 55), change.newEnd)
        assertEquals(5, change.remainingMarginMinutes)
        assertFalse(change.isBroaderScope)
        assertTrue(change.isMove)

        // 原因必须说明旧时段被什么挡住，并给新结论。
        assertTrue(change.reason.contains("16:00–16:30 有会"), change.reason)
        assertTrue(change.reason.contains("临时会议"), change.reason)
        assertTrue(change.reason.contains("16:30 出发"), change.reason)
        assertTrue(change.reason.contains("16:55 办完"), change.reason)
        assertTrue(change.reason.contains("5 分钟"), change.reason)
        assertTrue(change.reason.contains("17:00 关门"), change.reason)

        // 只动直接冲突的 TASK 块：阅读、无关的打印任务都不得出现在变更里。
        assertTrue(proposal.changes.none { it.oldBlockId == "reading" })
        assertTrue(proposal.changes.none { it.oldBlockId == "print-old" })
        assertTrue(proposal.changes.none { it.taskId == "print" })
        assertTrue(proposal.notes.any { it.contains("其余安排保持原位") })
    }

    @Test
    fun `B meeting until 16 35 - camera moves to 16 35-17 00 with zero margin warning`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 35)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertEquals(1, proposal.changes.size)
        assertEquals(emptyList(), proposal.unresolvedTaskIds)
        assertNull(proposal.broaderAlternative)

        val change = proposal.changes.single()
        assertEquals(demoAt(16, 35), change.newStart)
        assertEquals(demoAt(17, 0), change.newEnd)
        assertEquals(0, change.remainingMarginMinutes)
        assertTrue(change.reason.contains("16:00–16:35 有会"), change.reason)
        assertTrue(change.reason.contains("16:35 出发"), change.reason)
        assertTrue(change.reason.contains("恰在关门前办完"), change.reason)
        assertTrue(change.reason.contains("余量为 0，现场排队可能超时"), change.reason)
        assertTrue(change.reason.contains("17:00 关门"), change.reason)
    }

    @Test
    fun `B meeting until 16 45 - no main plan, camera unresolved, earliest 17 10 with overrun 10`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 45)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertTrue(proposal.changes.isEmpty())
        assertEquals(listOf("camera"), proposal.unresolvedTaskIds)
        assertNull(proposal.broaderAlternative)
        assertFalse(proposal.hasChanges)
        assertTrue(proposal.hasConflict)
        assertTrue(proposal.notes.any { it.contains("17:10") && it.contains("10 分钟") }, proposal.notes.joinToString())
        assertTrue(proposal.notes.any { it.contains("还相机") })

        // 同一条件下直接问 planTask：忽略关闭限制的最早办完是 17:10，比 17:00 关门晚 10 分钟。
        val single = engine.planTask(cameraTask(), DEMO_DATE, now, blocks)
        assertEquals(ScheduleStatus.INFEASIBLE, single.status)
        assertNull(single.suggestedStart)
        assertEquals(demoAt(17, 10), single.earliestFinishIfInfeasible)
        assertEquals(10, single.overrunMinutes)
        assertEquals(demoAt(16, 35), single.latestDeparture)
        assertTrue(single.hasReason("最早 17:10 办完，比 17:00 关门晚 10 分钟。"))
    }

    @Test
    fun `B main plan never moves the locked reading or the unrelated movable print task`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        val movedOldIds = proposal.changes.mapNotNull { it.oldBlockId }.toSet()
        assertEquals(setOf("camera-old"), movedOldIds)
        // 19:00 的阅读是锁定 TASK 块，即便在更宽备选里也不会被列进主方案。
        assertEquals(1, proposal.changes.size)
        assertTrue(proposal.changes.all { it.taskId == "camera" })
    }

    // ------------------------------------------------------------------------------------------
    // 无冲突与不参与移动的块
    // ------------------------------------------------------------------------------------------

    @Test
    fun `no conflict - empty changes and the standard note`() {
        val blocks = baselineBlocks() + cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertEquals(baseVersion, proposal.baseVersion)
        assertTrue(proposal.changes.isEmpty())
        assertTrue(proposal.unresolvedTaskIds.isEmpty())
        assertNull(proposal.broaderAlternative)
        assertEquals(listOf("当前安排没有冲突"), proposal.notes)
        assertFalse(proposal.hasChanges)
        assertFalse(proposal.hasConflict)
    }

    @Test
    fun `locked conflicting TASK block is never a direct conflict`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock(locked = true) + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertTrue(proposal.changes.isEmpty())
        assertTrue(proposal.unresolvedTaskIds.isEmpty())
    }

    @Test
    fun `non-TODO task is never moved even when its TASK block intersects a fixed block`() {
        val waitingCamera = cameraTask(status = TaskStatus.WAITING)
        val tasks = listOf(waitingCamera, readingTask(), printTask())
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks, tasks)

        assertTrue(proposal.changes.isEmpty())
        assertTrue(proposal.unresolvedTaskIds.isEmpty())
    }

    @Test
    fun `a TASK block overlapping another TASK block is not a direct conflict without a fixed blocker`() {
        // camera-old 16:00–16:25 与 print-old 16:05–16:25 相交，但没有固定块 overlap：不属于直接冲突。
        val blocks = baselineBlocks() + cameraOldBlock() + printOldBlock(start = demoAt(16, 5), end = demoAt(16, 25))
        val proposal = replan(blocks)

        assertTrue(proposal.changes.isEmpty())
        assertTrue(proposal.unresolvedTaskIds.isEmpty())
    }

    // ------------------------------------------------------------------------------------------
    // 主方案：两个直接冲突按旧开始时间排序，仅移动冲突项
    // ------------------------------------------------------------------------------------------

    @Test
    fun `two direct conflicts are moved in old start order with stable ids`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() + printOldBlock(start = demoAt(16, 25), end = demoAt(16, 45))
        val proposal = replan(blocks)

        assertEquals(emptyList(), proposal.unresolvedTaskIds)
        assertNull(proposal.broaderAlternative)
        assertEquals(2, proposal.changes.size)
        assertEquals(listOf("replan-camera-camera-old", "replan-print-print-old"), proposal.changes.map { it.id })

        val camera = proposal.changes[0]
        assertEquals(demoAt(16, 30), camera.newStart)
        assertEquals(demoAt(16, 55), camera.newEnd)
        assertEquals(5, camera.remainingMarginMinutes)
        assertTrue(camera.reason.contains("16:00–16:30 有会"), camera.reason)

        // 打印需要 20 分钟：避开已放入的 16:30–16:55 后，被安排到午餐后的 12:45–13:05。
        val print = proposal.changes[1]
        assertEquals("print-old", print.oldBlockId)
        assertEquals("打印实验报告", print.taskTitle)
        assertEquals(demoAt(16, 25), print.oldStart)
        assertEquals(demoAt(16, 45), print.oldEnd)
        assertEquals(demoAt(12, 45), print.newStart)
        assertEquals(demoAt(13, 5), print.newEnd)
        assertEquals(295, print.remainingMarginMinutes)
        assertFalse(print.isBroaderScope)
        assertTrue(print.reason.contains("16:00–16:30 有会"), print.reason)
        assertFalse(print.reason.contains("已超过"), print.reason)

        assertTrue(proposal.changes.none { it.oldBlockId == "reading" })
    }

    // ------------------------------------------------------------------------------------------
    // I. 若也移动「打印实验报告」：备选方案只多动一个任务，不牵动无关任务
    // ------------------------------------------------------------------------------------------

    private fun broaderScenario(): Pair<List<ScheduleBlock>, List<Task>> {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() +
            printOldBlock(start = demoAt(16, 30), end = demoAt(16, 50)) +
            pickupOldBlock(start = demoAt(13, 30), end = demoAt(13, 40))
        val tasks = listOf(cameraTask(), readingTask(), printTask(), pickupTask())
        return blocks to tasks
    }

    @Test
    fun `I broader alternative moves exactly one extra task and is offered when the main plan is stuck`() {
        val (blocks, tasks) = broaderScenario()
        val proposal = replan(blocks, tasks)

        // 主方案：打印块 16:30–16:50 不是直接冲突，按规则冻结；还相机推到 16:50 出发也只能 17:15 办完。
        assertTrue(proposal.changes.isEmpty())
        assertEquals(listOf("camera"), proposal.unresolvedTaskIds)
        assertTrue(proposal.notes.any { it.contains("17:15") && it.contains("15 分钟") }, proposal.notes.joinToString())

        val alternative = proposal.broaderAlternative
        assertNotNull(alternative)
        assertEquals("若也移动「打印实验报告」", alternative.title)
        assertEquals(2, alternative.changes.size)

        val camera = alternative.changes[0]
        assertEquals("camera-old", camera.oldBlockId)
        assertEquals(demoAt(16, 30), camera.newStart)
        assertEquals(demoAt(16, 55), camera.newEnd)
        assertEquals(5, camera.remainingMarginMinutes)
        assertFalse(camera.isBroaderScope)

        val print = alternative.changes[1]
        assertEquals("print-old", print.oldBlockId)
        assertEquals("打印实验报告", print.taskTitle)
        assertEquals(demoAt(16, 30), print.oldStart)
        assertEquals(demoAt(16, 50), print.oldEnd)
        assertEquals(demoAt(12, 45), print.newStart)
        assertEquals(demoAt(13, 5), print.newEnd)
        assertEquals(295, print.remainingMarginMinutes)
        assertTrue(print.isBroaderScope)
        assertTrue(print.reason.contains("额外移动"), print.reason)
        assertTrue(print.reason.contains("打印实验报告"), print.reason)
        assertTrue(print.reason.contains("12:45 出发"), print.reason)

        // 只多动一个：“取快递”与 19:00 的阅读都不在备选里。
        val touched = alternative.changes.mapNotNull { it.oldBlockId }.toSet()
        assertEquals(setOf("camera-old", "print-old"), touched)
        assertTrue(alternative.changes.none { it.taskId == "pickup" })
        assertTrue(alternative.changes.none { it.taskId == "reading" })
        assertTrue(alternative.notes.isNotEmpty())
    }

    @Test
    fun `I broader alternative keeps unrelated blocks intact when applied`() {
        val (blocks, tasks) = broaderScenario()
        val proposal = replan(blocks, tasks)
        val alternative = proposal.broaderAlternative
        assertNotNull(alternative)

        // 用户选择备选方案时，用同样的 baseVersion，把备选变更作为勾选集合交给 applySelection。
        val altProposal = proposal.copy(changes = alternative.changes)
        val result = engine.applySelection(
            ApplySelectionRequest(
                proposal = altProposal,
                selectedChangeIds = alternative.changes.map { it.id }.toSet(),
                currentBlocks = blocks,
                tasks = tasks,
                currentVersion = baseVersion,
                now = now,
            ),
        )

        assertTrue(result.success, result.message)
        assertNull(result.failure)
        assertEquals(blocks.size, result.blocks.size)

        val byId = result.blocks.associateBy { it.id }
        assertEquals(demoAt(16, 30), byId.getValue("camera-old").start)
        assertEquals(demoAt(16, 55), byId.getValue("camera-old").end)
        assertEquals(demoAt(12, 45), byId.getValue("print-old").start)
        assertEquals(demoAt(13, 5), byId.getValue("print-old").end)
        assertEquals(BlockOrigin.REPLAN, byId.getValue("camera-old").origin)
        assertEquals(BlockOrigin.REPLAN, byId.getValue("print-old").origin)

        // 未涉及的任何块都原样保留。
        val movedIds = setOf("camera-old", "print-old")
        for (original in blocks) {
            if (original.id in movedIds) continue
            assertEquals(original, byId.getValue(original.id), "block ${original.id} must stay untouched")
        }
        val pickup = byId.getValue("pickup-old")
        assertEquals(demoAt(13, 30), pickup.start)
        assertEquals(demoAt(13, 40), pickup.end)
        val reading = byId.getValue("reading")
        assertEquals(demoAt(19, 0), reading.start)
        assertEquals(demoAt(19, 30), reading.end)
        assertNoOverlappingBlocks(result.blocks)
    }

    // ------------------------------------------------------------------------------------------
    // 更宽备选不应在多任务时漏掉次序：先排主冲突，再排额外任务。
    // ------------------------------------------------------------------------------------------

    @Test
    fun `I when the main plan already resolves the conflict no broader alternative is offered`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 30)) +
            cameraOldBlock() + printOldBlock(start = demoAt(13, 0), end = demoAt(13, 20))
        val proposal = replan(blocks)

        assertTrue(proposal.broaderAlternative == null)
        assertEquals(1, proposal.changes.size)
    }
}

/** 左闭右开区间下，最终块之间不应再有重叠。 */
internal fun assertNoOverlappingBlocks(blocks: List<ScheduleBlock>) {
    for (i in blocks.indices) {
        for (j in i + 1 until blocks.size) {
            val a = blocks[i]
            val b = blocks[j]
            if (a.date != b.date) continue
            assertFalse(
                a.start.isBefore(b.end) && b.start.isBefore(a.end),
                "blocks overlap: ${a.id} [${a.start}, ${a.end}) and ${b.id} [${b.start}, ${b.end})",
            )
        }
    }
}
