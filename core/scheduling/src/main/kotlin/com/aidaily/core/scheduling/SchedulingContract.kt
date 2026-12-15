package com.aidaily.core.scheduling

import com.aidaily.core.model.RhythmPreferences
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.Task
import java.time.LocalDate
import java.time.LocalDateTime

enum class ScheduleStatus {
    /** 已找到可行时段，可直接由本人采用。 */
    READY,
    /** 资料齐全但当前条件下没有可行时段；可计算最早办完与超出分钟数。 */
    INFEASIBLE,
    /** 缺少路程、办理用时或材料等必要条件，先补资料。 */
    NEEDS_INFO,
}

enum class CloseSource {
    /** 明确截止时间先到。 */
    DEADLINE,
    /** 办理窗口关闭先到。 */
    WINDOW_END,
    NONE,
}

data class TaskScheduleProposal(
    val taskId: String,
    val date: LocalDate,
    val status: ScheduleStatus,
    /** 建议占用的开始/结束时刻；包含去程、排队和办理。READY 时非空。 */
    val suggestedStart: LocalDateTime? = null,
    val suggestedEnd: LocalDateTime? = null,
    /** 保留可得性所允许的最晚出发时刻；不依赖当前是否还有空档。 */
    val latestDeparture: LocalDateTime? = null,
    /** 排程使用的有效关闭时刻（窗口关闭与截止时刻取较早者）。 */
    val effectiveClose: LocalDateTime? = null,
    val closeSource: CloseSource = CloseSource.NONE,
    /** READY 时，办完距离关闭还有多少分钟；为零时须提示现场排队可能超时。 */
    val remainingMarginMinutes: Int? = null,
    /** INFEASIBLE 时，忽略关闭限制、仅遵守已有占用与当前时间，最早何时办完。 */
    val earliestFinishIfInfeasible: LocalDateTime? = null,
    val overrunMinutes: Int? = null,
    val requiredMinutes: Int? = null,
    val missingInfo: List<String> = emptyList(),
    /** 建议时段所属的阻断来源（若有），如临时会议标题。 */
    val blockedBy: String? = null,
    /** 可直接展示给用户的原因句；模板只读规则结果，不由模型改写数字。 */
    val reasons: List<String> = emptyList(),
)

data class ReplanRequest(
    val now: LocalDateTime,
    val date: LocalDate,
    val tasks: List<Task>,
    val blocks: List<ScheduleBlock>,
    /** 当前计划版本。预览带 baseVersion，采用时用于乐观并发校验。 */
    val baseVersion: Int,
    val rhythm: RhythmPreferences = RhythmPreferences(),
)

data class ReplanProposal(
    val baseVersion: Int,
    val date: LocalDate,
    /** 主方案：只调整与固定安排冲突的已确认任务。未涉及的任务保持原位。 */
    val changes: List<ScheduleChange> = emptyList(),
    /** 无法仅在主方案中解决的任务。 */
    val unresolvedTaskIds: List<String> = emptyList(),
    /** 仅当必须再多挪一个可移动任务才有解时出现，由本人决定是否扩大范围。 */
    val broaderAlternative: ReplanAlternative? = null,
    val notes: List<String> = emptyList(),
) {
    val hasChanges: Boolean get() = changes.isNotEmpty()
    val hasConflict: Boolean get() = unresolvedTaskIds.isNotEmpty() || changes.isNotEmpty()
}

data class ReplanAlternative(
    /** 如“若也移动「打印实验报告」”。 */
    val title: String,
    val changes: List<ScheduleChange>,
    val notes: List<String> = emptyList(),
)

data class ApplySelectionRequest(
    val proposal: ReplanProposal,
    val selectedChangeIds: Set<String>,
    val currentBlocks: List<ScheduleBlock>,
    val tasks: List<Task>,
    val currentVersion: Int,
    val now: LocalDateTime,
)

enum class ApplyFailure {
    VERSION_CONFLICT,
    STALE_BLOCK,
    NEW_CONFLICT,
    NOTHING_SELECTED,
    INVALID_CHANGE,
}

data class ApplySelectionResult(
    val success: Boolean,
    val blocks: List<ScheduleBlock> = emptyList(),
    val failure: ApplyFailure? = null,
    val message: String = "",
)

/**
 * 纯 Kotlin 本地排程器，不依赖 Android、系统时钟或网络。
 * 所有时间由调用方传入，便于用固定时钟回放测试。
 */
class SchedulingEngine {
    fun planTask(
        task: Task,
        date: LocalDate,
        now: LocalDateTime,
        blocks: List<ScheduleBlock>,
    ): TaskScheduleProposal = SchedulingEngineCore.planTask(task, date, now, blocks)

    fun replan(request: ReplanRequest): ReplanProposal = SchedulingEngineCore.replan(request)

    fun applySelection(request: ApplySelectionRequest): ApplySelectionResult =
        SchedulingEngineCore.applySelection(request)
}
