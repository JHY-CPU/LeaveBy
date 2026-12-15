package com.aidaily.app.data

import com.aidaily.app.domain.RelativeDates
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.CandidateAction
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Evidence
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.Material
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.network.ExtractedCandidateDto
import com.aidaily.core.network.ExtractionResponse
import java.time.LocalDateTime

/** 把云端回包转成待核对候选。云端里的字段永远只是候选，不会直接写成任务。 */
fun mapExtractionResponse(draft: SourceDraft, response: ExtractionResponse, now: LocalDateTime): List<Candidate> {
    return response.candidates.mapIndexedNotNull { index, dto ->
        val title = dto.title.trim().ifBlank { "待确认事项" }
        val deadline = parseLocalDateTime(dto.deadline)
        val precision = when {
            deadline == null -> DeadlinePrecision.NONE
            dto.deadlinePrecision.equals("DATE", ignoreCase = true) -> DeadlinePrecision.DATE
            else -> DeadlinePrecision.DATE_TIME
        }
        val anchorDate = deadline?.toLocalDate() ?: draft.sourceSentAt?.toLocalDate() ?: draft.receivedAt.toLocalDate()
        var windowStart = parseLocalDateTime(dto.windowStart)
        var windowEnd = parseLocalDateTime(dto.windowEnd)
        val evidence = dto.evidence.mapNotNull { (key, quote) ->
            val field = evidenceField(key) ?: return@mapNotNull null
            val cleanQuote = quote.trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val lineIndex = draft.lines.indexOfFirst { it.text.contains(cleanQuote) }.takeIf { it >= 0 }
            Evidence(field = field, quote = cleanQuote, lineIndex = lineIndex)
        }
        if (windowStart == null || windowEnd == null) {
            val windowQuote = evidence.firstOrNull { it.field == EvidenceField.WINDOW }?.quote
            if (windowQuote != null) {
                RelativeDates.resolveWindow(windowQuote, anchorDate)?.let { (s, e) ->
                    windowStart = s
                    windowEnd = e
                }
            }
        }
        val needs = dto.needsConfirmation.mapNotNull { confirmationField(it) }.toMutableSet()
        if (deadline == null && !dto.deadlineText.isNullOrBlank() && draft.sourceSentAt == null) {
            needs += ConfirmationField.SOURCE_SENT_AT
        }
        val materials = dto.materials
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { Material(name = it, ready = false, fromSource = true) }
        val owner = dto.owner?.trim()?.takeIf { it.isNotBlank() }
        val defaultSelection = if (owner == null || owner == "我") CandidateSelection.MINE else CandidateSelection.LATER
        Candidate(
            id = "cand-${draft.id.take(24)}-${dto.candidateId.ifBlank { "item-${index + 1}" }}",
            draftId = draft.id,
            title = title,
            owner = owner,
            deadline = deadline,
            deadlineText = dto.deadlineText?.trim()?.takeIf { it.isNotBlank() },
            deadlinePrecision = precision,
            windowStart = windowStart,
            windowEnd = windowEnd,
            location = dto.location?.trim()?.takeIf { it.isNotBlank() },
            materials = materials,
            walkMinutes = null,
            queueMinutes = 0,
            handlingMinutes = null,
            evidence = evidence,
            needsConfirmation = needs.toList(),
            selection = defaultSelection,
            taskId = null,
            action = CandidateAction.CREATE,
            targetTaskId = null,
            notes = null,
            isDemo = draft.isDemo,
            createdAt = now,
            updatedAt = now,
        )
    }
}

private fun parseLocalDateTime(value: String?): LocalDateTime? =
    value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

private fun evidenceField(key: String): EvidenceField? = when (key.lowercase()) {
    "title" -> EvidenceField.TITLE
    "owner" -> EvidenceField.OWNER
    "deadline" -> EvidenceField.DEADLINE
    "window", "windowstart", "windowend" -> EvidenceField.WINDOW
    "location" -> EvidenceField.LOCATION
    "materials", "material" -> EvidenceField.MATERIALS
    "other" -> EvidenceField.OTHER
    else -> null
}

private fun confirmationField(value: String): ConfirmationField? = when (value) {
    "sourceSentAt" -> ConfirmationField.SOURCE_SENT_AT
    "deadline" -> ConfirmationField.DEADLINE
    "owner" -> ConfirmationField.OWNER
    "window" -> ConfirmationField.WINDOW
    "location" -> ConfirmationField.LOCATION
    "materials" -> ConfirmationField.MATERIALS
    "duration", "durations" -> ConfirmationField.DURATION
    else -> runCatching { ConfirmationField.valueOf(value) }.getOrNull()
}
