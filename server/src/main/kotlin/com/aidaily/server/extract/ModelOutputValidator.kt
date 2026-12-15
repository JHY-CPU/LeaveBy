package com.aidaily.server.extract

import com.aidaily.server.model.Candidate
import com.aidaily.server.model.DeadlinePrecision
import com.aidaily.server.model.ExtractRequest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Structural + grounding validation that every provider result must pass.
 *
 * Rules enforced beyond JSON typing:
 *  - evidence values are non-empty verbatim substrings of the selected text;
 *  - required evidence keys exist for every populated field;
 *  - `deadlineText` (when present) is a verbatim substring of the text;
 *  - deadlines and windows lie in 2000..2100; window end is strictly after window start;
 *  - DATE precision is canonicalized to 23:59:00 of that date (never an invented precise clock);
 *  - DATE/DATE_TIME must agree with whether a deadline exists;
 *  - `action` is "create" (update/cancel are reserved and rejected for now);
 *  - a relative date must not be resolved when the request has no `sourceSentAt`;
 *  - non-"我" owners are passed through untouched (the backend never turns them into "my" tasks).
 *
 * Output candidate ids are always regenerated as item-1..item-N.
 */
class ModelOutputValidator(
    private val maxCandidates: Int = 10,
) {
    private val outputFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun validate(request: ExtractRequest, candidates: List<Candidate>): List<Candidate> {
        if (candidates.size > maxCandidates) fail("too_many_candidates")
        return candidates.mapIndexed { index, raw -> validateCandidate(request, raw, index + 1) }
    }

    private fun validateCandidate(request: ExtractRequest, raw: Candidate, ordinal: Int): Candidate {
        val text = request.text

        val title = normalizeSingleLine(raw.title)
        if (title.isEmpty()) fail("blank_title")
        if (title.length > MAX_TITLE_CHARS) fail("title_too_long")

        val owner = raw.owner?.let { normalizeSingleLine(it) }?.takeIf { it.isNotEmpty() }
        if (owner != null && owner.length > MAX_OWNER_CHARS) fail("owner_too_long")

        val location = raw.location?.let { normalizeSingleLine(it) }?.takeIf { it.isNotEmpty() }
        if (location != null && location.length > MAX_LOCATION_CHARS) fail("location_too_long")

        val materials = raw.materials.map { normalizeSingleLine(it) }
        if (materials.size > MAX_MATERIALS) fail("too_many_materials")
        if (materials.any { it.isEmpty() }) fail("blank_material")
        if (materials.any { it.length > MAX_MATERIAL_CHARS }) fail("material_too_long")
        val distinctMaterials = materials.distinct()

        val evidence = LinkedHashMap<String, String>()
        if (raw.evidence.size > MAX_EVIDENCE_ENTRIES) fail("too_many_evidence_entries")
        for ((rawKey, rawValue) in raw.evidence) {
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || key.length > 40 || !EVIDENCE_KEY_REGEX.matches(key)) fail("invalid_evidence_key")
            if (value.isEmpty()) fail("empty_evidence_value")
            if (value.length > MAX_EVIDENCE_CHARS) fail("evidence_too_long")
            if (!text.contains(value)) fail("evidence_not_grounded")
            evidence[key] = value
        }

        val action = raw.action.trim().lowercase()
        if (action != "create") fail("unsupported_action")

        val rawDeadline = raw.deadline?.trim()?.takeIf { it.isNotEmpty() }
        val parsedDeadline = rawDeadline?.let { parseLocalDateTime(it, "deadline_out_of_range") }
        if (parsedDeadline != null && parsedDeadline.year !in MIN_YEAR..MAX_YEAR) fail("deadline_out_of_range")

        val rawPrecision = raw.deadlinePrecision
        val (deadlineText, deadline, precision) = when {
            parsedDeadline == null -> {
                if (rawPrecision != DeadlinePrecision.NONE) fail("precision_without_deadline")
                val deadlineText = raw.deadlineText?.let { normalizeSingleLine(it) }?.takeIf { it.isNotEmpty() }
                if (deadlineText != null) {
                    if (deadlineText.length > MAX_DEADLINE_TEXT_CHARS) fail("deadline_text_too_long")
                    if (!text.contains(deadlineText)) fail("deadline_text_not_grounded")
                }
                Triple(deadlineText, null, DeadlinePrecision.NONE)
            }
            rawPrecision == DeadlinePrecision.NONE -> fail("missing_deadline_precision")
            rawPrecision == DeadlinePrecision.DATE -> {
                // Canonical end-of-day placeholder; the DATE precision bit tells clients not to show a clock.
                val canonical = parsedDeadline.toLocalDate().atTime(23, 59, 0)
                val deadlineText = raw.deadlineText?.let { normalizeSingleLine(it) }?.takeIf { it.isNotEmpty() }
                if (deadlineText != null) {
                    if (deadlineText.length > MAX_DEADLINE_TEXT_CHARS) fail("deadline_text_too_long")
                    if (!text.contains(deadlineText)) fail("deadline_text_not_grounded")
                }
                Triple(deadlineText, canonical, DeadlinePrecision.DATE)
            }
            else -> {
                val canonical = parsedDeadline.withNano(0)
                val deadlineText = raw.deadlineText?.let { normalizeSingleLine(it) }?.takeIf { it.isNotEmpty() }
                if (deadlineText != null) {
                    if (deadlineText.length > MAX_DEADLINE_TEXT_CHARS) fail("deadline_text_too_long")
                    if (!text.contains(deadlineText)) fail("deadline_text_not_grounded")
                }
                Triple(deadlineText, canonical, DeadlinePrecision.DATE_TIME)
            }
        }

        val rawWindowStart = raw.windowStart?.trim()?.takeIf { it.isNotEmpty() }
        val rawWindowEnd = raw.windowEnd?.trim()?.takeIf { it.isNotEmpty() }
        if ((rawWindowStart == null) != (rawWindowEnd == null)) fail("window_partial")
        val windowStart: LocalDateTime?
        val windowEnd: LocalDateTime?
        if (rawWindowStart == null) {
            windowStart = null
            windowEnd = null
        } else {
            windowStart = parseLocalDateTime(rawWindowStart, "window_start_out_of_range")
            windowEnd = parseLocalDateTime(rawWindowEnd!!, "window_end_out_of_range")
            if (windowStart.year !in MIN_YEAR..MAX_YEAR || windowEnd.year !in MIN_YEAR..MAX_YEAR) {
                fail("window_out_of_range")
            }
            if (!windowEnd.isAfter(windowStart)) fail("window_end_not_after_start")
        }

        // Every populated field must carry a verbatim source excerpt. An inferred owner "我" is the
        // one exception: it often has no literal occurrence in a group notice.
        if (evidence["title"] == null) fail("missing_evidence_title")
        if ((deadline != null || deadlineText != null) && evidence["deadline"] == null) fail("missing_evidence_deadline")
        if ((windowStart != null || windowEnd != null) && evidence["window"] == null) fail("missing_evidence_window")
        if (location != null && evidence["location"] == null) fail("missing_evidence_location")
        if (distinctMaterials.isNotEmpty() && evidence["materials"] == null) fail("missing_evidence_materials")
        if (owner != null && owner != "我" && evidence["owner"] == null) fail("missing_evidence_owner")

        var needs = raw.needsConfirmation.map { it.trim() }.filter { it.isNotEmpty() }
        if (needs.size > MAX_NEEDS) fail("too_many_needs_confirmation")
        if (needs.any { it !in ALLOWED_CONFIRMATION_FIELDS }) fail("unknown_confirmation_field")
        needs = needs.distinct()

        val relativeText = buildString {
            append(deadlineText.orEmpty())
            append(' ')
            append(evidence["deadline"].orEmpty())
            append(' ')
            append(evidence["window"].orEmpty())
            append(' ')
            append(evidence["title"].orEmpty())
        }
        val mentionsRelativeDate = RELATIVE_DAY_REGEX.containsMatchIn(relativeText)

        val autoNeeds = ArrayList<String>()
        if (request.sourceSentAt == null && mentionsRelativeDate) {
            // Never anchor "明天"/"周五" to capturedAt: without the message's sent date, resolved
            // relative deadlines/windows are rejected as fabricated.
            if (deadline != null || windowStart != null) fail("relative_date_without_source_sent_at")
            autoNeeds.add("sourceSentAt")
            if (deadline == null && deadlineText != null) autoNeeds.add("deadline")
            if (windowStart == null && evidence["window"] != null) autoNeeds.add("window")
        }
        if (deadline == null && deadlineText != null) autoNeeds.add("deadline")
        if (windowStart == null && evidence["window"] != null) autoNeeds.add("window")
        needs = (autoNeeds + needs).distinct()

        return Candidate(
            candidateId = "item-$ordinal",
            title = title,
            owner = owner,
            deadline = deadline?.format(outputFormat),
            deadlineText = deadlineText,
            deadlinePrecision = precision,
            windowStart = windowStart?.format(outputFormat),
            windowEnd = windowEnd?.format(outputFormat),
            location = location,
            materials = distinctMaterials,
            evidence = evidence,
            needsConfirmation = needs,
            action = "create",
        )
    }

    private fun normalizeSingleLine(value: String): String =
        value.trim().replace(WHITESPACE_REGEX, " ")

    private fun parseLocalDateTime(value: String, failureReason: String): LocalDateTime = try {
        LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    } catch (e: Exception) {
        throw InvalidModelOutputException(failureReason)
    }

    private fun fail(reason: String): Nothing = throw InvalidModelOutputException(reason)

    companion object {
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2100
        const val MAX_TITLE_CHARS = 120
        const val MAX_OWNER_CHARS = 60
        const val MAX_LOCATION_CHARS = 120
        const val MAX_MATERIALS = 20
        const val MAX_MATERIAL_CHARS = 80
        const val MAX_DEADLINE_TEXT_CHARS = 120
        const val MAX_EVIDENCE_ENTRIES = 30
        const val MAX_EVIDENCE_CHARS = 500
        const val MAX_NEEDS = 20

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val EVIDENCE_KEY_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]{0,31}$")

        val RELATIVE_DAY_REGEX = Regex(
            "(今天|明天|后天|大后天|今晚|明早|明晚|(?:周|星期|礼拜)[一二三四五六日天]|下个?周|本周|这周|上周)",
        )

        val ALLOWED_CONFIRMATION_FIELDS: Set<String> = setOf(
            "sourceSentAt",
            "sourceLabel",
            "title",
            "owner",
            "deadline",
            "deadlineText",
            "deadlinePrecision",
            "window",
            "windowStart",
            "windowEnd",
            "location",
            "materials",
            "action",
        )
    }
}
