package com.aidaily.core.scheduling

import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.Task
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * applySelection 的规则单测（H 及时间边界）。
 *
 * 两项直接冲突的场景：
 *   - 16:00–16:30 临时会议（固定）
 *   - camera-old 16:00–16:25 -> 主方案 16:30–16:55
 *   - print-old 16:25–16:45 -> 主方案 12:45–13:05
 * 若只勾选 camera，print-old 还留在原位 16:25–16:45，会挡住 camera 的新时段。
 */
class ApplySelectionTest {
    private val engine = SchedulingEngine()
    private val baseVersion = 11
    private val now = demoAt(12, 15)

    private fun tasks(): List<Task> = listOf(cameraTask(), readingTask(), printTask())

    private fun conflictBlocks(): List<ScheduleBlock> = baselineBlocks() + listOf(
        meetingBlock(end = demoAt(16, 30)),
        // 带上版本、备注、演示标记，验证采用后除允许变动的字段外都保留。
        cameraOldBlock(version = 3, isDemo = true, note = "带电池和借用单"),
        printOldBlock(start = demoAt(16, 25), end = demoAt(16, 45)),
    )

    private fun proposal(
        blocks: List<ScheduleBlock> = conflictBlocks(),
        tasks: List<Task> = tasks(),
    ): ReplanProposal = engine.replan(
        ReplanRequest(now = now, date = DEMO_DATE, tasks = tasks, blocks = blocks, baseVersion = baseVersion),
    )

    private fun apply(
        proposal: ReplanProposal,
        selected: Set<String>,
        blocks: List<ScheduleBlock>,
        currentVersion: Int = baseVersion,
        at: LocalDateTime = now,
        tasks: List<Task> = tasks(),
    ): ApplySelectionResult = engine.applySelection(
        ApplySelectionRequest(
            proposal = proposal,
            selectedChangeIds = selected,
            currentBlocks = blocks,
            tasks = tasks,
            currentVersion = currentVersion,
            now = at,
        ),
    )

    /** 单个直接冲突（只有还相机），主方案 16:30–16:55。 */
    private fun singleConflictBlocks(): List<ScheduleBlock> =
        baselineBlocks() + meetingBlock(end = demoAt(16, 30)) + cameraOldBlock()

    // ------------------------------------------------------------------------------------------
    // H. 全选成功：保留旧 id，只更新被选中的块
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H full selection succeeds and returns the complete updated block list`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        assertEquals(
            listOf("replan-camera-camera-old", "replan-print-print-old"),
            proposal.changes.map { it.id },
        )
        assertEquals(listOf(5, 295), proposal.changes.map { it.remainingMarginMinutes })

        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks)

        assertTrue(result.success, result.message)
        assertNull(result.failure)
        assertEquals(blocks.size, result.blocks.size)
        assertTrue(result.message.isNotEmpty())

        val byId = result.blocks.associateBy { it.id }
        val cameraOriginal = blocks.single { it.id == "camera-old" }
        val camera = byId.getValue("camera-old")
        assertEquals(demoAt(16, 30), camera.start)
        assertEquals(demoAt(16, 55), camera.end)
        assertEquals("还相机", camera.title)
        assertEquals("camera", camera.taskId)
        assertEquals(now, camera.updatedAt)
        assertEquals(cameraOriginal.version + 1, camera.version)
        assertEquals(BlockOrigin.REPLAN, camera.origin)
        // locked / isDemo / kind 不得被采用流程改写。
        assertEquals(BlockKind.TASK, camera.kind)
        assertFalse(camera.locked)
        assertTrue(camera.isDemo)
        assertEquals("带电池和借用单", camera.note)
        assertEquals(cameraOriginal.createdAt, camera.createdAt)
        assertEquals("camera-old", camera.id)

        val printOriginal = blocks.single { it.id == "print-old" }
        val print = byId.getValue("print-old")
        assertEquals(demoAt(12, 45), print.start)
        assertEquals(demoAt(13, 5), print.end)
        assertEquals("打印实验报告", print.title)
        assertEquals(now, print.updatedAt)
        assertEquals(printOriginal.version + 1, print.version)
        assertEquals(BlockOrigin.REPLAN, print.origin)
        assertEquals(BlockKind.TASK, print.kind)
        assertFalse(print.locked)
        assertFalse(print.isDemo)
        assertEquals(printOriginal.createdAt, print.createdAt)

        // 其他块逐个相等：包括 19:00 的已锁定阅读和 16:00–16:30 的会议。
        val movedIds = setOf("camera-old", "print-old")
        for (original in blocks) {
            if (original.id in movedIds) continue
            assertEquals(original, byId.getValue(original.id), "block ${original.id} must stay untouched")
        }
        val reading = byId.getValue("reading")
        assertEquals(demoAt(19, 0), reading.start)
        assertEquals(demoAt(19, 30), reading.end)
        assertEquals(blocks.single { it.id == "reading" }, reading)

        assertNoOverlappingBlocks(result.blocks)
    }

    // ------------------------------------------------------------------------------------------
    // H. 只选一项：按最终勾选组合重新校验
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H camera alone is rejected because the retained print block now blocks its new slot`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val cameraChange = proposal.changes.single { it.oldBlockId == "camera-old" }

        val result = apply(proposal, setOf(cameraChange.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("打印实验报告"), result.message)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H print alone succeeds and the unselected conflicting camera block stays exactly as it was`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val printChange = proposal.changes.single { it.oldBlockId == "print-old" }

        val result = apply(proposal, setOf(printChange.id), blocks)

        assertTrue(result.success, result.message)
        assertNull(result.failure)
        assertEquals(blocks.size, result.blocks.size)

        val byId = result.blocks.associateBy { it.id }
        val print = byId.getValue("print-old")
        assertEquals(demoAt(12, 45), print.start)
        assertEquals(demoAt(13, 5), print.end)
        assertEquals(BlockOrigin.REPLAN, print.origin)
        assertEquals(now, print.updatedAt)

        // 没勾选的 camera-old 保持原样，即使它仍然和会议冲突（留待用户处理）。
        val camera = byId.getValue("camera-old")
        assertEquals(blocks.single { it.id == "camera-old" }, camera)
        assertEquals(demoAt(16, 0), camera.start)
        assertEquals(demoAt(16, 25), camera.end)
        assertTrue(camera.start.isBefore(demoAt(16, 30)) && demoAt(16, 0).isBefore(camera.end))

        assertEquals(blocks.single { it.id == "reading" }, byId.getValue("reading"))
    }

    @Test
    fun `H the full selection revalidates as a combination and succeeds`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)

        // 只选 camera 失败、只选 print 成功；两项一起选时旧块都先移除，互不阻挡。
        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks)

        assertTrue(result.success, result.message)
        assertNoOverlappingBlocks(result.blocks)
    }

    // ------------------------------------------------------------------------------------------
    // H. 版本冲突 / 未选择 / 失效 ID
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H stale version fails with the exact message before anything else`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)

        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks, currentVersion = baseVersion + 1)

        assertFalse(result.success)
        assertEquals(ApplyFailure.VERSION_CONFLICT, result.failure)
        assertEquals("安排刚有变化，重新看一下", result.message)
        assertTrue(result.blocks.isEmpty())

        // 版本校验优先于“未选择”。
        val emptyAndStale = apply(proposal, emptySet(), blocks, currentVersion = baseVersion + 1)
        assertEquals(ApplyFailure.VERSION_CONFLICT, emptyAndStale.failure)
        assertEquals("安排刚有变化，重新看一下", emptyAndStale.message)
    }

    @Test
    fun `H empty selection is NOTHING_SELECTED`() {
        val blocks = conflictBlocks()
        val result = apply(proposal(blocks), emptySet(), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NOTHING_SELECTED, result.failure)
        assertTrue(result.message.isNotEmpty())
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H unknown selected change id is INVALID_CHANGE`() {
        val blocks = conflictBlocks()
        val result = apply(proposal(blocks), setOf("no-such-change"), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.INVALID_CHANGE, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    // ------------------------------------------------------------------------------------------
    // H. 确认前新增一节课 -> NEW_CONFLICT
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H a course added after the preview makes the camera move a NEW_CONFLICT`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val newCourse = demoBlock(
            id = "new-course",
            title = "临时加课",
            start = demoAt(16, 30),
            end = demoAt(16, 50),
            kind = BlockKind.COURSE,
            locked = true,
        )
        val currentBlocks = blocks + newCourse

        // currentVersion 没变，所以不是 VERSION_CONFLICT；但最终组合里 16:30–16:55 撞上了新课。
        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), currentBlocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("临时加课"), result.message)
        assertTrue(result.message.contains("课程"), result.message)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H a newly added course that only hits the unselected move blocks the full selection`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val newCourse = demoBlock(
            id = "new-course",
            title = "临时加课",
            start = demoAt(12, 45),
            end = demoAt(13, 0),
            kind = BlockKind.COURSE,
            locked = true,
        )

        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks + newCourse)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("打印实验报告"), result.message)
        assertTrue(result.message.contains("临时加课"), result.message)
    }

    // ------------------------------------------------------------------------------------------
    // H. 旧块被移动 / 消失 -> STALE_BLOCK
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H old block moved to another time is STALE_BLOCK`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val movedOld = blocks.map {
            if (it.id == "camera-old") it.copy(start = demoAt(16, 5), end = demoAt(16, 30)) else it
        }

        val result = apply(proposal, setOf("replan-camera-camera-old"), movedOld)

        assertFalse(result.success)
        assertEquals(ApplyFailure.STALE_BLOCK, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H old block that disappeared is STALE_BLOCK`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val missingOld = blocks.filterNot { it.id == "camera-old" }

        val result = apply(proposal, setOf("replan-camera-camera-old"), missingOld)

        assertFalse(result.success)
        assertEquals(ApplyFailure.STALE_BLOCK, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H only selected old blocks are checked for staleness`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        // camera-old 在预览后被改了，但用户只勾了打印：未勾选的旧块不参与本次校验。
        val changedUnselected = blocks.map {
            if (it.id == "camera-old") it.copy(start = demoAt(16, 5), end = demoAt(16, 30)) else it
        }

        val result = apply(proposal, setOf("replan-print-print-old"), changedUnselected)

        assertTrue(result.success, result.message)
        val camera = result.blocks.single { it.id == "camera-old" }
        assertEquals(demoAt(16, 5), camera.start)
        assertEquals(demoAt(16, 30), camera.end)
        assertEquals(changedUnselected.single { it.id == "camera-old" }, camera)
    }

    // ------------------------------------------------------------------------------------------
    // H. 关闭时刻 / 窗口 / 时长 / now 的最终校验
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H a change shortened below the required duration is NEW_CONFLICT`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(16, 30), newEnd = demoAt(16, 50))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("不足以完成"), result.message)
        assertTrue(result.message.contains("16:55"), result.message)
    }

    @Test
    fun `H a change ending after window close is NEW_CONFLICT`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(16, 30), newEnd = demoAt(17, 5))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("17:00 关门"), result.message)
        assertTrue(result.message.contains("17:05"), result.message)
    }

    @Test
    fun `H a change whose trip finishes after window close is NEW_CONFLICT`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(16, 40), newEnd = demoAt(17, 5))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("17:05"), result.message)
        assertTrue(result.message.contains("已超过 17:00 关门"), result.message)
    }

    @Test
    fun `H a change finishing after an earlier explicit deadline is NEW_CONFLICT`() {
        val blocks = baselineBlocks() + cameraOldBlock()
        val deadlineTasks = listOf(cameraTask(deadline = demoAt(16, 50)), readingTask(), printTask())
        val change = ScheduleChange(
            id = "camera-late",
            taskId = "camera",
            taskTitle = "还相机",
            oldBlockId = "camera-old",
            oldStart = demoAt(16, 0),
            oldEnd = demoAt(16, 25),
            newStart = demoAt(16, 30),
            newEnd = demoAt(16, 55),
            reason = "测试用",
            remainingMarginMinutes = 25,
        )
        val manualProposal = ReplanProposal(
            baseVersion = baseVersion,
            date = DEMO_DATE,
            changes = listOf(change),
        )

        val result = apply(manualProposal, setOf(change.id), blocks, tasks = deadlineTasks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("16:55"), result.message)
        assertTrue(result.message.contains("16:50 截止"), result.message)
    }

    @Test
    fun `H a change starting before now is NEW_CONFLICT`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(12, 0), newEnd = demoAt(12, 25))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("早于当前时间"), result.message)
    }

    @Test
    fun `H applying after the proposed start has passed is NEW_CONFLICT`() {
        val blocks = singleConflictBlocks()
        val proposal = proposal(blocks)

        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks, at = demoAt(16, 31))

        assertFalse(result.success)
        assertEquals(ApplyFailure.NEW_CONFLICT, result.failure)
        assertTrue(result.message.contains("早于当前时间"), result.message)
    }

    @Test
    fun `H applying exactly at the proposed start is allowed`() {
        val blocks = singleConflictBlocks()
        val proposal = proposal(blocks)

        val result = apply(proposal, proposal.changes.map { it.id }.toSet(), blocks, at = demoAt(16, 30))

        assertTrue(result.success, result.message)
        assertEquals(demoAt(16, 30), result.blocks.single { it.id == "camera-old" }.start)
    }

    @Test
    fun `H a change that crosses into the next day is INVALID_CHANGE`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(16, 30), newEnd = NEXT_DAY.atStartOfDay().plusMinutes(10))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.INVALID_CHANGE, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H a zero length new interval is INVALID_CHANGE`() {
        val blocks = singleConflictBlocks()
        val base = proposal(blocks)
        val change = base.changes.single()
        val tampered = change.copy(newStart = demoAt(16, 30), newEnd = demoAt(16, 30))

        val result = apply(base.copy(changes = listOf(tampered)), setOf(tampered.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.INVALID_CHANGE, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H applying a move that ends exactly at closing succeeds`() {
        val blocks = baselineBlocks() + meetingBlock(end = demoAt(16, 35)) + cameraOldBlock()
        val proposal = proposal(blocks)
        val change = proposal.changes.single()
        assertEquals(demoAt(16, 35), change.newStart)
        assertEquals(demoAt(17, 0), change.newEnd)
        assertEquals(0, change.remainingMarginMinutes)

        val result = apply(proposal, setOf(change.id), blocks)

        assertTrue(result.success, result.message)
        val camera = result.blocks.single { it.id == "camera-old" }
        assertEquals(demoAt(16, 35), camera.start)
        assertEquals(demoAt(17, 0), camera.end)
        assertNoOverlappingBlocks(result.blocks)
    }

    @Test
    fun `H departure may be earlier than opening and wait for the window`() {
        // 没有 14:00–16:00 的课；15:00 出发，15:10 到门口等 16:00 开门，16:15 办完，16:25 的块仍有效。
        val blocks = listOf(lunchBlock(), readingBlock(), cameraOldBlock())
        val change = ScheduleChange(
            id = "camera-wait",
            taskId = "camera",
            taskTitle = "还相机",
            oldBlockId = "camera-old",
            oldStart = demoAt(16, 0),
            oldEnd = demoAt(16, 25),
            newStart = demoAt(15, 0),
            newEnd = demoAt(16, 25),
            reason = "测试用：去程早于开门，等待后办理",
            remainingMarginMinutes = 45,
        )
        val manualProposal = ReplanProposal(
            baseVersion = baseVersion,
            date = DEMO_DATE,
            changes = listOf(change),
        )

        val result = apply(manualProposal, setOf(change.id), blocks)

        assertTrue(result.success, result.message)
        val camera = result.blocks.single { it.id == "camera-old" }
        assertEquals(demoAt(15, 0), camera.start)
        assertEquals(demoAt(16, 25), camera.end)
        assertEquals(BlockOrigin.REPLAN, camera.origin)
    }

    // ------------------------------------------------------------------------------------------
    // 其他：未选中的旧冲突保留是允许的；items 数量不变等
    // ------------------------------------------------------------------------------------------

    @Test
    fun `H a selected change whose old block is not a TASK block is INVALID_CHANGE`() {
        val blocks = conflictBlocks()
        val fixedBlock = blocks.single { it.id == "course" }
        val bad = ScheduleChange(
            id = "move-course",
            taskId = "camera",
            taskTitle = "还相机",
            oldBlockId = "course",
            oldStart = fixedBlock.start,
            oldEnd = fixedBlock.end,
            newStart = demoAt(16, 30),
            newEnd = demoAt(16, 55),
            reason = "测试：尝试移动固定课程",
        )
        val manualProposal = ReplanProposal(
            baseVersion = baseVersion,
            date = DEMO_DATE,
            changes = listOf(bad),
        )

        val result = apply(manualProposal, setOf(bad.id), blocks)

        assertFalse(result.success)
        assertEquals(ApplyFailure.INVALID_CHANGE, result.failure)
        assertTrue(result.blocks.isEmpty())
    }

    @Test
    fun `H reading block is untouched even when only some changes are applied`() {
        val blocks = conflictBlocks()
        val proposal = proposal(blocks)
        val printChange = proposal.changes.single { it.oldBlockId == "print-old" }

        val result = apply(proposal, setOf(printChange.id), blocks)

        assertTrue(result.success, result.message)
        val reading = result.blocks.single { it.id == "reading" }
        assertEquals(blocks.single { it.id == "reading" }, reading)
        assertEquals(demoAt(19, 0), reading.start)
        assertEquals(demoAt(19, 30), reading.end)
        assertNotNull(result.blocks.singleOrNull { it.id == "meeting" })
    }
}
