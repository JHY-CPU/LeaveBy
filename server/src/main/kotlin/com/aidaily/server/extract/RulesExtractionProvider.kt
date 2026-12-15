package com.aidaily.server.extract

import com.aidaily.server.model.Candidate
import com.aidaily.server.model.DeadlinePrecision
import com.aidaily.server.model.ExtractRequest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Deterministic, offline extraction provider ("rules"): no network, no API key.
 *
 * Scope: Chinese campus / workplace notices with actionable sentences, relative dates
 * (今天/明天/后天/周X/下周一), date-only deadlines (周五前), times (HH:mm, H点), time ranges
 * (HH:mm–HH:mm), rooms (B203 / 图书馆 / 菜鸟驿站), materials ("带电池和借用单"), owners
 * (请各组长 / 请张三 / 组员 / 我) and pickup codes (kept only as verbatim evidence).
 *
 * Safety rules:
 *  - every evidence value is an exact substring of the request text;
 *  - relative day expressions are anchored ONLY to sourceSentAt (never capturedAt); without
 *    sourceSentAt, relative deadlines/windows stay null and `needsConfirmation` includes
 *    "sourceSentAt" (plus the affected field names);
 *  - deadlinePrecision=DATE is normalized to 23:59:00 of that day as an end-of-day placeholder;
 *  - no location/deadline is invented when the text has no basis for it.
 *
 * This is a heuristic parser, not a general NLU system. Unsupported phrasing yields no candidate
 * rather than a guessed one. See docs/backend.md for known limitations.
 */
class RulesExtractionProvider : ExtractionProvider {
    override val name: String = "rules"
    override val isRemoteModel: Boolean = false

    override suspend fun extract(request: ExtractRequest): List<Candidate> {
        val context = RulesContext(
            capturedAt = LocalDateTime.parse(request.capturedAt),
            sourceSentAt = request.sourceSentAt?.let { LocalDateTime.parse(it) },
        )
        return RulesExtractor(context, request.text).extract()
    }
}

private data class RulesContext(
    val capturedAt: LocalDateTime,
    val sourceSentAt: LocalDateTime?,
) {
    val sourceDate: LocalDate? get() = sourceSentAt?.toLocalDate()
}

private data class Span(val start: Int, val end: Int)

private data class TextChunk(val text: String, val start: Int, val end: Int)

private data class DayToken(
    val start: Int,
    val end: Int,
    val date: LocalDate?,
    val requiresSource: Boolean,
    val impliedPeriod: String? = null,
)

private data class RawTimeToken(
    val start: Int,
    val end: Int,
    val hour: Int,
    val minute: Int,
    val period: String?,
    val isChinesePoint: Boolean,
)

private data class ResolvedTime(val time: LocalTime, val ambiguous: Boolean)

private data class DeadlineParse(
    val start: Int,
    val end: Int,
    val text: String,
    val resolved: LocalDateTime?,
    val precision: DeadlinePrecision,
    val needsSourceSentAt: Boolean,
    val ambiguous: Boolean,
)

private data class WindowSyntax(
    val occupiedStart: Int,
    val occupiedEnd: Int,
    val rangeText: String,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val datePrefix: DayToken?,
    val ambiguousHour: Boolean,
)

private data class WindowResolution(
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    val needsConfirmation: Boolean,
    val needsSource: Boolean,
)

private data class LocationMatch(
    val value: String,
    val evidenceStart: Int,
    val evidenceEnd: Int,
    val removeStart: Int,
    val removeEnd: Int,
    val priority: Int,
)

private data class OwnerMatch(
    val value: String,
    val evidence: String,
    val evidenceStart: Int,
    val evidenceEnd: Int,
)

private data class MaterialsParse(
    val items: List<String>,
    val phrase: String,
    val spans: List<Span>,
)

private data class PickupMatch(
    val phrase: String,
    val removeStart: Int,
    val removeEnd: Int,
)

private data class TitleResult(val title: String, val evidence: String)

private class TaskDraft {
    var owner: String = "我"
    var ownerEvidence: String? = null
    var deadline: DeadlineParse? = null
    var window: WindowSyntax? = null
    var location: LocationMatch? = null
    val materials: MutableList<String> = mutableListOf()
    var materialsEvidence: String? = null
    var pickup: PickupMatch? = null
    var title: TitleResult? = null
}

private class RulesExtractor(
    private val ctx: RulesContext,
    private val originalText: String,
) {
    private val outFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    private val whitespace = Regex("\\s+")

    fun extract(): List<Candidate> {
        val chunks = splitChunks(originalText)
        val drafts = ArrayList<TaskDraft>()
        var current: TaskDraft? = null
        var pendingOwner: OwnerMatch? = null

        for (chunk in chunks) {
            val raw = chunk.text
            val window = parseWindowSyntax(raw)
            val excluded = if (window != null) listOf(Span(window.occupiedStart, window.occupiedEnd)) else emptyList()
            val deadline = parseDeadline(raw, excluded)
            val pickup = parsePickup(raw)
            // A pickup code such as "A-12-3456" must not be mistaken for a room like "A-12"; room
            // codes and times are excluded from location candidates as well.
            val locationExclusions = ArrayList<Span>()
            if (window != null) locationExclusions.add(Span(window.occupiedStart, window.occupiedEnd))
            deadline?.let { locationExclusions.add(Span(it.start, it.end)) }
            pickup?.let { locationExclusions.add(Span(it.removeStart, it.removeEnd)) }
            val location = parseLocation(raw, locationExclusions)
            val owner = parseOwner(raw)
            val materials = parseMaterials(raw)
            val action = detectAction(raw, deadline, window, location, owner, materials, pickup)
            val hasAction = action != null
            val hasSignal = deadline != null || window != null || location != null || materials != null ||
                pickup != null || owner != null || REQUEST_MARKER_REGEX.containsMatchIn(raw) ||
                NEW_TASK_MARKER_REGEX.containsMatchIn(raw)

            val ownerOnly = owner != null && !hasAction && deadline == null && window == null &&
                location == null && materials == null && pickup == null

            if (hasAction) {
                val title = buildTitle(raw, deadline, window, location, owner, materials, pickup)
                val infoHeading = title != null && INFO_HEADING_REGEX.containsMatchIn(title.title)
                val shouldCreate = title != null && !infoHeading &&
                    (hasSignal || standaloneImperativeAllowed(title.title))
                if (!shouldCreate || title == null) {
                    // Action-like but not a task (e.g. "报名已结束"), or no usable title.
                    continue
                }

                val newDraft = TaskDraft()
                val effectiveOwner = owner ?: pendingOwner
                if (effectiveOwner != null) {
                    newDraft.owner = effectiveOwner.value
                    newDraft.ownerEvidence = effectiveOwner.evidence
                }
                pendingOwner = null
                newDraft.title = title
                applyChunk(newDraft, deadline, window, location, materials, pickup, isNewTask = true)
                drafts.add(newDraft)
                current = newDraft
            } else {
                if (ownerOnly) {
                    pendingOwner = owner
                    continue
                }
                val draft = current
                if (draft != null) {
                    applyChunk(draft, deadline, window, location, materials, pickup, isNewTask = false)
                }
                // Support data before the first task is ignored: there is no task to attach it to,
                // and inventing one would violate "do not turn everything into a task".
            }
        }
        return drafts.mapNotNull { finalize(it) }
    }

    private fun applyChunk(
        draft: TaskDraft,
        deadline: DeadlineParse?,
        window: WindowSyntax?,
        location: LocationMatch?,
        materials: MaterialsParse?,
        pickup: PickupMatch?,
        isNewTask: Boolean,
    ) {
        if (deadline != null && (isNewTask || draft.deadline == null)) draft.deadline = deadline
        if (window != null && (isNewTask || draft.window == null)) draft.window = window
        if (location != null && (isNewTask || draft.location == null)) draft.location = location
        if (materials != null) {
            for (item in materials.items) {
                if (item !in draft.materials) draft.materials.add(item)
            }
            if (draft.materialsEvidence == null) draft.materialsEvidence = materials.phrase
        }
        if (pickup != null && draft.pickup == null) draft.pickup = pickup
    }

    private fun finalize(draft: TaskDraft): Candidate? {
        val title = draft.title ?: return null
        val evidence = LinkedHashMap<String, String>()
        val titleEvidence = capEvidence(title.evidence)
        if (titleEvidence.isEmpty()) return null
        evidence["title"] = titleEvidence

        val needs = LinkedHashSet<String>()
        var sourceNeeded = false
        var deadlineNeeded = false
        var windowNeeded = false

        val d = draft.deadline
        if (d != null) {
            evidence["deadline"] = capEvidence(d.text)
            if (d.resolved == null) {
                deadlineNeeded = true
                if (d.needsSourceSentAt) sourceNeeded = true
            } else if (d.ambiguous) {
                deadlineNeeded = true
            }
        }

        var windowStart: LocalDateTime? = null
        var windowEnd: LocalDateTime? = null
        val w = draft.window
        if (w != null) {
            evidence["window"] = capEvidence(w.rangeText)
            val resolved = resolveWindow(w, d?.resolved)
            windowStart = resolved.start
            windowEnd = resolved.end
            if (resolved.needsConfirmation) windowNeeded = true
            if (resolved.needsSource) sourceNeeded = true
        }

        val location = draft.location
        if (location != null) evidence["location"] = capEvidence(location.value)
        val materials = draft.materials.distinct()
        if (materials.isNotEmpty() && draft.materialsEvidence != null) {
            evidence["materials"] = capEvidence(draft.materialsEvidence!!)
        }
        if (draft.owner != "我" && draft.ownerEvidence != null) {
            evidence["owner"] = capEvidence(draft.ownerEvidence!!)
        }
        draft.pickup?.let { evidence["pickupCode"] = capEvidence(it.phrase) }

        // Defensive grounding: only verbatim substrings may reach the response.
        evidence.entries.removeIf { (_, value) -> value.isEmpty() || !originalText.contains(value) }
        if (!evidence.containsKey("title")) return null

        if (sourceNeeded) needs.add("sourceSentAt")
        if (deadlineNeeded) needs.add("deadline")
        if (windowNeeded) needs.add("window")

        val deadlineStr = d?.resolved?.format(outFormat)
        val precision = if (d == null || d.resolved == null) DeadlinePrecision.NONE else d.precision

        return Candidate(
            candidateId = "",
            title = title.title,
            owner = draft.owner,
            deadline = deadlineStr,
            deadlineText = d?.text,
            deadlinePrecision = precision,
            windowStart = windowStart?.format(outFormat),
            windowEnd = windowEnd?.format(outFormat),
            location = location?.value,
            materials = materials,
            evidence = evidence,
            needsConfirmation = needs.toList(),
            action = "create",
        )
    }

    private fun capEvidence(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.length <= 500) trimmed else trimmed.take(500).trim()
    }

    // ---------------------------------------------------------------------------------------------
    // Chunking
    // ---------------------------------------------------------------------------------------------

    private fun splitChunks(text: String): List<TextChunk> {
        val result = ArrayList<TextChunk>()
        var segmentStart = 0
        fun addSegment(from: Int, to: Int) {
            var s = from
            var e = to
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            if (s < e) result.add(TextChunk(text.substring(s, e), s, e))
        }
        for (m in CHUNK_DELIMITER_REGEX.findAll(text)) {
            addSegment(segmentStart, m.range.first)
            segmentStart = m.range.last + 1
        }
        addSegment(segmentStart, text.length)
        return result
    }

    // ---------------------------------------------------------------------------------------------
    // Dates, times, deadlines
    // ---------------------------------------------------------------------------------------------

    private fun validDate(date: LocalDate): Boolean = date.year in 2000..2100

    private fun resolveDayToken(match: MatchResult): DayToken? {
        val start = match.range.first
        val end = match.range.last + 1
        val g = match.groupValues

        val isoYear = g[1].toIntOrNull()
        if (isoYear != null) {
            val month = g[2].toIntOrNull() ?: return null
            val day = g[3].toIntOrNull() ?: return null
            val date = runCatching { LocalDate.of(isoYear, month, day) }.getOrNull() ?: return null
            if (!validDate(date)) return null
            return DayToken(start, end, date, requiresSource = false)
        }

        val month = g[4].toIntOrNull()
        if (month != null) {
            val day = g[5].toIntOrNull() ?: return null
            val reference = ctx.sourceDate ?: ctx.capturedAt.toLocalDate()
            var date = runCatching { LocalDate.of(reference.year, month, day) }.getOrNull() ?: return null
            // "1月5日" mentioned in a late-December message most likely refers to next year.
            if (ctx.sourceDate != null && date.isBefore(reference.minusDays(180))) {
                date = runCatching { date.plusYears(1) }.getOrNull() ?: return null
            }
            if (!validDate(date)) return null
            return DayToken(start, end, date, requiresSource = false)
        }

        val relative = g[6]
        if (relative.isNotEmpty()) {
            val anchor = ctx.sourceDate
            val implied = when (relative) {
                "今晚", "明晚" -> "晚上"
                "明早" -> "早上"
                else -> null
            }
            if (anchor == null) return DayToken(start, end, null, requiresSource = true, impliedPeriod = implied)
            val offset = when (relative) {
                "今天", "今晚" -> 0L
                "明天", "明早", "明晚" -> 1L
                "后天" -> 2L
                "大后天" -> 3L
                else -> return null
            }
            val date = anchor.plusDays(offset)
            if (!validDate(date)) return null
            return DayToken(start, end, date, requiresSource = false, impliedPeriod = implied)
        }

        val weekdayChar = g[8]
        if (weekdayChar.isNotEmpty()) {
            val anchor = ctx.sourceDate ?: return DayToken(start, end, null, requiresSource = true)
            val target = when (weekdayChar) {
                "一" -> 1
                "二" -> 2
                "三" -> 3
                "四" -> 4
                "五" -> 5
                "六" -> 6
                else -> 7
            }
            val prefix = when (g[7]) {
                "下个" -> "下"
                "这个" -> "这"
                "上个" -> "上"
                else -> g[7]
            }
            val monday = anchor.minusDays((anchor.dayOfWeek.value - 1).toLong())
            val date = when (prefix) {
                "" -> anchor.plusDays(((target - anchor.dayOfWeek.value) + 7) % 7L)
                "本", "这" -> monday.plusDays((target - 1).toLong())
                "下" -> monday.plusWeeks(1).plusDays((target - 1).toLong())
                "下下" -> monday.plusWeeks(2).plusDays((target - 1).toLong())
                "上" -> monday.minusWeeks(1).plusDays((target - 1).toLong())
                else -> return null
            }
            if (!validDate(date)) return null
            return DayToken(start, end, date, requiresSource = false)
        }
        return null
    }

    private fun findTimeTokens(chunk: String): List<RawTimeToken> {
        val result = ArrayList<RawTimeToken>()
        for (m in COLON_TIME_REGEX.findAll(chunk)) {
            val hour = m.groupValues[2].toIntOrNull() ?: continue
            val minute = m.groupValues[3].toIntOrNull() ?: continue
            if (hour !in 0..23 || minute !in 0..59) continue
            result.add(
                RawTimeToken(
                    start = m.range.first,
                    end = m.range.last + 1,
                    hour = hour,
                    minute = minute,
                    period = m.groupValues[1].takeIf { it.isNotEmpty() },
                    isChinesePoint = false,
                ),
            )
        }
        for (m in DIAN_TIME_REGEX.findAll(chunk)) {
            val hour = m.groupValues[2].toIntOrNull() ?: continue
            val minute = when {
                m.groupValues[3] == "半" -> 30
                m.groupValues[4].isNotEmpty() -> m.groupValues[4].toIntOrNull() ?: continue
                else -> 0
            }
            if (hour !in 0..23 || minute !in 0..59) continue
            result.add(
                RawTimeToken(
                    start = m.range.first,
                    end = m.range.last + 1,
                    hour = hour,
                    minute = minute,
                    period = m.groupValues[1].takeIf { it.isNotEmpty() },
                    isChinesePoint = true,
                ),
            )
        }
        result.sortBy { it.start }
        return result
    }

    private fun adjustHour(hour: Int, period: String?): Int? {
        if (hour !in 0..23) return null
        val adjusted = when (period) {
            null -> hour
            "凌晨" -> if (hour == 12) 0 else hour
            "早上", "早晨", "上午" -> hour
            "中午" -> if (hour in 1..10) hour + 12 else hour
            "下午", "傍晚" -> if (hour in 1..11) hour + 12 else hour
            "晚上", "夜里", "晚间" -> when {
                hour in 1..11 -> hour + 12
                hour == 12 -> 0
                else -> hour
            }
            else -> hour
        }
        return adjusted.takeIf { it in 0..23 }
    }

    private fun resolveTimeToken(token: RawTimeToken, impliedPeriod: String?): ResolvedTime? {
        val period = token.period ?: impliedPeriod
        val hour = adjustHour(token.hour, period) ?: return null
        val ambiguous = (token.isChinesePoint && token.period == null && impliedPeriod == null && token.hour in 1..11) ||
            (period in setOf("晚上", "夜里", "晚间") && token.hour == 12)
        return ResolvedTime(LocalTime.of(hour, token.minute), ambiguous)
    }

    private fun suffixEnd(chunk: String, tokenEnd: Int): Int {
        var i = tokenEnd
        while (i < chunk.length && chunk[i].isWhitespace()) i++
        if (i >= chunk.length) return tokenEnd
        val match = SUFFIX_REGEX.find(chunk.substring(i)) ?: return tokenEnd
        return i + match.range.last + 1
    }

    private fun parseDeadline(chunk: String, excluded: List<Span>): DeadlineParse? {
        fun blocked(start: Int, end: Int): Boolean = excluded.any { start < it.end && end > it.start }

        val dates = DATE_TOKEN_REGEX.findAll(chunk).mapNotNull { resolveDayToken(it) }
            .filter { !blocked(it.start, it.end) }
            .toList()
        val times = findTimeTokens(chunk).filter { !blocked(it.start, it.end) }

        data class DeadlineCandidate(
            val start: Int,
            val date: DayToken?,
            val time: RawTimeToken?,
            val suffixEnd: Int,
            val score: Int,
        )

        val candidates = ArrayList<DeadlineCandidate>()
        val usedTimes = HashSet<Int>()
        for (d in dates) {
            var chosenTime: RawTimeToken? = null
            var chosenIndex = -1
            for ((index, t) in times.withIndex()) {
                if (t.start < d.end) continue
                val gap = chunk.substring(d.end, t.start)
                if (GAP_REGEX.matches(gap)) {
                    chosenTime = t
                    chosenIndex = index
                    break
                }
            }
            if (chosenTime != null) usedTimes.add(chosenIndex)
            val tokenEnd = chosenTime?.end ?: d.end
            val sEnd = suffixEnd(chunk, tokenEnd)
            val score = 3 + (if (chosenTime != null) 5 else 0) + (if (sEnd > tokenEnd) 8 else 0)
            candidates.add(DeadlineCandidate(d.start, d, chosenTime, sEnd, score))
        }
        for ((index, t) in times.withIndex()) {
            if (index in usedTimes) continue
            val sEnd = suffixEnd(chunk, t.end)
            val score = 1 + (if (sEnd > t.end) 8 else 0)
            candidates.add(DeadlineCandidate(t.start, null, t, sEnd, score))
        }
        if (candidates.isEmpty()) return null
        val best = candidates.maxWithOrNull(compareBy<DeadlineCandidate> { it.score }.thenBy { -it.start })
            ?: return null

        val text = chunk.substring(best.start, best.suffixEnd)
        val date = best.date
        val time = best.time

        if (date != null) {
            val resolvedDate = date.date
            if (resolvedDate == null) {
                return DeadlineParse(
                    start = best.start,
                    end = best.suffixEnd,
                    text = text,
                    resolved = null,
                    precision = DeadlinePrecision.NONE,
                    needsSourceSentAt = date.requiresSource,
                    ambiguous = false,
                )
            }
            if (time == null) {
                val deadline = resolvedDate.atTime(23, 59, 0)
                return DeadlineParse(
                    start = best.start,
                    end = best.suffixEnd,
                    text = text,
                    resolved = deadline,
                    precision = DeadlinePrecision.DATE,
                    needsSourceSentAt = false,
                    ambiguous = false,
                )
            }
            val resolvedTime = resolveTimeToken(time, date.impliedPeriod)
            if (resolvedTime == null) {
                return DeadlineParse(best.start, best.suffixEnd, text, null, DeadlinePrecision.NONE, false, true)
            }
            val deadline = LocalDateTime.of(resolvedDate, resolvedTime.time)
            return DeadlineParse(
                start = best.start,
                end = best.suffixEnd,
                text = text,
                resolved = deadline,
                precision = DeadlinePrecision.DATE_TIME,
                needsSourceSentAt = false,
                ambiguous = resolvedTime.ambiguous,
            )
        }

        // Time-only deadline: the day is not stated. Anchor to the message's sent date when known,
        // and flag the field for confirmation; otherwise leave it unresolved.
        val timeOnly = time ?: return null
        val resolvedTime = resolveTimeToken(timeOnly, null)
        if (resolvedTime == null) {
            return DeadlineParse(best.start, best.suffixEnd, text, null, DeadlinePrecision.NONE, false, true)
        }
        val sourceDate = ctx.sourceDate
            ?: return DeadlineParse(
                start = best.start,
                end = best.suffixEnd,
                text = text,
                resolved = null,
                precision = DeadlinePrecision.NONE,
                needsSourceSentAt = true,
                ambiguous = false,
            )
        val deadline = LocalDateTime.of(sourceDate, resolvedTime.time)
        return DeadlineParse(
            start = best.start,
            end = best.suffixEnd,
            text = text,
            resolved = deadline,
            precision = DeadlinePrecision.DATE_TIME,
            needsSourceSentAt = false,
            ambiguous = true,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Window (办理时段)
    // ---------------------------------------------------------------------------------------------

    private fun parseWindowSyntax(chunk: String): WindowSyntax? {
        val colon = COLON_RANGE_REGEX.find(chunk)
        val dian = DIAN_RANGE_REGEX.find(chunk)
        val picked: Pair<Boolean, MatchResult> = listOfNotNull(
            colon?.let { false to it },
            dian?.let { true to it },
        ).minByOrNull { it.second.range.first } ?: return null

        val isDian = picked.first
        val m = picked.second
        val g = m.groupValues
        val startTime: LocalTime
        val endTime: LocalTime
        val ambiguous: Boolean
        if (!isDian) {
            val h1 = g[2].toIntOrNull() ?: return null
            val m1 = g[3].toIntOrNull() ?: return null
            val h2 = g[5].toIntOrNull() ?: return null
            val m2 = g[6].toIntOrNull() ?: return null
            if (h1 !in 0..23 || h2 !in 0..23 || m1 !in 0..59 || m2 !in 0..59) return null
            val a1 = adjustHour(h1, g[1].takeIf { it.isNotEmpty() }) ?: return null
            val a2 = adjustHour(h2, g[4].takeIf { it.isNotEmpty() }) ?: return null
            startTime = LocalTime.of(a1, m1)
            endTime = LocalTime.of(a2, m2)
            ambiguous = false
        } else {
            val h1 = g[2].toIntOrNull() ?: return null
            val h2 = g[6].toIntOrNull() ?: return null
            val m1 = if (g[3] == "半") 30 else (g[4].toIntOrNull() ?: 0)
            val m2 = if (g[7] == "半") 30 else (g[8].toIntOrNull() ?: 0)
            if (h1 !in 0..23 || h2 !in 0..23 || m1 !in 0..59 || m2 !in 0..59) return null
            val p1 = g[1].takeIf { it.isNotEmpty() }
            val p2 = g[5].takeIf { it.isNotEmpty() }
            val a1 = adjustHour(h1, p1) ?: return null
            val a2 = adjustHour(h2, p2) ?: return null
            startTime = LocalTime.of(a1, m1)
            endTime = LocalTime.of(a2, m2)
            ambiguous = (p1 == null && h1 in 1..11) || (p2 == null && h2 in 1..11)
        }

        val rangeStart = m.range.first
        val rangeEnd = m.range.last + 1
        val rangeText = chunk.substring(rangeStart, rangeEnd)

        // Optional day directly before the range ("周四 16:00–17:00", "明天下午 3 点至 4 点").
        var prefixProbeEnd = rangeStart
        while (prefixProbeEnd > 0 && chunk[prefixProbeEnd - 1].isWhitespace()) prefixProbeEnd--
        if (prefixProbeEnd > 0 && chunk[prefixProbeEnd - 1] == '的') prefixProbeEnd--
        while (prefixProbeEnd > 0 && chunk[prefixProbeEnd - 1].isWhitespace()) prefixProbeEnd--
        var datePrefix: DayToken? = null
        var occupiedStart = rangeStart
        if (prefixProbeEnd > 0) {
            val prefixText = chunk.substring(0, prefixProbeEnd)
            for (dm in DATE_TOKEN_REGEX.findAll(prefixText)) {
                if (dm.range.last + 1 == prefixProbeEnd) {
                    val token = resolveDayToken(dm)
                    if (token != null) {
                        datePrefix = token
                        occupiedStart = token.start
                    }
                    break
                }
            }
        }

        return WindowSyntax(
            occupiedStart = occupiedStart,
            occupiedEnd = rangeEnd,
            rangeText = rangeText,
            startTime = startTime,
            endTime = endTime,
            datePrefix = datePrefix,
            ambiguousHour = ambiguous,
        )
    }

    private fun resolveWindow(window: WindowSyntax, deadline: LocalDateTime?): WindowResolution {
        val prefix = window.datePrefix
        val date: LocalDate?
        var needsSource = false
        var needsConfirmation = window.ambiguousHour
        when {
            prefix != null -> {
                date = prefix.date
                if (date == null) {
                    needsSource = prefix.requiresSource
                    return WindowResolution(null, null, needsConfirmation = true, needsSource = needsSource)
                }
            }
            deadline != null -> {
                date = deadline.toLocalDate()
            }
            ctx.sourceDate != null -> {
                date = ctx.sourceDate
                needsConfirmation = true
            }
            else -> {
                return WindowResolution(null, null, needsConfirmation = true, needsSource = true)
            }
        }
        if (date == null || !validDate(date)) {
            return WindowResolution(null, null, needsConfirmation = true, needsSource = needsSource)
        }
        if (!window.endTime.isAfter(window.startTime)) {
            return WindowResolution(null, null, needsConfirmation = true, needsSource = needsSource)
        }
        return WindowResolution(
            start = LocalDateTime.of(date, window.startTime),
            end = LocalDateTime.of(date, window.endTime),
            needsConfirmation = needsConfirmation,
            needsSource = false,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Location
    // ---------------------------------------------------------------------------------------------

    private fun parseLocation(chunk: String, excluded: List<Span> = emptyList()): LocationMatch? {
        val candidates = ArrayList<LocationMatch>()

        // A. Explicit label: 地点：B203 / 集合地点：图书馆
        for (m in LABELLED_LOCATION_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value.trim().trimEnd('，', ',', '。', '；', ';', '、')
            if (raw.isEmpty()) continue
            val evidenceStart = group.range.first
            val evidenceEnd = evidenceStart + raw.length
            var removeEnd = expandLocationTail(chunk, evidenceEnd)
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = m.range.first,
                    removeEnd = removeEnd,
                    priority = 100,
                ),
            )
        }

        // B. Room / building codes with a Latin prefix: B203, A101, B-203.
        for (m in ROOM_CODE_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value
            val evidenceStart = group.range.first
            val evidenceEnd = group.range.last + 1
            val prep = PREP_AT_END_REGEX.find(chunk.substring(0, evidenceStart))
            val removeStart = if (prep != null) prep.range.first else evidenceStart
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = removeStart,
                    removeEnd = expandLocationTail(chunk, evidenceEnd),
                    priority = 80,
                ),
            )
        }

        // C1. Preposition + place ending with a place suffix: 到菜鸟驿站 / 在图书馆 / 到行政楼 302
        for (m in PREP_PLACE_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value.trim()
            if (raw.isEmpty()) continue
            val evidenceStart = group.range.first
            val evidenceEnd = evidenceStart + raw.length
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = m.range.first,
                    removeEnd = expandLocationTail(chunk, m.range.last + 1),
                    priority = 65,
                ),
            )
        }

        // C2. Preposition + numeric room with explicit suffix: 到 305 办公室 / 到 B203 窗口.
        for (m in PREP_NUMERIC_ROOM_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value.trim()
            if (raw.isEmpty()) continue
            val evidenceStart = group.range.first
            val evidenceEnd = evidenceStart + raw.length
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = m.range.first,
                    removeEnd = m.range.last + 1,
                    priority = 85,
                ),
            )
        }

        // C3. Standalone well-known POI: 图书馆 / 菜鸟驿站 / 一食堂.
        for (m in STANDALONE_POI_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value.trim()
            if (raw.isEmpty()) continue
            val evidenceStart = group.range.first
            val evidenceEnd = evidenceStart + raw.length
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = evidenceStart,
                    removeEnd = expandLocationTail(chunk, evidenceEnd),
                    priority = 40,
                ),
            )
        }

        // C4. "3号楼 203" style.
        for (m in NUMBERED_BUILDING_REGEX.findAll(chunk)) {
            val group = m.groups[1] ?: continue
            val raw = group.value.trim()
            if (raw.isEmpty()) continue
            val evidenceStart = group.range.first
            val evidenceEnd = evidenceStart + raw.length
            candidates.add(
                LocationMatch(
                    value = raw,
                    evidenceStart = evidenceStart,
                    evidenceEnd = evidenceEnd,
                    removeStart = evidenceStart,
                    removeEnd = m.range.last + 1,
                    priority = 70,
                ),
            )
        }

        // Prefer the most explicit source, then the earliest occurrence. Candidates overlapping the
        // deadline/window/pickup code are never locations.
        return candidates
            .filterNot { candidate ->
                excluded.any { candidate.evidenceStart < it.end && candidate.evidenceEnd > it.start }
            }
            .sortedWith(compareByDescending<LocationMatch> { it.priority }.thenBy { it.evidenceStart })
            .firstOrNull()
    }

    private fun expandLocationTail(chunk: String, end: Int): Int {
        val m = LOCATION_TAIL_REGEX.find(chunk.substring(end)) ?: return end
        return end + m.range.last + 1
    }

    // ---------------------------------------------------------------------------------------------
    // Owner
    // ---------------------------------------------------------------------------------------------

    private fun ownerMatch(raw: String, start: Int, end: Int): OwnerMatch? {
        val value = normalizeOwner(raw)
        if (value.isEmpty()) return null
        return OwnerMatch(value, raw, start, end)
    }

    private fun normalizeOwner(raw: String): String {
        var s = raw.trim()
        if (s == "本人") return "我"
        if (s in GROUP_PRONOUNS) return "全员"
        // "各组长" must become "组长", not "长" (which a naive longest-prefix strip of "各组"
        // would produce). Pick the prefix whose remainder is itself a known role word.
        for (prefix in OWNER_PREFIXES) {
            if (!s.startsWith(prefix) || s.length <= prefix.length) continue
            val candidate = s.removePrefix(prefix).let {
                if (it.length >= 3 && it.endsWith("们")) it.dropLast(1) else it
            }
            if (candidate in ROLE_WORD_SET) {
                s = candidate
                break
            }
        }
        if (s.length >= 3 && s.endsWith("们")) s = s.dropLast(1)
        if (s in GROUP_PRONOUNS) return "全员"
        return s.trim()
    }

    private fun parseOwner(chunk: String): OwnerMatch? {
        // 1. "请各组长" / "由各组长" / "通知各组长" / "要求各班班长" ...
        ROLE_VOCATIVE_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            return ownerMatch(group.value, group.range.first, group.range.last + 1)
        }
        // 2. "请大家" / "请各位" / "请全员"
        PRONOUN_VOCATIVE_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            return ownerMatch(group.value, group.range.first, group.range.last + 1)
        }
        // 3. "由张三负责" / "由各组长负责"
        OWNER_RESPONSIBLE_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            if (group.value !in setOf("大家", "各位", "我们")) {
                return ownerMatch(group.value, group.range.first, group.range.last + 1)
            }
        }
        // 4. Role subject at the start of a clause: "组员周五前交电子版"
        ROLE_SUBJECT_START_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            val rest = chunk.substring(m.range.last + 1).trimStart(' ', '，', ',', '：', ':')
            val headerLike = ROLE_HEADER_FOLLOW_REGEX.containsMatchIn(rest)
            if (!headerLike) {
                val owner = ownerMatch(group.value, group.range.first, group.range.last + 1)
                if (owner != null) return owner
            }
        }
        // OCR 常把“各组长”读成“诸格组长”“名组长”等。角色词仍在原句里时按角色归属，
        // 交给客户端选择“是我的 / 先放着”，避免把别人的事默认算成本人的任务。
        for (role in listOf("组长", "班长", "学委", "班委", "组员")) {
            val index = chunk.indexOf(role)
            if (index >= 0) {
                return ownerMatch(role, index, index + role.length)
            }
        }
        // 5. Generic "请张三..." (a name followed by a date/action).
        GENERIC_QING_NAME_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            val raw = group.value
            if (isNameCandidate(raw)) {
                val owner = ownerMatch(raw, group.range.first, group.range.last + 1)
                if (owner != null) return owner
            }
        }
        // 6. Explicit first person: "我明天要交表" / "本人周五前..."
        EXPLICIT_SELF_REGEX.find(chunk)?.let { m ->
            val group = m.groups[1] ?: return@let
            return ownerMatch(group.value, group.range.first, group.range.last + 1)
        }
        return null
    }

    private fun isNameCandidate(raw: String): Boolean {
        if (raw.length !in 2..4) return false
        if (raw in NAME_DENY_SET) return false
        // Reject pure role phrases ("各组长", "全体同学") which the role patterns above already
        // cover; names with a role suffix ("王老师") are still valid owners.
        if (ROLE_ONLY_REGEX.matches(raw)) return false
        if (RELATIVE_DAY_REGEX_RULES.containsMatchIn(raw)) return false
        if (raw.first() in NAME_DENY_START) return false
        if (DATE_TOKEN_REGEX.containsMatchIn(raw)) return false
        if (raw.endsWith("的") || raw.endsWith("地") || raw.endsWith("得")) return false
        return true
    }

    // ---------------------------------------------------------------------------------------------
    // Materials & pickup codes
    // ---------------------------------------------------------------------------------------------

    private fun parseMaterials(chunk: String): MaterialsParse? {
        val items = LinkedHashSet<String>()
        val spans = ArrayList<Span>()
        var phrase: String? = null
        var searchFrom = 0
        while (searchFrom < chunk.length) {
            val m = MATERIAL_TRIGGER_REGEX.find(chunk, searchFrom) ?: break
            val triggerStart = m.range.first
            val triggerEnd = m.range.last + 1
            val trigger = m.value
            val rest = chunk.substring(triggerEnd)
            val stop = MATERIAL_STOP_REGEX.find(rest)
            var objEnd = if (stop == null) chunk.length else triggerEnd + stop.range.first
            while (objEnd > triggerEnd && chunk[objEnd - 1].isWhitespace()) objEnd--
            val obj = chunk.substring(triggerEnd, objEnd).trim()
            if (obj.isEmpty()) {
                searchFrom = triggerEnd
                continue
            }
            val before = chunk.substring(maxOf(0, triggerStart - 8), triggerStart)
            val cue = CUE_BEFORE_REGEX.containsMatchIn(before)
            val atStart = chunk.substring(0, triggerStart).isBlank()
            val multi = trigger in MULTI_MATERIAL_TRIGGERS
            if (!(cue || atStart || multi)) {
                searchFrom = triggerEnd
                continue
            }
            for (rawItem in obj.split(MATERIAL_ITEM_SPLIT_REGEX)) {
                val item = cleanMaterialItem(rawItem)
                if (item.isNotEmpty()) items.add(item)
            }
            spans.add(Span(triggerStart, objEnd))
            if (phrase == null) phrase = chunk.substring(triggerStart, objEnd).trim()
            searchFrom = if (objEnd < chunk.length) objEnd + 1 else chunk.length
        }
        val finalPhrase = phrase ?: return null
        if (items.isEmpty()) return null
        return MaterialsParse(items.toList(), finalPhrase, spans)
    }

    private fun cleanMaterialItem(raw: String): String {
        var s = raw.trim().trim('，', ',', '。', '；', ';', '！', '!', '？', '?', '、', '：', ':')
        for (prefix in MATERIAL_ITEM_PREFIXES) {
            if (s.startsWith(prefix) && s.length > prefix.length) {
                s = s.removePrefix(prefix).trim()
                break
            }
        }
        s = s.replace(Regex("(?:等材料|等物品|等证件|等东西|等资料|等等|之类|等)$"), "").trim()
        if (s.length > 60) return ""
        return s
    }

    private fun parsePickup(chunk: String): PickupMatch? {
        val m = PICKUP_REGEX.find(chunk) ?: return null
        val phrase = m.value.trim()
        if (phrase.isEmpty()) return null
        val before = chunk.substring(0, m.range.first)
        val lead = PICKUP_LEAD_REGEX.find(before)
        val removeStart = if (lead != null) lead.range.first else m.range.first
        return PickupMatch(phrase, removeStart, m.range.last + 1)
    }

    // ---------------------------------------------------------------------------------------------
    // Action detection & title construction
    // ---------------------------------------------------------------------------------------------

    private fun detectAction(
        chunk: String,
        deadline: DeadlineParse?,
        window: WindowSyntax?,
        location: LocationMatch?,
        owner: OwnerMatch?,
        materials: MaterialsParse?,
        pickup: PickupMatch?,
    ): MatchResult? {
        val spans = ArrayList<Span>()
        deadline?.let { spans.add(Span(it.start, it.end)) }
        window?.let { spans.add(Span(it.occupiedStart, it.occupiedEnd)) }
        location?.let { spans.add(Span(it.removeStart, it.removeEnd)) }
        owner?.let { spans.add(Span(it.evidenceStart, it.evidenceEnd)) }
        materials?.let { spans.addAll(it.spans) }
        pickup?.let { spans.add(Span(it.removeStart, it.removeEnd)) }
        val masked = maskSpans(chunk, spans)
        return ACTION_REGEX.find(masked)
    }

    private fun maskSpans(chunk: String, spans: List<Span>): String {
        val chars = chunk.toCharArray()
        for (span in spans) {
            for (i in maxOf(0, span.start) until minOf(chars.size, span.end)) {
                chars[i] = '\u0001'
            }
        }
        return String(chars)
    }

    private fun standaloneImperativeAllowed(title: String): Boolean {
        if (title.length > 24) return false
        if (INFORMATIONAL_TITLE_REGEX.containsMatchIn(title)) return false
        val m = ACTION_REGEX.find(title) ?: return false
        return m.range.first <= 2
    }

    private fun buildTitle(
        chunk: String,
        deadline: DeadlineParse?,
        window: WindowSyntax?,
        location: LocationMatch?,
        owner: OwnerMatch?,
        materials: MaterialsParse?,
        pickup: PickupMatch?,
    ): TitleResult? {
        val spans = ArrayList<Span>()
        deadline?.let { spans.add(Span(it.start, it.end)) }
        window?.let { spans.add(Span(it.occupiedStart, it.occupiedEnd)) }
        location?.let { spans.add(Span(it.removeStart, it.removeEnd)) }
        owner?.let { spans.add(Span(it.evidenceStart, it.evidenceEnd)) }
        materials?.let { spans.addAll(it.spans) }
        pickup?.let { spans.add(Span(it.removeStart, it.removeEnd)) }

        val masked = maskSpansForTitle(chunk, spans)
        var s = masked.replace(whitespace, " ").trim()
        s = stripLeadingNoise(s)

        var title: String
        val ba = BA_REGEX.find(s)
        if (ba != null) {
            val obj = ba.groupValues[1].trim()
            val verb = ba.groupValues[2]
            title = (verb + obj).trim()
        } else {
            title = s
        }

        title = stripLeadingNoise(title)
        title = title.replace(TRAILING_PARTICLES_REGEX, "").trim()
        title = title.trim { it.isWhitespace() || it in TITLE_TRIM_CHARS }
        title = title.replace(Regex("^[把将]\\s*"), "").trim()
        title = title.replace(Regex("^(?:并且|并|且|同时|然后|接着)\\s*"), "").trim()
        title = title.replace(whitespace, " ").trim()
        if (title.isEmpty()) return null

        if (title.length > MAX_RULES_TITLE_CHARS) {
            val action = ACTION_REGEX.find(title)
            title = if (action != null) title.substring(action.range.first) else title
            if (title.length > MAX_RULES_TITLE_CHARS) title = title.take(MAX_RULES_TITLE_CHARS).trim()
            title = title.trimEnd { it.isWhitespace() || it in TITLE_TRIM_CHARS }
        }
        if (title.isEmpty()) return null

        var evidence: String
        if (chunk.contains(title)) {
            evidence = title
        } else {
            val baIndex = chunk.indexOf("把").takeIf { it >= 0 } ?: chunk.indexOf("将").takeIf { it >= 0 }
            evidence = if (baIndex != null) chunk.substring(baIndex) else chunk
            evidence = evidence.trim().trimEnd { it in TITLE_TRIM_CHARS }
        }
        if (evidence.isEmpty() || !chunk.contains(evidence)) evidence = chunk
        return TitleResult(title, evidence)
    }

    private fun maskSpansForTitle(chunk: String, spans: List<Span>): String {
        val chars = chunk.toCharArray()
        for (span in spans) {
            for (i in maxOf(0, span.start) until minOf(chars.size, span.end)) chars[i] = ' '
        }
        return String(chars)
    }

    private fun stripLeadingNoise(input: String): String {
        var s = input.trim()
        var changed = true
        var guard = 0
        while (changed && guard++ < 12) {
            changed = false
            for (regex in LEADING_NOISE_REGEXES) {
                val m = regex.find(s) ?: continue
                if (m.range.first == 0 && m.value.isNotEmpty()) {
                    s = s.substring(m.range.last + 1).trimStart()
                    changed = true
                    break
                }
            }
        }
        return s.trim()
    }

    private companion object {
        const val MAX_RULES_TITLE_CHARS = 60

        val CHUNK_DELIMITER_REGEX = Regex("[，,；;。！？!?\\r\\n]+")

        // Groups: 1=isoYear, 2=isoMonth, 3=isoDay, 4=month, 5=day, 6=relative, 7=weekPrefix, 8=weekDay
        val DATE_TOKEN_REGEX = Regex(
            "(?<!每)(?:(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})" +
                "|(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?" +
                "|(大后天|后天|明天|今天|今晚|明早|明晚)" +
                "|(下下|下个|下|本|这个|这|上个|上)?(?:周|星期|礼拜)([一二三四五六日天]))",
        )
        val RELATIVE_DAY_REGEX_RULES = Regex("(今天|明天|后天|大后天|今晚|明早|明晚|周[一二三四五六日天]|星期|礼拜)") // used by name filter
        val GAP_REGEX = Regex("^[\\sT的]{0,3}$")
        val SUFFIX_REGEX = Regex("^(?:之前|以前|前(?!往|期|面|端|台|进|排|辈|夕)|截止|为止)")

        // Groups: 1=period, 2=hour, 3=minute
        val COLON_TIME_REGEX = Regex(
            "(?<!\\d)(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)?\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?!\\d)",
        )

        // Groups: 1=period, 2=hour, 3=half, 4=minute
        val DIAN_TIME_REGEX = Regex(
            "(?<!\\d)(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)?\\s*(\\d{1,2})\\s*[点时](?:\\s*(半)|(\\d{1,2})\\s*分?)?",
        )

        // Groups: 1=p1, 2=h1, 3=m1, 4=p2, 5=h2, 6=m2
        val COLON_RANGE_REGEX = Regex(
            "(?<!\\d)(?:(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)\\s*)?(\\d{1,2})\\s*[:：]\\s*(\\d{2})" +
                "\\s*(?:-|–|—|－|~|～|至|到)\\s*" +
                "(?:(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)\\s*)?(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?!\\d)",
        )

        // Groups: 1=p1, 2=h1, 3=half1, 4=m1, 5=p2, 6=h2, 7=half2, 8=m2
        val DIAN_RANGE_REGEX = Regex(
            "(?<!\\d)(?:(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)\\s*)?(\\d{1,2})\\s*[点时]" +
                "(?:\\s*(半)|(\\d{1,2})\\s*分?)?" +
                "\\s*(?:-|–|—|－|~|～|至|到)\\s*" +
                "(?:(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|晚间)\\s*)?(\\d{1,2})\\s*[点时]" +
                "(?:\\s*(半)|(\\d{1,2})\\s*分?)?",
        )

        // ---- Location ----
        val LABELLED_LOCATION_REGEX = Regex(
            "(?:地点|地址|位置|集合地点|办理地点|领取地点|面试地点|上课地点|活动地点)\\s*(?:[:：]|在|于|为)?\\s*([^\\s，,。；;！!？?\\n]{1,24})",
        )
        val ROOM_CODE_REGEX = Regex("(?<![A-Za-z0-9])([A-Za-z]{1,2}-?\\d{2,4}[A-Za-z]?)(?![A-Za-z0-9])")
        // Pure prepositions only. Compound verbs ("交到", "送到") stay outside the location span so
        // the action verb is not masked when detecting tasks (e.g. "把纸质版交到 B203").
        val PREP_WORDS = "前往|到达|到|去|至|在|于|往"
        val PLACE_SUFFIX = "教学楼|实验楼|宿舍楼|办公楼|综合楼|图书馆|活动中心|学生中心|服务中心|便民中心|快递点|菜鸟驿站|报告厅|会议室|活动室|服务台|办公室|实验室|教室|食堂|操场|广场|体育馆|驿站|中心|大厅|前台|窗口|门口|机房|公寓|宿舍|学院|校区|操场|馆|楼|站|室|厅"
        val PREP_PLACE_REGEX = Regex(
            "(?:$PREP_WORDS)\\s*[:：]?\\s*((?:\\p{IsHan}{1,7})(?:$PLACE_SUFFIX)(?:\\s*[A-Za-z]?\\d{1,4}(?:室|号)?)?)",
        )
        val PREP_NUMERIC_ROOM_REGEX = Regex(
            "(?:$PREP_WORDS)\\s*[:：]?\\s*((?:\\d{2,4}|[A-Za-z]{1,2}-?\\d{2,4})\\s*(?:办公室|教室|会议室|报告厅|大厅|活动室|窗口|楼|室|号))",
        )
        val STANDALONE_POI_REGEX = Regex(
            "((?:图书馆|菜鸟驿站|快递站|快递点|食堂|操场|体育馆|校医院|行政楼|教学楼|实验楼|宿舍楼|活动中心|学生中心|服务中心|报告厅|会议室|大礼堂|南门|北门|东门|西门|一食堂|二食堂|第一教学楼|第二教学楼|主楼|实验中心|教学楼)(?:\\s*[A-Za-z]?\\d{1,4}(?:室|号)?)?)",
        )
        val NUMBERED_BUILDING_REGEX = Regex("(?<!\\d)(\\d{1,2}\\s*号?楼(?:\\s*[A-Za-z]?\\d{2,4}(?:室|号)?)?)")
        val LOCATION_TAIL_REGEX = Regex("^\\s*(?:窗口|办公室|教室|大厅|前台|门口|会议室|报告厅|服务台|楼下|门口)")
        val PREP_AT_END_REGEX = Regex("(?:前往|到达|到|在|于|至|往|去|来)\\s*$")

        // ---- Owner ----
        val ROLE_WORDS = "组长|组员|组成员|班长|副班长|学习委员|学委|团支书|班主任|辅导员|老师|同学|队员|室友|负责人|部长|干事|主席|会长|队长|经理|同事|课代表|寝室长|宿舍长|成员|志愿者|工作人员"
        val ROLE_WORD_SET: Set<String> = ROLE_WORDS.split('|').toSet() + setOf("同学们", "老师们", "组员们", "组长们")
        val ROLE_PREFIX = "(?:各|各位|全体|所有|各班|各组|各寝室|各宿舍|每位|每个|全部)?"
        val ROLE_VOCATIVE_REGEX = Regex(
            "(?:(?<![申邀提有])请|由|让|通知|要求|提醒|麻烦)\\s*(${ROLE_PREFIX}(?:$ROLE_WORDS)们?)",
        )
        val PRONOUN_VOCATIVE_REGEX = Regex("(?<![申邀提有])请\\s*(各位|大家|全员|所有人|全体同学|全体成员)")
        val OWNER_RESPONSIBLE_REGEX = Regex("由\\s*([\\p{IsHan}A-Za-z0-9]{1,8}?)\\s*负责")
        val ROLE_SUBJECT_START_REGEX = Regex(
            "^\\s*(${ROLE_PREFIX}(?:$ROLE_WORDS)们?|各位|大家|全员|所有人)",
        )
        val ROLE_HEADER_FOLLOW_REGEX = Regex("^(?:通知|公告|发布|说|提醒|要求|布置|让|发通知|群里|群公告)")
        val GENERIC_QING_NAME_REGEX = Regex(
            "(?<![申邀提有])请\\s*([\\p{IsHan}]{2,4}?)(?=把|将|在|于|明天|今天|后天|大后天|今晚|明早|明晚|周|星期|礼拜|下个?|本|这|上|前|月|日|号|\\d|上午|下午|中午|晚上|早上|凌晨|准时|按时|尽快|务必|记得|负责|牵头|提交|交|归还|完成|参加|发|填|带|去|到|领|取|还|开|做|写|打印|上传|发送|核|确认|预约|扫码|报名|签|讨论)",
        )
        val EXPLICIT_SELF_REGEX = Regex(
            "(?:^|[，,；;。\\s])(我|本人)(?=\\s*(?:今天|明天|后天|大后天|今晚|明早|明晚|周|星期|礼拜|要|需|得|在|于|负责|来|去|\\d|上午|下午|晚上|早上))",
        )
        val ROLE_ONLY_REGEX = Regex("^${ROLE_PREFIX}(?:$ROLE_WORDS)们?$")
        val GROUP_PRONOUNS = setOf("大家", "各位", "全员", "所有人", "全体同学", "全体成员")
        val OWNER_PREFIXES = listOf("各位", "全体", "所有", "各班", "各组", "各寝室", "各宿舍", "每位", "每个", "全部", "各")
        val NAME_DENY_SET = setOf(
            "大家", "各位", "全员", "所有人", "全体同学", "全体成员", "同学们", "同学", "老师",
            "准时", "按时", "尽快", "务必", "记得", "提前", "注意", "需要", "麻烦", "及时",
            "一起", "统一", "认真", "严格", "所有", "全部", "相关", "明天", "今天", "后天",
            "上午", "下午", "晚上", "早上", "中午", "各位同学", "全体同学",
        )
        val NAME_DENY_START = "于在按把将从到对向给为要需得应须先再还也都请记别不可尽提准及并和与跟同让由被".toSet()

        // ---- Materials ----
        val MATERIAL_TRIGGER_REGEX = Regex("(?:带上|带好|带齐|带着|携带|带(?!领|队|班|动|头|来|去|回|路|状|鱼|宽)|备好|备齐)")
        val MATERIAL_STOP_REGEX = Regex("\\s*(?:到(?!期|达)|去|来|并|再|然后|参加|交给|上交|提交|交|办理|开会|集合|领取|取|归还|还|给|找)")
        val CUE_BEFORE_REGEX = Regex("(?:记得|别忘记?|不要忘记?|请(?:大家|各位|同学们)?|麻烦|劳烦|恳请|需要|需|要|还要|并|同时|且|务必|顺便|还有|以及|和|跟|让|要求|通知|大家|各位)\\s*$")
        val MULTI_MATERIAL_TRIGGERS = setOf("带上", "带好", "带齐", "带着", "携带", "备好", "备齐")
        val MATERIAL_ITEM_SPLIT_REGEX = Regex("\\s*(?:以及|还有|、|和|及|与|跟)\\s*")
        val MATERIAL_ITEM_PREFIXES = listOf("你的", "自己的", "本人的", "相关的", "所需的", "要用的", "必要的")

        // ---- Pickup code ----
        val PICKUP_REGEX = Regex("(?:取件码|取餐码|取货码|提货码|取件号)\\s*(?:[:：]|是|为)?\\s*([A-Za-z0-9][A-Za-z0-9\\-]{2,19})")
        val PICKUP_LEAD_REGEX = Regex("(?:凭|根据|按)\\s*$")

        // ---- Actions (non-material verbs) ----
        // Longer phrases come first. Single-character verbs carry lookarounds so that words like
        // 借用单 / 取件码 / 交通 / 还有 / 提交 are not mistaken for actions.
        val ACTION_WORDS = listOf(
            "还书", "还回", "还款", "还清", "还钥匙",
            "上交", "递交", "交表", "交材料", "交作业", "交费",
            "付款", "支付", "报到", "报销", "报备",
            "参加", "参与", "出席", "签到",
            "取快递", "拿快递",
            "填写", "填表", "填问卷", "完成", "发送", "发给", "上传", "下载",
            "复印", "扫描", "购买", "处理", "回复", "确认", "核对",
            "检查", "审核", "复核", "修改", "修订", "联系", "询问", "面签",
            "补考", "测试", "汇报", "展示", "复习", "预习", "值班",
            "打扫", "值日", "搬运", "邮寄", "寄送", "续借", "充值", "激活", "更新",
            "收拾", "整理", "准备", "选课", "退课", "请假", "签收", "盖章", "维修", "修理",
            "查成绩", "查资料", "查快递", "查邮件", "查一下", "查询", "查看", "查收",
        )
        val ACTION_NEGATED_WORDS = listOf(
            "归还(?!时间|地点|通知|已|结束|截止|完成|成功)",
            "提交(?!时间|截止|方式|入口|要求|说明|成功|已|结束|完成)",
            "报名(?!时间|截止|结束|须知|表|入口|链接|方式|地点|条件|要求|通知|费|成功|已|完成|流程)",
            "考试(?!时间|地点|安排|范围|大纲|通知|成绩|已|结束|完成|通过)",
            "开会(?!时间|地点|通知|已|结束|记录|纪要)",
            "集合(?!时间|地点|通知|已|结束|完毕)",
            "缴费(?!时间|截止|方式|标准|通知|入口|已|结束|完成|成功)",
            "领取(?!时间|地点|方式|通知|须知|已|结束|完成)",
            "面试(?!时间|地点|通知|结果|通过|已|结束|完成|安排)",
            "体检(?!时间|地点|安排|通知|已|结束|完成)",
            "答辩(?!时间|地点|安排|通知|已|结束|完成|顺序)",
            "预约(?!时间|方式|须知|成功|已|结束|完成|码|号)",
            "打印(?!店|机|时间|地点|已|结束|完成|成功)",
            "办理(?!窗口|时间|地点|指南|流程|已|结束|完成|成功)",
            "取件(?!码|时间|地点|方式|通知|须知|说明|已|结束|完成)",
            "取餐(?!码|时间|地点|通知|已|结束|完成)",
            "取货(?!码|时间|地点|通知|已|结束|完成)",
            "完成(?!时间|地点|情况|度|率|已|证明)",
            "发送(?!时间|对象|方式|已|成功|完成|失败)",
            "上传(?!时间|入口|方式|链接|成功|已|完成|失败)",
            "签到(?!时间|地点|方式|已|结束|通知|表)",
            "值班(?!时间|地点|安排|表|通知|人员)",
            "汇报(?!时间|地点|安排|通知|材料|人|顺序)",
            "展示(?!时间|地点|安排|通知|内容)",
            "填写(?!时间|说明|要求|指南)",
            "查询(?!时间|方式|系统)",
            "修改(?!时间|意见|说明|记录|建议)",
            "参加(?!时间|地点|人员|名单|方式|通知|已|结束)",
        )
        val ACTION_SINGLE_PATTERNS = listOf(
            "(?<![提上转递])交(?!通|流|际|叉|易|友|货)",
            "(?<!归)还(?!有|是|好|没|在|要|需|差|剩)",
            "领(?!导|域|取)",
            "取(?!消|得|决|件|餐|货|号|款|钱|样|证|而代之)",
            "寄",
            "发(?!现|生|言|展|布|挥|烧|热|达|出|起|票|表)",
            "写(?!字楼|真)",
            "做(?!法|工|主|题)",
            "买",
            "送(?!礼)",
            "付(?!出|件|近)",
            "填",
            "借(?!用单|口|款|贷|助|阅|鉴)",
            "拿(?!到|来|出|去|着|起|下|走)",
            "搬",
            "改(?!天|善|进|革|变)",
            "修(?!改|建|饰|养|行|理)",
            "问(?!题|卷|候|答)",
            "查(?:询|看|收|阅|找|成绩|资料|邮件|快递|一下|分|课表)",
            "核(?:对|实|验|查|销|算)",
            "传(?:文件|材料|表|到|给|送)",
            "扫(?:码|描)",
            "开(?:证明|发票|收据|药|题|门|机)",
        )
        val ACTION_ALTERNATIVES: List<String> = (ACTION_WORDS.sortedByDescending { it.length } +
            ACTION_NEGATED_WORDS + ACTION_SINGLE_PATTERNS).distinct()
        val ACTION_REGEX = Regex(ACTION_ALTERNATIVES.joinToString("|"))

        val REQUEST_MARKER_REGEX = Regex(
            "(?:^|[\\s，,：:])(?:(?<![申邀提有])请(?!假|示|教|求|客|柬|问)|麻烦|恳请|劳烦|记得|请记得|别忘了|别忘记|务必|一定|需要|须|要|必须|按时|准时|尽快|请务必)",
        )
        val NEW_TASK_MARKER_REGEX = Regex("^(?:另外|此外|还有|同时|另|顺便|然后|接着|最终|最后|再就是|对了|补充一下|以及)")

        val INFORMATIONAL_TITLE_REGEX = Regex("(?:已经?|结束了?|截止了?|通知|公告|安排如下|注意事项|暂停|闭馆|放假|过期|成功|失败|如下|名单|结果|通过)")
        // A clause that only names a field of a notice ("领取时间", "集合地点", "报名已结束") must
        // not become a task even though it contains an action-like word and a date.
        val INFO_HEADING_REGEX = Regex("(?:时间|地点|方式|要求|说明|须知|安排|流程|入口|链接|名单|结果|日期|对象|范围|条件|通知|公告|结束(?:了)?|截止(?:了)?|成功|失败)$")

        // ---- Title cleanup ----
        val BA_REGEX = Regex(
            "(?:把|将)\\s*([^，。；;]{1,40}?)\\s*(归还|提交|转交|上交|邮寄|领取|发送|上传|填写|打印|复印|购买|预约|办理|签收|确认|准备|整理|收拾|完成|交|发|送|带|放|寄|取|还|填|买)(?:到|给|至|往)?",
        )
        val TRAILING_PARTICLES_REGEX = Regex(
            "(?:即可|就行|就好|谢谢大家|谢谢|辛苦大家|辛苦|拜托|吧|哦|啊|呢|啦|呀|哈|了|的|并且|并|且|同时|以及|然后)+$",
        )
        val TITLE_TRIM_CHARS = "，,。；;：:、-—–~～!！?？\"“”‘’《》【】（）() \t"
        val LEADING_NOISE_REGEXES = listOf(
            Regex("^[，,。；;：:、\\s]+"),
            Regex("^(?:另外|此外|还有|同时|另|顺便|然后|接着|最终|最后|再就是|对了|补充一下|以及)\\s*[，,：:]?\\s*"),
            Regex("^(?:[\\p{IsHan}A-Za-z0-9]{1,8}(?:室|处|会|部|中心|办|组|学院|学校|系|班|群|老师|班长|管理员|工作人员|委员会|学生会)\\s*)?(?:紧急通知|通知|公告|提醒|温馨提示)\\s*[：:]\\s*"),
            Regex("^(?:通知|公告|温馨提示|提醒)\\s*[：:]\\s*"),
            Regex("^(?:请大家|请各位|请同学们|请(?!假|示|教|求|客|柬|问)|麻烦|恳请|劳烦|记得要|记得|请记得|别忘了|别忘记|务必|一定|需要|必须|按时|准时|请务必|请及时|请按时|要求|要(?!求|是|么|点))\\s*"),
            Regex("^(?:同学们|各位同学|各位老师|各位|大家好|老师好|大家好呀)\\s*[，,：:]?\\s*"),
            Regex("^(?:并且|并|且)(?!非)\\s*"),
            Regex("^[（(【\\[]\\s*(?:通知|提醒|公告)\\s*[）)】\\]]\\s*"),
        )
    }
}
