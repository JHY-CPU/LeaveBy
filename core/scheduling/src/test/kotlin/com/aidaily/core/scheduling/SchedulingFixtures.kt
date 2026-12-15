package com.aidaily.core.scheduling

import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Material
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 所有单测共用的固定时钟与演示数据。日期固定为 2026-12-10（周四，Asia/Shanghai 本地时间），
 * 全程不调用系统时钟。
 */
internal val DEMO_DATE: LocalDate = LocalDate.of(2026, 12, 10)
internal val NEXT_DAY: LocalDate = DEMO_DATE.plusDays(1)

internal fun demoAt(hour: Int, minute: Int = 0): LocalDateTime =
    LocalDateTime.of(DEMO_DATE, LocalTime.of(hour, minute))

internal fun demoAt(date: LocalDate, hour: Int, minute: Int = 0): LocalDateTime =
    LocalDateTime.of(date, LocalTime.of(hour, minute))

private val FIXED_CREATED_AT: LocalDateTime = demoAt(date = LocalDate.of(2026, 12, 9), hour = 8, minute = 0)

internal fun demoTask(
    id: String,
    title: String,
    deadline: LocalDateTime? = demoAt(18, 0),
    deadlinePrecision: DeadlinePrecision = DeadlinePrecision.DATE_TIME,
    windowStart: LocalDateTime? = null,
    windowEnd: LocalDateTime? = null,
    location: String? = "B203",
    walkMinutes: Int? = 10,
    queueMinutes: Int = 5,
    handlingMinutes: Int? = 10,
    materials: List<Material> = emptyList(),
    status: TaskStatus = TaskStatus.TODO,
): Task = Task(
    id = id,
    title = title,
    deadline = deadline,
    deadlinePrecision = deadlinePrecision,
    windowStart = windowStart,
    windowEnd = windowEnd,
    location = location,
    materials = materials,
    walkMinutes = walkMinutes,
    queueMinutes = queueMinutes,
    handlingMinutes = handlingMinutes,
    status = status,
    createdAt = FIXED_CREATED_AT,
    updatedAt = FIXED_CREATED_AT,
)

/** 主场景“还相机”：B203 窗口 16:00–17:00，截止 18:00，步行 10 + 排队 5 + 办理 10 = 25 分钟。 */
internal fun cameraTask(
    id: String = "camera",
    title: String = "还相机",
    deadline: LocalDateTime? = demoAt(18, 0),
    deadlinePrecision: DeadlinePrecision = DeadlinePrecision.DATE_TIME,
    windowStart: LocalDateTime? = demoAt(16, 0),
    windowEnd: LocalDateTime? = demoAt(17, 0),
    location: String? = "B203",
    walkMinutes: Int? = 10,
    queueMinutes: Int = 5,
    handlingMinutes: Int? = 10,
    materials: List<Material> = listOf(Material("电池"), Material("借用单")),
    status: TaskStatus = TaskStatus.TODO,
): Task = demoTask(
    id = id,
    title = title,
    deadline = deadline,
    deadlinePrecision = deadlinePrecision,
    windowStart = windowStart,
    windowEnd = windowEnd,
    location = location,
    walkMinutes = walkMinutes,
    queueMinutes = queueMinutes,
    handlingMinutes = handlingMinutes,
    materials = materials,
    status = status,
)

/** 可移动的非冲突任务：无窗口、18:00 截止，步行 5 + 排队 5 + 办理 10 = 20 分钟。 */
internal fun printTask(): Task = demoTask(
    id = "print",
    title = "打印实验报告",
    deadline = demoAt(18, 0),
    location = "打印店",
    walkMinutes = 5,
    queueMinutes = 5,
    handlingMinutes = 10,
    materials = emptyList(),
)

/** 另一个可移动的非冲突任务：无窗口、18:00 截止，步行 5 + 办理 5 = 10 分钟。 */
internal fun pickupTask(): Task = demoTask(
    id = "pickup",
    title = "取快递",
    deadline = demoAt(18, 0),
    location = "菜鸟驿站",
    walkMinutes = 5,
    queueMinutes = 0,
    handlingMinutes = 5,
    materials = emptyList(),
)

/** 已锁定的阅读任务（19:00–19:30 的 TASK 块属于它，但锁定后任何自动方案都不得移动）。 */
internal fun readingTask(): Task = demoTask(
    id = "reading",
    title = "阅读",
    deadline = demoAt(21, 0),
    location = "图书馆",
    walkMinutes = 5,
    queueMinutes = 0,
    handlingMinutes = 25,
    materials = emptyList(),
)

internal fun demoBlock(
    id: String,
    title: String,
    start: LocalDateTime,
    end: LocalDateTime,
    kind: BlockKind,
    taskId: String? = null,
    locked: Boolean = false,
    origin: BlockOrigin = if (kind == BlockKind.TASK) BlockOrigin.PLAN else BlockOrigin.USER,
    isDemo: Boolean = false,
    note: String = "",
    version: Int = 1,
    date: LocalDate = start.toLocalDate(),
): ScheduleBlock = ScheduleBlock(
    id = id,
    date = date,
    start = start,
    end = end,
    kind = kind,
    title = title,
    taskId = taskId,
    locked = locked,
    origin = origin,
    note = note,
    isDemo = isDemo,
    createdAt = FIXED_CREATED_AT,
    updatedAt = FIXED_CREATED_AT,
    version = version,
)

internal fun lunchBlock(): ScheduleBlock = demoBlock(
    id = "lunch",
    title = "午饭",
    start = demoAt(12, 0),
    end = demoAt(12, 45),
    kind = BlockKind.REST,
    locked = true,
)

internal fun courseBlock(): ScheduleBlock = demoBlock(
    id = "course",
    title = "信号与系统",
    start = demoAt(14, 0),
    end = demoAt(16, 0),
    kind = BlockKind.COURSE,
    locked = true,
)

internal fun readingBlock(): ScheduleBlock = demoBlock(
    id = "reading",
    title = "阅读",
    start = demoAt(19, 0),
    end = demoAt(19, 30),
    kind = BlockKind.TASK,
    taskId = "reading",
    locked = true,
)

/** 主场景的固定背景：午饭、14:00–16:00 的课、19:00–19:30 已锁定的阅读。 */
internal fun baselineBlocks(): List<ScheduleBlock> = listOf(lunchBlock(), courseBlock(), readingBlock())

internal fun cameraOldBlock(
    start: LocalDateTime = demoAt(16, 0),
    end: LocalDateTime = demoAt(16, 25),
    id: String = "camera-old",
    locked: Boolean = false,
    version: Int = 1,
    isDemo: Boolean = false,
    note: String = "",
    origin: BlockOrigin = BlockOrigin.PLAN,
): ScheduleBlock = demoBlock(
    id = id,
    title = "还相机",
    start = start,
    end = end,
    kind = BlockKind.TASK,
    taskId = "camera",
    locked = locked,
    origin = origin,
    isDemo = isDemo,
    note = note,
    version = version,
)

internal fun meetingBlock(
    start: LocalDateTime = demoAt(16, 0),
    end: LocalDateTime = demoAt(16, 30),
    id: String = "meeting",
    title: String = "临时会议",
    locked: Boolean = true,
): ScheduleBlock = demoBlock(
    id = id,
    title = title,
    start = start,
    end = end,
    kind = BlockKind.MEETING,
    locked = locked,
)

internal fun printOldBlock(
    start: LocalDateTime = demoAt(16, 25),
    end: LocalDateTime = demoAt(16, 45),
    id: String = "print-old",
    version: Int = 2,
    isDemo: Boolean = false,
): ScheduleBlock = demoBlock(
    id = id,
    title = "打印实验报告",
    start = start,
    end = end,
    kind = BlockKind.TASK,
    taskId = "print",
    origin = BlockOrigin.PLAN,
    version = version,
    isDemo = isDemo,
)

internal fun pickupOldBlock(
    start: LocalDateTime = demoAt(13, 30),
    end: LocalDateTime = demoAt(13, 40),
    id: String = "pickup-old",
): ScheduleBlock = demoBlock(
    id = id,
    title = "取快递",
    start = start,
    end = end,
    kind = BlockKind.TASK,
    taskId = "pickup",
    origin = BlockOrigin.PLAN,
)

/** 断言原因句时避免整句精确匹配带来的脆性：返回是否存在包含该片段的 reason。 */
internal fun TaskScheduleProposal.hasReason(fragment: String): Boolean =
    reasons.any { it.contains(fragment) }
