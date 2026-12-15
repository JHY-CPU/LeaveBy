package com.aidaily.app.data

import androidx.room.withTransaction
import com.aidaily.core.database.AdjustmentEntity
import com.aidaily.core.database.BlockEntity
import com.aidaily.core.database.CandidateEntity
import com.aidaily.core.database.DailyDatabase
import com.aidaily.core.database.DraftEntity
import com.aidaily.core.database.EventEntity
import com.aidaily.core.database.FollowUpEntity
import com.aidaily.core.database.ReminderEntity
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.CandidateAction
import com.aidaily.core.model.CandidateSelection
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
import com.aidaily.core.model.SourceKind
import com.aidaily.core.model.TaskEventKind
import com.aidaily.core.model.TaskStatus
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 2026-12-10 周四的演示数据。所有记录带 isDemo=1，界面上会明确标注“演示数据”。
 * 说明：消息、日程、用时均为设计稿中的演示输入，不代表真实用户数据。
 */
object DemoSeeder {
    const val DRAFT_CAMERA = "draft-camera-demo"
    const val CAND_CAMERA = "cand-camera-demo"
    const val CAND_LEADER = "cand-leader-demo"
    const val TASK_CAMERA = "task-camera-demo"
    const val TASK_REIMBURSE = "task-reimburse-demo"
    const val TASK_PICKUP = "task-pickup-demo"
    const val TASK_PRINT = "task-print-demo"
    const val TASK_DONE = "task-done-demo"
    const val FOLLOW_UP_INVOICE = "fu-invoice-demo"
    const val REMINDER_FOLLOW_UP = "rem-followup-demo-1100"

    const val BLOCK_COURSE_1 = "seed-course-1"
    const val BLOCK_COURSE_2 = "seed-course-2"
    const val BLOCK_LUNCH = "seed-lunch"
    const val BLOCK_CLASS = "seed-class-1400"
    const val BLOCK_READING = "seed-reading-1900"

    val DEMO_DATE: LocalDate = LocalDate.of(2026, 12, 10)

    private fun dt(day: Int, hour: Int, minute: Int = 0): LocalDateTime =
        LocalDateTime.of(2026, 12, day, hour, minute)

    suspend fun seed(database: DailyDatabase) {
        val dao = database.dailyDao()
        database.withTransaction {
            // 清理旧的演示数据（不动真实使用数据）
            dao.clearDemoAdjustments()
            dao.clearDemoEvents()
            dao.clearDemoReminders()
            dao.clearDemoBlocks()
            dao.clearDemoFollowUps()
            dao.clearDemoCandidates()
            dao.clearDemoDrafts()
            dao.clearDemoTasks()

            val receivedAt = dt(10, 8, 10)
            val sentAt = dt(9, 20, 40)
            val lines = listOf(
                DraftLine(0, "器材室通知：明天 18:00 前归还相机。", true),
                DraftLine(1, "B203 窗口 16:00–17:00，记得带电池和借用单。", true),
                DraftLine(2, "另外，请各组长周五前把纸质版交到 B203。", true),
            )
            val rawText = lines.joinToString("\n") { it.text }
            dao.upsertDraft(
                DraftEntity(
                    id = DRAFT_CAMERA,
                    title = "器材归还通知",
                    sourceKind = SourceKind.DEMO,
                    sourceLabel = "器材群",
                    rawText = rawText,
                    receivedAt = receivedAt,
                    timezone = "Asia/Shanghai",
                    sourceSentAt = sentAt,
                    lines = lines,
                    attachmentPath = null,
                    imageKept = false,
                    status = DraftStatus.NEEDS_REVIEW,
                    extractionState = ExtractionState.AI_READY,
                    isDemo = true,
                    createdAt = receivedAt,
                    updatedAt = receivedAt,
                ),
            )
            val cameraEvidence = listOf(
                Evidence(EvidenceField.TITLE, "归还相机", 0),
                Evidence(EvidenceField.DEADLINE, "明天 18:00 前", 0),
                Evidence(EvidenceField.WINDOW, "B203 窗口 16:00–17:00", 1),
                Evidence(EvidenceField.LOCATION, "B203", 1),
                Evidence(EvidenceField.MATERIALS, "记得带电池和借用单", 1),
            )
            val leaderEvidence = listOf(
                Evidence(EvidenceField.TITLE, "把纸质版交到 B203", 2),
                Evidence(EvidenceField.OWNER, "各组长", 2),
                Evidence(EvidenceField.DEADLINE, "周五前", 2),
                Evidence(EvidenceField.LOCATION, "B203", 2),
            )
            dao.upsertCandidates(
                listOf(
                    CandidateEntity(
                        id = CAND_CAMERA,
                        draftId = DRAFT_CAMERA,
                        title = "归还相机",
                        owner = "我",
                        deadline = dt(10, 18, 0),
                        deadlineText = "明天 18:00 前",
                        deadlinePrecision = DeadlinePrecision.DATE_TIME,
                        windowStart = dt(10, 16, 0),
                        windowEnd = dt(10, 17, 0),
                        location = "B203",
                        materials = listOf(
                            Material("电池", ready = true, fromSource = true),
                            Material("借用单", ready = true, fromSource = true),
                        ),
                        walkMinutes = 10,
                        queueMinutes = 5,
                        handlingMinutes = 10,
                        evidence = cameraEvidence,
                        needsConfirmation = emptyList(),
                        selection = CandidateSelection.MINE,
                        taskId = null,
                        action = CandidateAction.CREATE,
                        targetTaskId = null,
                        notes = null,
                        isDemo = true,
                        createdAt = receivedAt,
                        updatedAt = receivedAt,
                    ),
                    CandidateEntity(
                        id = CAND_LEADER,
                        draftId = DRAFT_CAMERA,
                        title = "交纸质版",
                        owner = "组长",
                        deadline = dt(11, 23, 59),
                        deadlineText = "周五前",
                        deadlinePrecision = DeadlinePrecision.DATE,
                        windowStart = null,
                        windowEnd = null,
                        location = "B203",
                        materials = emptyList(),
                        walkMinutes = null,
                        queueMinutes = 0,
                        handlingMinutes = null,
                        evidence = leaderEvidence,
                        needsConfirmation = emptyList(),
                        selection = CandidateSelection.LATER,
                        taskId = null,
                        action = CandidateAction.CREATE,
                        targetTaskId = null,
                        notes = "这一项是组长的任务，普通组员可先放着或丢弃。",
                        isDemo = true,
                        createdAt = receivedAt,
                        updatedAt = receivedAt,
                    ),
                ),
            )

            // 等待发票的报销：跟进与提交分开记账。
            dao.upsertTask(
                com.aidaily.core.database.TaskEntity(
                    id = TASK_REIMBURSE,
                    title = "交报销单",
                    detail = "实习报销：发票还在同事小周手上。收到发票后，提交只需预留 10 分钟。",
                    owner = "我",
                    sourceDraftId = null,
                    sourceLabel = "实习单位群",
                    sourceKind = SourceKind.DEMO,
                    sourceSentAt = dt(9, 18, 0),
                    sourceText = "周五 15:00 前交报销单，发票还没到，先找小周要。",
                    evidence = listOf(
                        Evidence(EvidenceField.TITLE, "交报销单", null),
                        Evidence(EvidenceField.DEADLINE, "周五 15:00 前", null),
                        Evidence(EvidenceField.MATERIALS, "发票", null),
                    ),
                    sourceExcerptRedacted = false,
                    deadline = dt(11, 15, 0),
                    deadlinePrecision = DeadlinePrecision.DATE_TIME,
                    timezone = "Asia/Shanghai",
                    windowStart = null,
                    windowEnd = null,
                    location = "线上提交",
                    materials = listOf(
                        Material("报销单", ready = true, fromSource = true),
                        Material("小周的发票", ready = false, fromSource = true),
                    ),
                    walkMinutes = 0,
                    queueMinutes = 0,
                    handlingMinutes = 10,
                    nextAction = "问发票进度",
                    status = TaskStatus.WAITING,
                    createdAt = dt(9, 18, 0),
                    updatedAt = dt(9, 18, 10),
                    completedAt = null,
                    version = 1,
                    isDemo = true,
                ),
            )
            dao.upsertFollowUp(
                FollowUpEntity(
                    id = FOLLOW_UP_INVOICE,
                    taskId = TASK_REIMBURSE,
                    waitingFor = "同事小周的发票",
                    nextContactAt = dt(10, 11, 0),
                    lastContactedAt = null,
                    note = "发票到手后再为提交留 10 分钟；问过进度和交完报销分别记录。",
                    active = true,
                    lastResult = FollowUpResult.PENDING,
                    createdAt = dt(9, 18, 10),
                    updatedAt = dt(9, 18, 10),
                    isDemo = true,
                ),
            )
            dao.upsertReminder(
                ReminderEntity(
                    id = REMINDER_FOLLOW_UP,
                    taskId = TASK_REIMBURSE,
                    type = ReminderType.FOLLOW_UP,
                    triggerAt = dt(10, 11, 0),
                    title = "问一下发票进度",
                    body = "小周的发票还没到。发条消息问一下，不用把这件事一直记在脑子里。",
                    status = ReminderStatus.PENDING_REGISTER,
                    operationId = "demo-seed",
                    createdAt = receivedAt,
                    updatedAt = receivedAt,
                    isDemo = true,
                ),
            )

            // 取件：日期只有“周五前”，营业时间和办理用时未核实，先留待补。
            dao.upsertTask(
                com.aidaily.core.database.TaskEntity(
                    id = TASK_PICKUP,
                    title = "取快递",
                    detail = "周五前取件，但不知道驿站周五是否还能领、几点关门。先核实，再算最晚什么时候去。",
                    owner = "我",
                    sourceDraftId = null,
                    sourceLabel = "菜鸟驿站",
                    sourceKind = SourceKind.DEMO,
                    sourceSentAt = dt(9, 19, 20),
                    sourceText = "您的包裹已到菜鸟驿站，请周五前取件。取件码 8-2-2048。",
                    evidence = listOf(
                        Evidence(EvidenceField.TITLE, "取件", null),
                        Evidence(EvidenceField.DEADLINE, "周五前", null),
                        Evidence(EvidenceField.LOCATION, "菜鸟驿站", null),
                    ),
                    sourceExcerptRedacted = false,
                    deadline = dt(11, 23, 59),
                    deadlinePrecision = DeadlinePrecision.DATE,
                    timezone = "Asia/Shanghai",
                    windowStart = null,
                    windowEnd = null,
                    location = "菜鸟驿站",
                    materials = listOf(
                        Material("取件码", ready = true, privateNote = "8-2-2048", fromSource = true),
                    ),
                    walkMinutes = 8,
                    queueMinutes = 2,
                    handlingMinutes = null,
                    nextAction = "核实营业时间与办理用时",
                    status = TaskStatus.TODO,
                    createdAt = dt(9, 19, 20),
                    updatedAt = dt(9, 19, 20),
                    completedAt = null,
                    version = 1,
                    isDemo = true,
                ),
            )

            // 可选事项：留给“节奏”和待安排区域演示。
            dao.upsertTask(
                com.aidaily.core.database.TaskEntity(
                    id = TASK_PRINT,
                    title = "打印实验报告",
                    detail = "图书馆一层打印店，下节课前顺路去。不是硬截止，可在轻松节奏里先放一放。",
                    owner = "我",
                    sourceDraftId = null,
                    sourceLabel = "自己记的",
                    sourceKind = SourceKind.DEMO,
                    sourceSentAt = null,
                    sourceText = "周五前打印实验报告。",
                    evidence = listOf(
                        Evidence(EvidenceField.TITLE, "打印实验报告", null),
                        Evidence(EvidenceField.DEADLINE, "周五前", null),
                    ),
                    sourceExcerptRedacted = false,
                    deadline = dt(11, 23, 59),
                    deadlinePrecision = DeadlinePrecision.DATE,
                    timezone = "Asia/Shanghai",
                    windowStart = null,
                    windowEnd = null,
                    location = "图书馆打印店",
                    materials = listOf(Material("实验报告电子版", ready = true, fromSource = true)),
                    walkMinutes = 5,
                    queueMinutes = 3,
                    handlingMinutes = 10,
                    nextAction = "顺路去打印",
                    status = TaskStatus.TODO,
                    createdAt = dt(9, 21, 0),
                    updatedAt = dt(9, 21, 0),
                    completedAt = null,
                    version = 1,
                    isDemo = true,
                ),
            )

            // 已完成事项，供历史与搜索状态展示。
            dao.upsertTask(
                com.aidaily.core.database.TaskEntity(
                    id = TASK_DONE,
                    title = "交实验报告",
                    detail = "已经提交到教学平台。",
                    owner = "我",
                    sourceDraftId = null,
                    sourceLabel = "课程通知",
                    sourceKind = SourceKind.DEMO,
                    sourceSentAt = null,
                    sourceText = "周三 22:00 前提交实验报告。",
                    evidence = listOf(Evidence(EvidenceField.TITLE, "提交实验报告", null)),
                    sourceExcerptRedacted = false,
                    deadline = dt(9, 22, 0),
                    deadlinePrecision = DeadlinePrecision.DATE_TIME,
                    timezone = "Asia/Shanghai",
                    windowStart = null,
                    windowEnd = null,
                    location = "线上提交",
                    materials = listOf(Material("实验报告", ready = true, fromSource = true)),
                    walkMinutes = 0,
                    queueMinutes = 0,
                    handlingMinutes = 5,
                    nextAction = null,
                    status = TaskStatus.DONE,
                    createdAt = dt(9, 16, 0),
                    updatedAt = dt(9, 20, 30),
                    completedAt = dt(9, 20, 30),
                    version = 2,
                    isDemo = true,
                ),
            )

            // 固定的课程、午饭与已锁定的阅读，均不可被排程器挪动。
            dao.upsertBlocks(
                listOf(
                    seedBlock(BLOCK_COURSE_1, 8, 30, 9, 50, BlockKind.COURSE, "软件工程", locked = true),
                    seedBlock(BLOCK_COURSE_2, 10, 10, 11, 50, BlockKind.COURSE, "数据库原理", locked = true),
                    seedBlock(BLOCK_LUNCH, 12, 0, 12, 45, BlockKind.REST, "午饭 · 留给自己", locked = true),
                    seedBlock(BLOCK_CLASS, 14, 0, 16, 0, BlockKind.COURSE, "软件工程实验", locked = true),
                    seedBlock(BLOCK_READING, 19, 0, 19, 30, BlockKind.REST, "阅读 · 已锁定", locked = true),
                ),
            )

            dao.insertEvents(
                listOf(
                    seedEvent("evt-reimburse-1", TASK_REIMBURSE, dt(9, 18, 5), TaskEventKind.CONFIRMED, "记下报销单", "周五 15:00 截止；发票还在小周手上，先标为等回复。"),
                    seedEvent("evt-pickup-1", TASK_PICKUP, dt(9, 19, 20), TaskEventKind.CONFIRMED, "记下取件通知", "保留原句与取件码；营业时间和办理用时尚未核实。"),
                    seedEvent("evt-done-1", TASK_DONE, dt(9, 20, 30), TaskEventKind.COMPLETED, "已提交实验报告", "周三 20:30 完成。"),
                ),
            )

            dao.upsertMeta(com.aidaily.core.database.ScheduleMetaEntity(id = 0, version = 0))
        }
    }

    private fun seedBlock(
        id: String,
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int,
        kind: BlockKind,
        title: String,
        locked: Boolean,
    ): BlockEntity {
        val start = DEMO_DATE.atTime(startHour, startMinute)
        val end = DEMO_DATE.atTime(endHour, endMinute)
        return BlockEntity(
            id = id,
            date = DEMO_DATE,
            start = start,
            end = end,
            kind = kind,
            title = title,
            taskId = null,
            locked = locked,
            origin = BlockOrigin.DEMO_SEED,
            note = "演示数据",
            isDemo = true,
            createdAt = dt(9, 22, 0),
            updatedAt = dt(9, 22, 0),
            version = 1,
        )
    }

    private fun seedEvent(
        id: String,
        taskId: String,
        at: LocalDateTime,
        kind: TaskEventKind,
        title: String,
        detail: String,
    ): EventEntity = EventEntity(
        id = id,
        taskId = taskId,
        occurredAt = at,
        kind = kind,
        title = title,
        detail = detail,
        isDemo = true,
    )
}
