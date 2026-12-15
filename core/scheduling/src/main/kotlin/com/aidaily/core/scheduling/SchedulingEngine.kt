package com.aidaily.core.scheduling

import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * 纯 Kotlin 的本地排程实现。所有时间都由调用方传入，不读取系统时钟、不访问网络。
 *
 * 时间区间一律按左闭右开理解：`[start, end)`。一个块在 `end` 时刻已经结束，因此下一段
 * 可以从该时刻开始；恰好在关闭时刻办完（`finish == effectiveClose`）是可行的，但余量为 0。
 *
 * [SchedulingEngine] 只是对这里的薄委托，便于契约文件保持不变。
 */
object SchedulingEngineCore {

    // ------------------------------------------------------------------------------------------
    // planTask
    // ------------------------------------------------------------------------------------------

    fun planTask(
        task: Task,
        date: LocalDate,
        now: LocalDateTime,
        blocks: List<ScheduleBlock>,
    ): TaskScheduleProposal {
        val missing = missingInfoFor(task)
        if (missing.isNotEmpty()) return needsInfoProposal(task, date, missing)
        val timing = timingFor(task, date)
            ?: return needsInfoProposal(task, date, missingInfoFor(task))
        val evaluation = evaluate(task, date, now, blocks, timing, emptyList())
        return buildTaskProposal(task, date, now, timing, evaluation)
    }

    // ------------------------------------------------------------------------------------------
    // replan
    // ------------------------------------------------------------------------------------------

    fun replan(request: ReplanRequest): ReplanProposal {
        val date = request.date
        val now = request.now
        val tasksById = request.tasks.associateBy { it.id }
        val blocksOnDate = request.blocks.filter { it.date == date }
        val fixedBlocks = blocksOnDate.filter { it.kind != BlockKind.TASK }

        // 直接冲突 = 未锁定、仍属于 TODO 任务的已确认 TASK 块，且与当天的固定块相交。
        // 固定块指所有非 TASK 块（COURSE / MEETING / REST）。其余 TASK 块（包括未锁定的）
        // 在主方案里一律冻结，只作为占用参与排程。
        val directConflicts = blocksOnDate
            .filter { it.kind == BlockKind.TASK && !it.locked }
            .filter { block ->
                val task = block.taskId?.let { tasksById[it] }
                task != null &&
                    task.status == TaskStatus.TODO &&
                    fixedBlocks.any { overlaps(block.start, block.end, it.start, it.end) }
            }
            .sortedWith(compareBy<ScheduleBlock> { it.start }.thenBy { it.end }.thenBy { it.id })

        if (directConflicts.isEmpty()) {
            return ReplanProposal(
                baseVersion = request.baseVersion,
                date = date,
                notes = listOf("当前安排没有冲突"),
            )
        }

        val main = attemptMoves(
            order = directConflicts,
            allBlocks = request.blocks,
            fixedBlocksOnDate = fixedBlocks,
            tasksById = tasksById,
            date = date,
            now = now,
            scopeNoteFor = { null },
        )

        val notes = mutableListOf<String>()
        notes += main.notes
        val unresolved = main.unresolvedTaskIds.toMutableList()
        var alternative: ReplanAlternative? = null

        if (unresolved.isEmpty()) {
            notes += "只需调整 ${main.changes.size} 项与固定安排冲突的安排，其余安排保持原位。"
        } else {
            notes += "主方案仍有 ${unresolved.size} 项冲突任务无法排入。"
            alternative = buildBroaderAlternative(
                directConflicts = directConflicts,
                allBlocks = request.blocks,
                fixedBlocksOnDate = fixedBlocks,
                date = date,
                now = now,
                tasksById = tasksById,
            )
            if (alternative != null) {
                notes += "另见备选方案：${alternative.title}。备选方案不会自动采用，需本人确认。"
            }
        }

        return ReplanProposal(
            baseVersion = request.baseVersion,
            date = date,
            changes = main.changes,
            unresolvedTaskIds = unresolved,
            broaderAlternative = alternative,
            notes = notes,
        )
    }

    /**
     * 按给定顺序逐个尝试移动 [order] 中的 TASK 块；其余块（固定块 + 其他 TASK 块）全部保持原位。
     *
     * 每个新时段都走与 planTask 相同的评估逻辑；已放入的新块和同一任务的其他冻结块会作为
     * 额外占用传入，避免新块互相重叠，也避免与同一任务的其他块重叠。
     */
    private fun attemptMoves(
        order: List<ScheduleBlock>,
        allBlocks: List<ScheduleBlock>,
        fixedBlocksOnDate: List<ScheduleBlock>,
        tasksById: Map<String, Task>,
        date: LocalDate,
        now: LocalDateTime,
        scopeNoteFor: (ScheduleBlock) -> String?,
    ): MoveAttempt {
        val movedIds = order.mapTo(HashSet()) { it.id }
        val baseWorking = allBlocks.filterNot { it.id in movedIds }
        val placedBlocks = mutableListOf<ScheduleBlock>()
        val placedRanges = mutableListOf<TimeRange>()
        val changes = mutableListOf<ScheduleChange>()
        val unresolved = LinkedHashSet<String>()
        val notes = mutableListOf<String>()

        for (block in order) {
            val task = block.taskId?.let { tasksById[it] }
            if (task == null) {
                block.taskId?.let { unresolved += it }
                notes += "安排「${block.title}」找不到对应任务，无法移动。"
                continue
            }
            val missing = missingInfoFor(task)
            if (missing.isNotEmpty()) {
                unresolved += task.id
                notes += "「${task.title}」缺少${missing.joinToString("、")}，无法重排。"
                continue
            }
            val timing = timingFor(task, date)
            if (timing == null) {
                unresolved += task.id
                notes += "「${task.title}」缺少必要的用时信息，无法重排。"
                continue
            }

            // planTask 会忽略“自己的 TASK 块”。这里把仍在原位的同任务块，以及本轮已经放下的
            // 新块显式作为额外占用，避免同一任务有多个块时把它们叠在一起。
            val ownFrozenRanges = baseWorking
                .filter {
                    it.date == date && it.kind == BlockKind.TASK && it.taskId == task.id &&
                        it.start.isBefore(it.end)
                }
                .map { TimeRange(it.start, it.end) }
            val extraBusy = placedRanges + ownFrozenRanges
            val workingBlocks = baseWorking + placedBlocks
            val evaluation = evaluate(task, date, now, workingBlocks, timing, extraBusy)
            val proposal = buildTaskProposal(task, date, now, timing, evaluation)

            val newStart = proposal.suggestedStart
            val newEnd = proposal.suggestedEnd
            if (proposal.status == ScheduleStatus.READY && newStart != null && newEnd != null) {
                val margin = proposal.remainingMarginMinutes ?: 0
                changes += ScheduleChange(
                    id = "replan-${task.id}-${block.id}",
                    taskId = task.id,
                    taskTitle = task.title,
                    oldBlockId = block.id,
                    oldStart = block.start,
                    oldEnd = block.end,
                    newStart = newStart,
                    newEnd = newEnd,
                    reason = moveReason(
                        oldBlock = block,
                        newStart = newStart,
                        newEnd = newEnd,
                        margin = margin,
                        close = timing.close,
                        fixedBlocks = fixedBlocksOnDate,
                        scopeNote = scopeNoteFor(block),
                    ),
                    remainingMarginMinutes = proposal.remainingMarginMinutes,
                    isBroaderScope = false,
                )
                placedBlocks += block.copy(
                    start = newStart,
                    end = newEnd,
                    title = task.title,
                    updatedAt = now,
                    version = block.version + 1,
                    origin = BlockOrigin.REPLAN,
                )
                placedRanges += TimeRange(newStart, newEnd)
            } else {
                unresolved += task.id
                val reason = proposal.reasons.firstOrNull() ?: "当前没有可行时段。"
                notes += "主方案无法排入「${task.title}」：$reason"
            }
        }

        return MoveAttempt(
            changes = changes,
            unresolvedTaskIds = unresolved.toList(),
            notes = notes,
        )
    }

    /**
     * 主方案无解时，尝试“再多移动一个未锁定、非直接冲突的任务块”。
     * 只有主冲突任务与这个额外任务都能排入、且其余块保持原位的候选才算成功。
     */
    private fun buildBroaderAlternative(
        directConflicts: List<ScheduleBlock>,
        allBlocks: List<ScheduleBlock>,
        fixedBlocksOnDate: List<ScheduleBlock>,
        date: LocalDate,
        now: LocalDateTime,
        tasksById: Map<String, Task>,
    ): ReplanAlternative? {
        val directIds = directConflicts.mapTo(HashSet()) { it.id }
        val directTaskIds = directConflicts.mapNotNull { it.taskId }.toHashSet()

        val candidates = allBlocks
            .filter { it.date == date && it.kind == BlockKind.TASK && !it.locked && it.id !in directIds }
            .filter { it.taskId != null && it.taskId !in directTaskIds }
            .filter { block ->
                val task = tasksById[block.taskId]
                task != null && task.status == TaskStatus.TODO && missingInfoFor(task).isEmpty()
            }
            .sortedWith(compareBy<ScheduleBlock> { it.start }.thenBy { it.end }.thenBy { it.id })

        var best: AltCandidate? = null
        for (extra in candidates) {
            val extraTask = tasksById[extra.taskId] ?: continue
            val order = directConflicts + extra
            val attempt = attemptMoves(
                order = order,
                allBlocks = allBlocks,
                fixedBlocksOnDate = fixedBlocksOnDate,
                tasksById = tasksById,
                date = date,
                now = now,
                scopeNoteFor = { block ->
                    if (block.id == extra.id) {
                        "为让主方案中的冲突任务排入，额外移动原时段 ${rangeText(extra.start, extra.end)} 的「${extraTask.title}」"
                    } else {
                        null
                    }
                },
            )
            if (attempt.unresolvedTaskIds.isNotEmpty()) continue
            if (attempt.changes.size != order.size) continue

            val scopedChanges = attempt.changes.map { change ->
                change.copy(isBroaderScope = change.oldBlockId == extra.id)
            }
            val extraChange = scopedChanges.firstOrNull { it.oldBlockId == extra.id } ?: continue
            val extraNewStart = extraChange.newStart ?: continue
            val totalShift = scopedChanges.sumOf { change ->
                val oldStart = change.oldStart ?: return@sumOf 0L
                val newStart = change.newStart ?: return@sumOf 0L
                abs(Duration.between(oldStart, newStart).toMinutes())
            }
            val candidate = AltCandidate(
                title = "若也移动「${extraTask.title}」",
                changes = scopedChanges,
                totalShiftMinutes = totalShift,
                extraNewStart = extraNewStart,
                extraBlockId = extra.id,
                extraTitle = extraTask.title,
            )
            if (best == null || compareAltCandidates(candidate, best) < 0) best = candidate
        }

        val chosen = best ?: return null
        return ReplanAlternative(
            title = chosen.title,
            changes = chosen.changes,
            notes = listOf(
                "在移动冲突任务的基础上再移动「${chosen.extraTitle}」，冲突任务与被移任务都能排入；其余安排保持原位。",
            ),
        )
    }

    private fun compareAltCandidates(a: AltCandidate, b: AltCandidate): Int {
        var result = a.totalShiftMinutes.compareTo(b.totalShiftMinutes)
        if (result != 0) return result
        result = a.extraNewStart.compareTo(b.extraNewStart)
        if (result != 0) return result
        return a.extraBlockId.compareTo(b.extraBlockId)
    }

    // ------------------------------------------------------------------------------------------
    // applySelection
    // ------------------------------------------------------------------------------------------

    fun applySelection(request: ApplySelectionRequest): ApplySelectionResult {
        val proposal = request.proposal
        if (request.currentVersion != proposal.baseVersion) {
            return applyFailure(ApplyFailure.VERSION_CONFLICT, "安排刚有变化，重新看一下")
        }
        if (request.selectedChangeIds.isEmpty()) {
            return applyFailure(ApplyFailure.NOTHING_SELECTED, "请至少选择一项调整。")
        }

        val changesById = LinkedHashMap<String, ScheduleChange>()
        for (change in proposal.changes) {
            if (changesById.put(change.id, change) != null) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "调整建议中存在重复的标识，请重新预览。")
            }
        }
        if (request.selectedChangeIds.any { it !in changesById }) {
            return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整已失效，请重新预览。")
        }
        val selected = proposal.changes.filter { it.id in request.selectedChangeIds }

        val tasksById = request.tasks.associateBy { it.id }
        val currentById = request.currentBlocks.associateBy { it.id }

        // 第一遍：结构 / 任务存在性 / 旧块存在且未变。只有勾选的变更参与校验。
        val moves = mutableListOf<MovePlan>()
        val removals = mutableListOf<ScheduleBlock>()
        val creations = mutableListOf<CreatePlan>()

        for (change in selected) {
            val oldBlockId = change.oldBlockId
            if (oldBlockId == null) {
                // 新建：没有旧块，也不应有旧时段。
                if (change.oldStart != null || change.oldEnd != null) {
                    return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新建项不应携带旧时段。请重新预览。")
                }
                val newStart = change.newStart
                val newEnd = change.newEnd
                if (newStart == null || newEnd == null) {
                    return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新建项缺少新的开始或结束时间。请重新预览。")
                }
                if (!newEnd.isAfter(newStart)) {
                    return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新时段必须满足结束晚于开始。请重新预览。")
                }
                val task = tasksById[change.taskId]
                    ?: return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：找不到对应的任务。请重新预览。")
                val date = newStart.toLocalDate()
                if (newEnd.isAfter(date.plusDays(1).atStartOfDay())) {
                    return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新时段不能跨到次日。请重新预览。")
                }
                creations += CreatePlan(change, task, newStart, newEnd, date)
                continue
            }

            // 移动或移除：旧块必须仍在，且起止与预览时完全一致。
            val oldStart = change.oldStart
            val oldEnd = change.oldEnd
            if (oldStart == null || oldEnd == null || !oldStart.isBefore(oldEnd)) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：缺少有效的原时段。请重新预览。")
            }
            val newStart = change.newStart
            val newEnd = change.newEnd
            val hasAnyNew = newStart != null || newEnd != null

            val oldBlock = currentById[oldBlockId]
                ?: return applyFailure(ApplyFailure.STALE_BLOCK, "原时段已发生变化，请重新生成调整建议。")
            if (oldBlock.start != oldStart || oldBlock.end != oldEnd) {
                return applyFailure(ApplyFailure.STALE_BLOCK, "原时段已发生变化，请重新生成调整建议。")
            }
            if (oldBlock.kind != BlockKind.TASK) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：只能调整已确认的任务时段。请重新预览。")
            }
            if (oldBlock.locked) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：锁定的安排不能移动。请重新预览。")
            }
            if (oldBlock.taskId != null && oldBlock.taskId != change.taskId) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：旧时段与任务不匹配。请重新预览。")
            }

            if (!hasAnyNew) {
                // 移除旧时段（例如完成/取消时的释放）。applySelection 的常规输入是移动，
                // 这里兼容 ScheduleChange 的 isRemove 语义，避免沉默地拒绝。
                removals += oldBlock
                continue
            }
            if (newStart == null || newEnd == null) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新时段不完整。请重新预览。")
            }
            if (!newEnd.isAfter(newStart)) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：新时段必须满足结束晚于开始。请重新预览。")
            }
            val task = tasksById[change.taskId]
                ?: return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：找不到对应的任务。请重新预览。")
            val date = oldBlock.date
            if (newStart.toLocalDate() != date || newEnd.isAfter(date.plusDays(1).atStartOfDay())) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：移动后的时段必须仍在 ${date} 当天内。请重新预览。")
            }
            moves += MovePlan(change, task, oldBlock, newStart, newEnd)
        }

        // 同一个旧块被多个勾选项引用，无法确定最终结果。
        val referencedOldIds = moves.map { it.oldBlock.id } + removals.map { it.id }
        if (referencedOldIds.size != referencedOldIds.toSet().size) {
            return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：多个调整指向同一旧时段。请重新预览。")
        }

        // 第二遍：按“最终勾选组合”校验每个新时段。
        // 初始工作块 = currentBlocks 去掉所有被勾选且会移动/移除的旧块；未勾选的块保持原位，
        // 即使它们仍与固定安排冲突也允许（视为留待用户处理）。
        val removedOldIds = referencedOldIds.toHashSet()
        val retained = request.currentBlocks.filterNot { it.id in removedOldIds }
        val newIntervals = mutableListOf<NewInterval>()
        for (plan in moves) {
            val timing = timingFor(plan.task, plan.oldBlock.date)
            if (timing == null || missingInfoFor(plan.task).isNotEmpty()) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：「${plan.task.title}」资料不完整，无法校验。请重新预览。")
            }
            val issue = validateNewInterval(plan.task, plan.start, plan.end, plan.oldBlock.date, request.now, timing)
            if (issue != null) return applyConflict(issue)
            newIntervals += NewInterval(plan.task, plan.start, plan.end, plan.oldBlock.date)
        }
        for (plan in creations) {
            val timing = timingFor(plan.task, plan.date)
            if (timing == null || missingInfoFor(plan.task).isNotEmpty()) {
                return applyFailure(ApplyFailure.INVALID_CHANGE, "所选调整无效：「${plan.task.title}」资料不完整，无法校验。请重新预览。")
            }
            val issue = validateNewInterval(plan.task, plan.start, plan.end, plan.date, request.now, timing)
            if (issue != null) return applyConflict(issue)
            newIntervals += NewInterval(plan.task, plan.start, plan.end, plan.date)
        }

        // 新时段不能与任何保留块重叠：固定的课程/会议/休息、未移动或未勾选的 TASK 块、
        // 以及本次新增的其他保留块。未勾选的旧块仍在 retained 中，因此也会挡住新时段。
        for (interval in newIntervals) {
            for (block in retained) {
                if (block.date != interval.date) continue
                if (overlaps(interval.start, interval.end, block.start, block.end)) {
                    return applyConflict(
                        "「${interval.task.title}」的新时段 ${rangeText(interval.start, interval.end)} 与 ${describeBlock(block)} 重叠",
                    )
                }
            }
        }
        for (i in newIntervals.indices) {
            for (j in i + 1 until newIntervals.size) {
                val a = newIntervals[i]
                val b = newIntervals[j]
                if (a.date == b.date && overlaps(a.start, a.end, b.start, b.end)) {
                    val from = if (a.start.isAfter(b.start)) a.start else b.start
                    val to = if (a.end.isBefore(b.end)) a.end else b.end
                    return applyConflict(
                        "「${a.task.title}」与「${b.task.title}」的新时段重叠（${rangeText(from, to)}）",
                    )
                }
            }
        }

        // 第三遍：通过后一次性生成完整的新块列表。保留旧 block id，仅移动选中的块。
        val now = request.now
        val moveByOldId = moves.associateBy { it.oldBlock.id }
        val removeIds = removals.mapTo(HashSet()) { it.id }
        val result = ArrayList<ScheduleBlock>(request.currentBlocks.size + creations.size)
        for (block in request.currentBlocks) {
            if (block.id in removeIds) continue
            val plan = moveByOldId[block.id]
            if (plan != null) {
                result += block.copy(
                    start = plan.start,
                    end = plan.end,
                    title = plan.task.title,
                    taskId = block.taskId ?: plan.change.taskId,
                    updatedAt = now,
                    version = block.version + 1,
                    origin = BlockOrigin.REPLAN,
                )
            } else {
                // 未选中的块和固定块原样保留（对象的其余字段都不动）。
                result += block
            }
        }

        val usedIds = result.mapTo(HashSet()) { it.id }
        for (plan in creations) {
            val preferred = plan.change.id.ifBlank { "block-${plan.task.id}-${plan.start}" }
            var id = preferred
            var suffix = 2
            while (id in usedIds) {
                id = "$preferred-$suffix"
                suffix += 1
            }
            usedIds += id
            result += ScheduleBlock(
                id = id,
                date = plan.date,
                start = plan.start,
                end = plan.end,
                kind = BlockKind.TASK,
                title = plan.task.title,
                taskId = plan.task.id,
                locked = false,
                origin = BlockOrigin.REPLAN,
                createdAt = now,
                updatedAt = now,
                version = 1,
            )
        }

        return ApplySelectionResult(
            success = true,
            blocks = result,
            message = "已采用 ${selected.size} 项调整。",
        )
    }

    /**
     * 校验一个待写入的连续区间是否仍满足该任务在 [date] 的要求。
     * 与 planTask 共用同一套时间语义：去程可早于开门，服务从 max(arrive, windowStart) 开始，
     * 排队与办理都必须结束在有效关闭时刻之前；`end == close` 有效。
     *
     * 返回 null 表示通过；否则返回中文原因片段（会被放进 NEW_CONFLICT 的 message）。
     * 允许区间为任务多留一点余量（end > finish），也允许按公式早到等待；但不允许
     * 早于 now、短于实际办完时刻、越过关闭时刻，或跨出当天。
     */
    private fun validateNewInterval(
        task: Task,
        start: LocalDateTime,
        end: LocalDateTime,
        date: LocalDate,
        now: LocalDateTime,
        timing: TaskTiming,
    ): String? {
        val who = "「${task.title}」"
        if (start.isBefore(now)) {
            return "$who 的新开始时间 ${start.hm()} 早于当前时间 ${now.hm()}"
        }
        if (!end.isAfter(start)) {
            return "$who 的新时段必须满足结束晚于开始"
        }
        if (start.toLocalDate() != date || end.isAfter(date.plusDays(1).atStartOfDay())) {
            return "$who 的新时段超出 ${date} 当天"
        }

        val arrive = start.plusMinutes(timing.walkMinutes.toLong())
        val opening = timing.opening
        val serviceStart = if (opening != null && arrive.isBefore(opening)) opening else arrive
        val finish = serviceStart.plusMinutes((timing.queueMinutes + timing.handlingMinutes).toLong())
        val close = timing.close

        if (finish.isAfter(close.time)) {
            return when (close.source) {
                CloseSource.WINDOW_END ->
                    "$who 按 ${start.hm()} 出发要到 ${finish.hm()} 才办完，已超过 ${close.time.hm()} 关门"
                CloseSource.DEADLINE ->
                    if (close.dateOnlyDeadline) {
                        "$who 按 ${start.hm()} 出发要到 ${finish.hm()} 才办完，已超过当天截止"
                    } else {
                        "$who 按 ${start.hm()} 出发要到 ${finish.hm()} 才办完，已超过 ${close.time.hm()} 截止"
                    }
                CloseSource.NONE ->
                    "$who 按 ${start.hm()} 出发要到 ${finish.hm()} 才办完，已超过当天可安排时间"
            }
        }
        if (end.isBefore(finish)) {
            return "$who 的新时段 ${rangeText(start, end)} 不足以完成路程、排队和办理（按该开始时间算最早 ${finish.hm()} 办完）"
        }
        if (end.isAfter(close.time)) {
            return when (close.source) {
                CloseSource.WINDOW_END -> "$who 的新时段 ${rangeText(start, end)} 超过 ${close.time.hm()} 关门"
                CloseSource.DEADLINE ->
                    if (close.dateOnlyDeadline) {
                        "$who 的新时段 ${rangeText(start, end)} 超过当天截止"
                    } else {
                        "$who 的新时段 ${rangeText(start, end)} 超过 ${close.time.hm()} 截止"
                    }
                CloseSource.NONE -> "$who 的新时段 ${rangeText(start, end)} 超过当天可安排时间"
            }
        }
        return null
    }

    private fun applyFailure(failure: ApplyFailure, message: String): ApplySelectionResult =
        ApplySelectionResult(success = false, failure = failure, message = message)

    private fun applyConflict(detail: String): ApplySelectionResult = applyFailure(
        ApplyFailure.NEW_CONFLICT,
        "所选调整与最新安排冲突：$detail。请重新预览。",
    )

    // ------------------------------------------------------------------------------------------
    // 核心时间计算
    // ------------------------------------------------------------------------------------------

    /**
     * 在只考虑当天占用的情况下，找最早的可行段；同时记录忽略关闭限制时最早何时办完。
     * [extraBusy] 是调用方额外给出的占用（replan 用来防止新块互相重叠、尊重同任务冻结块）。
     */
    private fun evaluate(
        task: Task,
        date: LocalDate,
        now: LocalDateTime,
        blocks: List<ScheduleBlock>,
        timing: TaskTiming,
        extraBusy: List<TimeRange>,
    ): PlanEvaluation {
        val gaps = freeGaps(date, busyRangesFor(task, date, blocks, extraBusy))
        var chosen: Trip? = null
        var earliest: Trip? = null

        for (gap in gaps) {
            val start = earliestStartFor(gap, now, timing)
            // 空档是左闭右开；即使总用时为 0，也不能从空档的右端点开始。
            if (!start.isBefore(gap.end)) continue
            val trip = tripFor(start, timing)
            if (trip.finish.isAfter(gap.end)) continue
            // 第一个（按时间顺序）能在该空档内完成、且不超过有效关闭时刻的段就是答案。
            // 若它超过关闭时刻，后面的空档只会更晚，因此继续扫描只为得到无关闭限制时的最早办完。
            if (earliest == null) earliest = trip
            if (!trip.finish.isAfter(timing.close.time)) {
                chosen = trip
                break
            }
        }

        return PlanEvaluation(
            status = if (chosen != null) ScheduleStatus.READY else ScheduleStatus.INFEASIBLE,
            chosen = chosen,
            earliest = earliest,
            close = timing.close,
            requiredMinutes = timing.requiredMinutes,
        )
    }

    /**
     * 当天的忙碌区间：所有非本人 TASK 块 + 本人其他 TASK 块（由调用方通过 extraBusy 处理）。
     * 这里按 planTask 的约定忽略 taskId 相同的 TASK 块；[extraBusy] 用来显式补回需要尊重的
     * 同任务冻结块或本轮新放的块。
     */
    private fun busyRangesFor(
        task: Task,
        date: LocalDate,
        blocks: List<ScheduleBlock>,
        extraBusy: List<TimeRange>,
    ): List<TimeRange> {
        val busy = ArrayList<TimeRange>(blocks.size + extraBusy.size)
        for (block in blocks) {
            if (block.date != date) continue
            if (block.kind == BlockKind.TASK && block.taskId == task.id) continue
            if (block.start.isBefore(block.end)) busy += TimeRange(block.start, block.end)
        }
        busy += extraBusy
        return busy
    }

    /** 把当天可用时间切成若干连续空档；中间隔着任何占用都不会被拼起来。 */
    private fun freeGaps(date: LocalDate, busy: List<TimeRange>): List<TimeRange> {
        val dayStart = date.atStartOfDay()
        val dayEnd = date.plusDays(1).atStartOfDay()
        val clipped = busy.mapNotNull { range ->
            val start = if (range.start.isBefore(dayStart)) dayStart else range.start
            val end = if (range.end.isAfter(dayEnd)) dayEnd else range.end
            if (start.isBefore(end)) TimeRange(start, end) else null
        }.sortedBy { it.start }

        val merged = ArrayList<TimeRange>(clipped.size)
        for (range in clipped) {
            val last = merged.lastOrNull()
            if (last == null || !range.start.isBefore(last.end)) {
                merged += range
            } else if (range.end.isAfter(last.end)) {
                merged[merged.lastIndex] = TimeRange(last.start, range.end)
            }
        }

        val gaps = ArrayList<TimeRange>(merged.size + 1)
        var cursor = dayStart
        for (range in merged) {
            if (range.start.isAfter(cursor)) gaps += TimeRange(cursor, range.start)
            if (range.end.isAfter(cursor)) cursor = range.end
        }
        if (cursor.isBefore(dayEnd)) gaps += TimeRange(cursor, dayEnd)
        return gaps
    }

    /**
     * 候选出发时刻 = max(空档开始, now, windowStart - walk)。
     * 这样早到恰好发生在开门时，不会为了等待而白白提前出发；有课时会被空档开始推后。
     */
    private fun earliestStartFor(
        gap: TimeRange,
        now: LocalDateTime,
        timing: TaskTiming,
    ): LocalDateTime {
        var start = if (gap.start.isAfter(now)) gap.start else now
        val opening = timing.opening
        if (opening != null) {
            val preferred = opening.minusMinutes(timing.walkMinutes.toLong())
            if (preferred.isAfter(start)) start = preferred
        }
        return start
    }

    /** 由候选出发时刻推导到达、开始办理和办完时刻；去程可早于开门，早到则等待。 */
    private fun tripFor(start: LocalDateTime, timing: TaskTiming): Trip {
        val arrive = start.plusMinutes(timing.walkMinutes.toLong())
        val opening = timing.opening
        val serviceStart = if (opening != null && arrive.isBefore(opening)) opening else arrive
        val finish = serviceStart.plusMinutes((timing.queueMinutes + timing.handlingMinutes).toLong())
        return Trip(start = start, arrive = arrive, serviceStart = serviceStart, finish = finish)
    }

    // ------------------------------------------------------------------------------------------
    // 资料、关闭时刻与原因句
    // ------------------------------------------------------------------------------------------

    private fun missingInfoFor(task: Task): List<String> {
        val missing = mutableListOf<String>()
        val walk = task.walkMinutes
        if (walk == null || walk < 0) missing += "路程用时"
        val handling = task.handlingMinutes
        if (handling == null || handling < 0) missing += "办理用时"
        if (task.location.isNullOrBlank()) missing += "办理地点"
        for (material in task.materials) {
            if (!material.ready) missing += "备齐材料：${material.name.trim()}"
        }
        val hasDeadline = task.deadline != null && task.deadlinePrecision != DeadlinePrecision.NONE
        val hasWindowClosing = task.windowEnd != null
        if (!hasDeadline && !hasWindowClosing) missing += "截止时间或办理窗口"
        return missing
    }

    private fun timingFor(task: Task, date: LocalDate): TaskTiming? {
        val walk = task.walkMinutes ?: return null
        val handling = task.handlingMinutes ?: return null
        if (walk < 0 || handling < 0) return null
        val queue = task.queueMinutes.coerceAtLeast(0)
        return TaskTiming(
            walkMinutes = walk,
            queueMinutes = queue,
            handlingMinutes = handling,
            requiredMinutes = walk + queue + handling,
            opening = openingBoundFor(task, date),
            close = closeInfoFor(task, date),
        )
    }

    /**
     * 窗口开始时刻对当天的约束。窗口开始日早于规划日时视为已经开放（不设下限）；
     * 窗口开始日在当天或更晚时必须等到该时刻才能开始办理。
     */
    private fun openingBoundFor(task: Task, date: LocalDate): LocalDateTime? {
        val windowStart = task.windowStart ?: return null
        return if (windowStart.toLocalDate().isBefore(date)) null else windowStart
    }

    /**
     * 有效关闭时刻：
     *  - 只考虑属于当天或更早的关闭来源（窗口关闭 windowEnd、明确截止）；
     *  - 早于当天的来源视为“已关闭”，仍参与取较早者（得到过去的边界，于是必然 INFEASIBLE）；
     *  - 日期级截止（deadlinePrecision == DATE）内部用当天 23:59 作边界，对外措辞只说“当天截止/当天内”；
     *  - 更晚日期的截止/窗口不约束当天。当天完全没有关闭来源时，内部用当天 23:59 作为搜索边界，
     *    closeSource 为 NONE（仅当资料齐全时才会走到这里；缺截止又缺窗口会先 NEEDS_INFO）。
     *  - 截止与窗口关闭同一时刻时，closeSource 记为 DEADLINE。
     */
    private fun closeInfoFor(task: Task, date: LocalDate): CloseInfo {
        data class Candidate(val time: LocalDateTime, val source: CloseSource, val dateOnly: Boolean)

        val candidates = mutableListOf<Candidate>()
        val windowEnd = task.windowEnd
        if (windowEnd != null && !windowEnd.toLocalDate().isAfter(date)) {
            candidates += Candidate(windowEnd, CloseSource.WINDOW_END, false)
        }
        val deadline = task.deadline
        if (deadline != null && task.deadlinePrecision != DeadlinePrecision.NONE) {
            val dateOnly = task.deadlinePrecision == DeadlinePrecision.DATE
            val bound = if (dateOnly) deadline.toLocalDate().atTime(23, 59) else deadline
            if (!bound.toLocalDate().isAfter(date)) {
                candidates += Candidate(bound, CloseSource.DEADLINE, dateOnly)
            }
        }
        if (candidates.isEmpty()) {
            // 没有适用于当天的关闭来源：以当天 23:59 作为内部搜索边界，但不声称是截止时间。
            return CloseInfo(
                time = date.atTime(23, 59),
                source = CloseSource.NONE,
                dateOnlyDeadline = false,
                onPlanDate = true,
                explicit = false,
            )
        }
        val best = candidates.sortedWith(
            compareBy<Candidate> { it.time }
                .thenBy { if (it.source == CloseSource.DEADLINE) 0 else 1 },
        ).first()
        return CloseInfo(
            time = best.time,
            source = best.source,
            dateOnlyDeadline = best.dateOnly,
            onPlanDate = best.time.toLocalDate() == date,
            explicit = true,
        )
    }

    private fun needsInfoProposal(
        task: Task,
        date: LocalDate,
        missing: List<String>,
    ): TaskScheduleProposal {
        val close = closeInfoFor(task, date)
        val walk = task.walkMinutes
        val handling = task.handlingMinutes
        val required = if (walk != null && walk >= 0 && handling != null && handling >= 0) {
            walk + task.queueMinutes.coerceAtLeast(0) + handling
        } else {
            null
        }
        return TaskScheduleProposal(
            taskId = task.id,
            date = date,
            status = ScheduleStatus.NEEDS_INFO,
            // “资料齐全”之前不计算最晚出发，也不给建议时段/最早办完。
            latestDeparture = null,
            effectiveClose = if (close.explicit) close.time else null,
            closeSource = if (close.explicit) close.source else CloseSource.NONE,
            requiredMinutes = required,
            missingInfo = missing,
            reasons = listOf("还缺：${missing.joinToString("、")}。补齐后才能排程。"),
        )
    }

    private fun buildTaskProposal(
        task: Task,
        date: LocalDate,
        now: LocalDateTime,
        timing: TaskTiming,
        evaluation: PlanEvaluation,
    ): TaskScheduleProposal {
        val close = timing.close
        val latestDeparture = close.time.minusMinutes(timing.requiredMinutes.toLong())
        val breakdown = "路程 ${timing.walkMinutes} 分钟 + 排队 ${timing.queueMinutes} 分钟 + " +
            "办理 ${timing.handlingMinutes} 分钟，共 ${timing.requiredMinutes} 分钟。"
        val base = TaskScheduleProposal(
            taskId = task.id,
            date = date,
            status = evaluation.status,
            latestDeparture = latestDeparture,
            effectiveClose = close.time,
            closeSource = close.source,
            requiredMinutes = timing.requiredMinutes,
        )

        return when (evaluation.status) {
            ScheduleStatus.READY -> {
                val trip = evaluation.chosen
                    ?: error("READY 状态必须有一个建议时段")
                val margin = max(0, minutesBetween(trip.finish, close.time))
                base.copy(
                    suggestedStart = trip.start,
                    suggestedEnd = trip.finish,
                    remainingMarginMinutes = margin,
                    reasons = listOf(readyReason(trip, close, margin), breakdown),
                )
            }

            ScheduleStatus.INFEASIBLE -> {
                val earliest = evaluation.earliest
                val overrun = earliest?.let { max(0, minutesBetween(close.time, it.finish)) }
                base.copy(
                    earliestFinishIfInfeasible = earliest?.finish,
                    overrunMinutes = overrun,
                    reasons = listOf(
                        infeasibleReason(earliest, overrun, close, timing, date, now),
                        breakdown,
                    ),
                )
            }

            ScheduleStatus.NEEDS_INFO -> {
                val missing = missingInfoFor(task)
                base.copy(
                    missingInfo = missing,
                    reasons = listOf("还缺：${missing.joinToString("、")}。补齐后才能排程。"),
                )
            }
        }
    }

    private fun readyReason(trip: Trip, close: CloseInfo, margin: Int): String {
        val range = rangeText(trip.start, trip.finish)
        if (margin == 0) {
            return when (close.source) {
                CloseSource.WINDOW_END ->
                    "$range 可办理，恰在关门前办完，余量为 0，现场排队可能超时（${close.time.hm()} 关门）。"
                CloseSource.DEADLINE ->
                    if (close.dateOnlyDeadline) {
                        "$range 可办理，恰在当天截止前办完，余量为 0，现场排队可能超时。"
                    } else {
                        "$range 可办理，恰在截止前办完，余量为 0，现场排队可能超时（${close.time.hm()} 截止）。"
                    }
                CloseSource.NONE ->
                    "$range 可办理，恰在当天内办完，余量为 0，现场排队可能超时。"
            }
        }
        return when {
            close.source == CloseSource.WINDOW_END ->
                "$range 可办理，办完距 ${close.time.hm()} 关门还有 $margin 分钟。"
            close.source == CloseSource.DEADLINE && close.dateOnlyDeadline ->
                "$range 可办理，办完仍在当天内，距当天截止还有 $margin 分钟。"
            close.source == CloseSource.DEADLINE ->
                "$range 可办理，办完距 ${close.time.hm()} 截止还有 $margin 分钟。"
            else ->
                "$range 可办理，办完仍在当天内，距当天结束还有 $margin 分钟。"
        }
    }

    private fun infeasibleReason(
        earliest: Trip?,
        overrun: Int?,
        close: CloseInfo,
        timing: TaskTiming,
        date: LocalDate,
        now: LocalDateTime,
    ): String {
        if (earliest == null) {
            val dayWord = if (date == now.toLocalDate()) "今天" else "当天"
            return "${dayWord}已没有足够的连续时间（需 ${timing.requiredMinutes} 分钟）。"
        }
        val finish = earliest.finish.hm()
        val over = overrun ?: 0
        if (over <= 0) {
            return "最早 $finish 办完，但当前仍无法排入可行时段。"
        }
        return when (close.source) {
            CloseSource.WINDOW_END ->
                if (close.onPlanDate) {
                    "最早 $finish 办完，比 ${close.time.hm()} 关门晚 $over 分钟。"
                } else {
                    "最早 $finish 办完，已超过 ${close.time.mdhm()} 的关门时间 $over 分钟。"
                }
            CloseSource.DEADLINE ->
                when {
                    close.dateOnlyDeadline -> "最早 $finish 办完，已超过当天截止 $over 分钟。"
                    close.onPlanDate -> "最早 $finish 办完，比 ${close.time.hm()} 截止晚 $over 分钟。"
                    else -> "最早 $finish 办完，已超过 ${close.time.mdhm()} 的截止时间 $over 分钟。"
                }
            CloseSource.NONE ->
                "最早 $finish 办完，已超过当天可安排时间 $over 分钟。"
        }
    }

    private fun moveReason(
        oldBlock: ScheduleBlock,
        newStart: LocalDateTime,
        newEnd: LocalDateTime,
        margin: Int,
        close: CloseInfo,
        fixedBlocks: List<ScheduleBlock>,
        scopeNote: String?,
    ): String {
        val prefix = if (scopeNote != null) {
            scopeNote
        } else {
            val blocked = describeFixedConflicts(oldBlock, fixedBlocks)
            if (blocked != null) {
                "原时段 ${rangeText(oldBlock.start, oldBlock.end)} 与 $blocked 冲突"
            } else {
                "原时段 ${rangeText(oldBlock.start, oldBlock.end)} 与已有固定安排冲突"
            }
        }

        val conclusion = if (margin == 0) {
            when (close.source) {
                CloseSource.WINDOW_END ->
                    "改到 ${newStart.hm()} 出发，恰在关门前办完，余量为 0，现场排队可能超时（${close.time.hm()} 关门）。"
                CloseSource.DEADLINE ->
                    if (close.dateOnlyDeadline) {
                        "改到 ${newStart.hm()} 出发，恰在当天截止前办完，余量为 0，现场排队可能超时。"
                    } else {
                        "改到 ${newStart.hm()} 出发，恰在截止前办完，余量为 0，现场排队可能超时（${close.time.hm()} 截止）。"
                    }
                CloseSource.NONE ->
                    "改到 ${newStart.hm()} 出发，恰在当天内办完，余量为 0，现场排队可能超时。"
            }
        } else {
            when {
                close.source == CloseSource.WINDOW_END ->
                    "改到 ${newStart.hm()} 出发，${newEnd.hm()} 办完，距 ${close.time.hm()} 关门还有 $margin 分钟。"
                close.source == CloseSource.DEADLINE && close.dateOnlyDeadline ->
                    "改到 ${newStart.hm()} 出发，${newEnd.hm()} 办完，仍在当天内，距当天截止还有 $margin 分钟。"
                close.source == CloseSource.DEADLINE ->
                    "改到 ${newStart.hm()} 出发，${newEnd.hm()} 办完，距 ${close.time.hm()} 截止还有 $margin 分钟。"
                else ->
                    "改到 ${newStart.hm()} 出发，${newEnd.hm()} 办完，仍在当天内，距当天结束还有 $margin 分钟。"
            }
        }
        return "$prefix；$conclusion"
    }

    /** 把与旧时段相交的固定安排写成自然中文，如“16:00–16:30 有会（临时会议）”。 */
    private fun describeFixedConflicts(block: ScheduleBlock, fixedBlocks: List<ScheduleBlock>): String? {
        val hits = fixedBlocks
            .filter { it.date == block.date && overlaps(block.start, block.end, it.start, it.end) }
            .sortedWith(compareBy<ScheduleBlock> { it.start }.thenBy { it.end }.thenBy { it.id })
        if (hits.isEmpty()) return null
        return hits.joinToString("、") { fixed ->
            val range = rangeText(fixed.start, fixed.end)
            val title = fixed.title.trim()
            when (fixed.kind) {
                BlockKind.MEETING -> if (title.isEmpty()) "$range 有会" else "$range 有会（$title）"
                BlockKind.COURSE -> if (title.isEmpty()) "$range 有课" else "$range 有课（$title）"
                BlockKind.REST ->
                    if (fixed.locked) {
                        if (title.isEmpty()) "$range 有锁定的休息" else "$range 有锁定的休息（$title）"
                    } else {
                        if (title.isEmpty()) "$range 有休息安排" else "$range 有休息安排（$title）"
                    }
                BlockKind.TASK -> if (title.isEmpty()) "$range 有安排" else "$range 有安排（$title）"
            }
        }
    }

    private fun describeBlock(block: ScheduleBlock): String {
        val label = when (block.kind) {
            BlockKind.COURSE -> "课程"
            BlockKind.MEETING -> "会议"
            BlockKind.REST -> if (block.locked) "锁定的休息" else "休息"
            BlockKind.TASK -> "安排"
        }
        val title = block.title.trim()
        return if (title.isEmpty()) {
            "${rangeText(block.start, block.end)} 的$label"
        } else {
            "${rangeText(block.start, block.end)} 的$label「$title」"
        }
    }

    // ------------------------------------------------------------------------------------------
    // 小工具与内部数据结构
    // ------------------------------------------------------------------------------------------

    private fun overlaps(
        aStart: LocalDateTime,
        aEnd: LocalDateTime,
        bStart: LocalDateTime,
        bEnd: LocalDateTime,
    ): Boolean = aStart.isBefore(bEnd) && bStart.isBefore(aEnd)

    private fun minutesBetween(from: LocalDateTime, to: LocalDateTime): Int =
        Duration.between(from, to).toMinutes().toInt()

    private fun LocalDateTime.hm(): String =
        String.format(Locale.ROOT, "%02d:%02d", hour, minute)

    private fun LocalDateTime.mdhm(): String =
        String.format(Locale.ROOT, "%02d-%02d %02d:%02d", monthValue, dayOfMonth, hour, minute)

    private fun rangeText(start: LocalDateTime, end: LocalDateTime): String = "${start.hm()}–${end.hm()}"

    private data class TimeRange(val start: LocalDateTime, val end: LocalDateTime)

    private data class CloseInfo(
        val time: LocalDateTime,
        val source: CloseSource,
        val dateOnlyDeadline: Boolean,
        val onPlanDate: Boolean,
        val explicit: Boolean,
    )

    private data class TaskTiming(
        val walkMinutes: Int,
        val queueMinutes: Int,
        val handlingMinutes: Int,
        val requiredMinutes: Int,
        val opening: LocalDateTime?,
        val close: CloseInfo,
    )

    private data class Trip(
        val start: LocalDateTime,
        val arrive: LocalDateTime,
        val serviceStart: LocalDateTime,
        val finish: LocalDateTime,
    )

    private data class PlanEvaluation(
        val status: ScheduleStatus,
        val chosen: Trip?,
        val earliest: Trip?,
        val close: CloseInfo,
        val requiredMinutes: Int,
    )

    private data class MoveAttempt(
        val changes: List<ScheduleChange>,
        val unresolvedTaskIds: List<String>,
        val notes: List<String>,
    )

    private data class AltCandidate(
        val title: String,
        val changes: List<ScheduleChange>,
        val totalShiftMinutes: Long,
        val extraNewStart: LocalDateTime,
        val extraBlockId: String,
        val extraTitle: String,
    )

    private data class NewInterval(
        val task: Task,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val date: LocalDate,
    )

    private data class MovePlan(
        val change: ScheduleChange,
        val task: Task,
        val oldBlock: ScheduleBlock,
        val start: LocalDateTime,
        val end: LocalDateTime,
    )

    private data class CreatePlan(
        val change: ScheduleChange,
        val task: Task,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val date: LocalDate,
    )
}
