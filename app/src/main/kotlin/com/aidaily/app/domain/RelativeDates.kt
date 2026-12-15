package com.aidaily.app.domain

import com.aidaily.core.model.DeadlinePrecision
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

data class ResolvedRelativeDeadline(
    val dateTime: LocalDateTime,
    val precision: DeadlinePrecision,
)

/**
 * 只用于“用户补选了消息日期”之后的本地回填。规则保守：
 * - 只处理 今天/明天/后天、本周/下周的周X、明确的 M月D日；
 * - 只有日期时保留 DATE 精度，以当天末尾作为内部边界；
 * - “下课后”“下周再说”等不给假装精确的日期，返回 null 让用户手动填。
 */
object RelativeDates {
    private val dayOffsetKeywords = listOf("后天" to 2, "明天" to 1, "今天" to 0)
    private val weekdayRegex = Regex("(下)?(?:周|星期|礼拜)([一二三四五六日天])")
    private val absoluteDateRegex = Regex("(\\d{1,2})月(\\d{1,2})日")
    private val timeRegex = Regex("(\\d{1,2})[:：](\\d{2})")
    private val clockRegex = Regex("(\\d{1,2})点(?:半|(\\d{1,2})分?)?")

    fun resolveDeadline(text: String, baseDate: LocalDate): ResolvedRelativeDeadline? {
        if (text.isBlank()) return null
        val targetDate: LocalDate = when {
            "下课后" in text || "下周再说" in text -> return null
            else -> resolveDate(text, baseDate) ?: return null
        }
        val time = resolveTime(text)
        return if (time != null) {
            ResolvedRelativeDeadline(LocalDateTime.of(targetDate, time), DeadlinePrecision.DATE_TIME)
        } else {
            ResolvedRelativeDeadline(targetDate.atTime(23, 59), DeadlinePrecision.DATE)
        }
    }

    fun resolveWindow(text: String, anchorDate: LocalDate): Pair<LocalDateTime, LocalDateTime>? {
        if (text.isBlank()) return null
        val normalized = text.replace('–', '-').replace('—', '-').replace('~', '-').replace('至', '-').replace('到', '-')
        val matches = Regex("(\\d{1,2})[:：](\\d{2})\\s*-\\s*(\\d{1,2})[:：](\\d{2})").findAll(normalized).toList()
        val match = matches.firstOrNull() ?: return null
        val sh = match.groupValues[1].toIntOrNull() ?: return null
        val sm = match.groupValues[2].toIntOrNull() ?: return null
        val eh = match.groupValues[3].toIntOrNull() ?: return null
        val em = match.groupValues[4].toIntOrNull() ?: return null
        if (sh !in 0..23 || eh !in 0..23 || sm !in 0..59 || em !in 0..59) return null
        val start = LocalDateTime.of(anchorDate, LocalTime.of(sh, sm))
        val end = LocalDateTime.of(anchorDate, LocalTime.of(eh, em))
        return if (end.isAfter(start)) start to end else null
    }

    private fun resolveDate(text: String, baseDate: LocalDate): LocalDate? {
        dayOffsetKeywords.forEach { (keyword, offset) ->
            if (keyword in text) return baseDate.plusDays(offset.toLong())
        }
        weekdayRegex.find(text)?.let { match ->
            val isNextWeek = match.groupValues[1] == "下"
            val target = chineseWeekday(match.groupValues[2]) ?: return@let
            if (isNextWeek) {
                // “下周一”是下一个自然周的周一：从本周日跨到周一也仍是下周。
                return baseDate.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays((target.value - 1).toLong())
            }
            val delta = (target.value - baseDate.dayOfWeek.value + 7) % 7
            return baseDate.plusDays(delta.toLong())
        }
        absoluteDateRegex.find(text)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return@let
            val day = match.groupValues[2].toIntOrNull() ?: return@let
            val candidate = runCatching { LocalDate.of(baseDate.year, month, day) }.getOrNull() ?: return@let
            return if (candidate.isBefore(baseDate)) {
                runCatching { LocalDate.of(baseDate.year + 1, month, day) }.getOrNull()
            } else {
                candidate
            }
        }
        return null
    }

    private fun resolveTime(text: String): LocalTime? {
        timeRegex.find(text)?.let { match ->
            var h = match.groupValues[1].toIntOrNull() ?: return@let
            val m = match.groupValues[2].toIntOrNull() ?: return@let
            if (h in 1..11 && listOf("下午", "晚上", "傍晚").any { it in text }) h += 12
            if (h in 0..23 && m in 0..59) return LocalTime.of(h, m)
        }
        clockRegex.find(text)?.let { match ->
            var h = match.groupValues[1].toIntOrNull() ?: return@let
            val rawMin = match.groupValues[2]
            val m = when {
                rawMin.isNotBlank() -> rawMin.toIntOrNull() ?: return@let
                "半" in match.value -> 30
                else -> 0
            }
            if (h in 1..11 && listOf("下午", "晚上", "傍晚").any { it in text }) h += 12
            if (h in 0..23 && m in 0..59) return LocalTime.of(h, m)
        }
        return null
    }

    private fun chineseWeekday(char: String): DayOfWeek? = when (char) {
        "一" -> DayOfWeek.MONDAY
        "二" -> DayOfWeek.TUESDAY
        "三" -> DayOfWeek.WEDNESDAY
        "四" -> DayOfWeek.THURSDAY
        "五" -> DayOfWeek.FRIDAY
        "六" -> DayOfWeek.SATURDAY
        "日", "天" -> DayOfWeek.SUNDAY
        else -> null
    }
}
