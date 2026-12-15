package com.aidaily.server

import com.aidaily.server.extract.InvalidModelOutputException
import com.aidaily.server.extract.ModelOutputValidator
import com.aidaily.server.model.Candidate
import com.aidaily.server.model.DeadlinePrecision
import com.aidaily.server.model.ExtractRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelOutputValidatorTest {
    private val validator = ModelOutputValidator()

    private fun request(
        text: String = "明天 18:00 前归还相机",
        sourceSentAt: String? = "2026-12-09T20:40",
    ): ExtractRequest = sampleRequest(requestId = "validator", text = text, sourceSentAt = sourceSentAt)

    private fun expectReason(reason: String, request: ExtractRequest = request(), candidates: List<Candidate>) {
        val error = assertThrows(InvalidModelOutputException::class.java) {
            validator.validate(request, candidates)
        }
        assertEquals(reason, error.reason)
    }

    @Test
    fun acceptsAValidCandidateAndRegeneratesCandidateIds() {
        val output = validator.validate(request(), listOf(candidate(title = "归还相机").copy(candidateId = "whatever")))
        assertEquals(1, output.size)
        assertEquals("item-1", output[0].candidateId)
        assertEquals("归还相机", output[0].title)
        assertEquals("create", output[0].action)
        assertEquals("2026-12-10T18:00:00", output[0].deadline)
        assertNull(output[0].windowStart)
    }

    @Test
    fun evidenceMustBeGroundedVerbatimInTheSelectedText() {
        expectReason(
            "evidence_not_grounded",
            candidates = listOf(
                candidate(
                    evidence = mapOf(
                        "title" to "归还相机",
                        "deadline" to "明天 19:00 前",
                    ),
                ),
            ),
        )
        // An extra evidence key (e.g. pickupCode) is allowed when it is grounded.
        val pickupRequest = request("周五前凭取件码 A-12-3456 到菜鸟驿站取件")
        val output = validator.validate(
            pickupRequest,
            listOf(
                candidate(
                    title = "取件",
                    deadline = "2026-12-11T23:59:00",
                    deadlineText = "周五前",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    evidence = mapOf(
                        "title" to "取件",
                        "deadline" to "周五前",
                        "pickupCode" to "取件码 A-12-3456",
                    ),
                ),
            ),
        )
        assertEquals("取件码 A-12-3456", output[0].evidence["pickupCode"])
    }

    @Test
    fun populatedFieldsRequireCorrespondingEvidence() {
        expectReason(
            "missing_evidence_location",
            candidates = listOf(
                candidate(location = "B203", evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前")),
            ),
        )
        expectReason(
            "missing_evidence_title",
            candidates = listOf(
                candidate(evidence = mapOf("deadline" to "明天 18:00 前")),
            ),
        )
        expectReason(
            "missing_evidence_deadline",
            candidates = listOf(
                candidate(evidence = mapOf("title" to "归还相机")),
            ),
        )
        expectReason(
            "missing_evidence_materials",
            candidates = listOf(
                candidate(
                    materials = listOf("电池"),
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                ),
            ),
        )
    }

    @Test
    fun deadlineMustBeInReasonableYearRange() {
        for (bad in listOf("1999-12-31T18:00:00", "2101-01-01T18:00:00")) {
            expectReason(
                "deadline_out_of_range",
                candidates = listOf(
                    candidate(
                        deadline = bad,
                        evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                    ),
                ),
            )
        }
        // Inclusive lower boundary 2000 is accepted (absolute text, no relative-date issue).
        val absoluteRequest = request("2000-01-01 18:00 前归还相机", sourceSentAt = null)
        val out = validator.validate(
            absoluteRequest,
            listOf(
                candidate(
                    deadline = "2000-01-01T18:00:00",
                    deadlineText = "2000-01-01 18:00 前",
                    evidence = mapOf("title" to "归还相机", "deadline" to "2000-01-01 18:00 前"),
                ),
            ),
        )
        assertEquals("2000-01-01T18:00:00", out[0].deadline)
    }

    @Test
    fun windowMustBePairedInRangeAndEndStrictlyAfterStart() {
        val windowRequest = request("明天 16:00–17:00 归还相机")
        val evidence = mapOf(
            "title" to "归还相机",
            "deadline" to "明天",
            "window" to "16:00–17:00",
        )
        expectReason(
            "window_end_not_after_start",
            request = windowRequest,
            candidates = listOf(
                candidate(
                    deadline = "2026-12-10T23:59:00",
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    windowStart = "2026-12-10T17:00:00",
                    windowEnd = "2026-12-10T16:00:00",
                    evidence = evidence,
                ),
            ),
        )
        expectReason(
            "window_partial",
            request = windowRequest,
            candidates = listOf(
                candidate(
                    deadline = "2026-12-10T23:59:00",
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    windowStart = "2026-12-10T16:00:00",
                    windowEnd = null,
                    evidence = evidence,
                ),
            ),
        )
        expectReason(
            "window_out_of_range",
            request = windowRequest,
            candidates = listOf(
                candidate(
                    deadline = "2026-12-10T23:59:00",
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    windowStart = "1999-12-10T16:00:00",
                    windowEnd = "1999-12-10T17:00:00",
                    evidence = evidence,
                ),
            ),
        )
        val valid = validator.validate(
            windowRequest,
            listOf(
                candidate(
                    deadline = "2026-12-10T23:59:00",
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    windowStart = "2026-12-10T16:00:00",
                    windowEnd = "2026-12-10T17:00:00",
                    evidence = evidence,
                ),
            ),
        )
        assertEquals("2026-12-10T16:00:00", valid[0].windowStart)
        assertEquals("2026-12-10T17:00:00", valid[0].windowEnd)
    }

    @Test
    fun datePrecisionIsCanonicalizedToEndOfDayNotAnExactClock() {
        // Even if a model tries to attach 18:00 to a date-only precision, the output is normalized
        // to 23:59:00 while precision stays DATE.
        val out = validator.validate(
            request(),
            listOf(
                candidate(
                    deadline = "2026-12-10T18:00:00",
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE,
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天"),
                ),
            ),
        )
        assertEquals("2026-12-10T23:59:00", out[0].deadline)
        assertEquals(DeadlinePrecision.DATE, out[0].deadlinePrecision)
        assertEquals("明天", out[0].deadlineText)
    }

    @Test
    fun deadlinePrecisionMustAgreeWithDeadlinePresence() {
        expectReason(
            "precision_without_deadline",
            candidates = listOf(
                candidate(
                    deadline = null,
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.DATE_TIME,
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天"),
                ),
            ),
        )
        expectReason(
            "missing_deadline_precision",
            candidates = listOf(
                candidate(
                    deadline = "2026-12-10T18:00:00",
                    deadlinePrecision = DeadlinePrecision.NONE,
                ),
            ),
        )
    }

    @Test
    fun deadlineTextAndEvidenceMustBeVerbatim() {
        expectReason(
            "deadline_text_not_grounded",
            candidates = listOf(
                candidate(
                    deadlineText = "明天 19:00 前",
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                ),
            ),
        )
        expectReason(
            "missing_evidence_deadline",
            candidates = listOf(
                candidate(
                    deadline = null,
                    deadlineText = "明天",
                    deadlinePrecision = DeadlinePrecision.NONE,
                    evidence = mapOf("title" to "归还相机"),
                ),
            ),
        )
    }

    @Test
    fun relativeDatesRequireSourceSentAtAndUnresolvedFieldsAreFlagged() {
        val noSource = request("明天 18:00 前归还相机", sourceSentAt = null)
        expectReason(
            "relative_date_without_source_sent_at",
            request = noSource,
            candidates = listOf(
                candidate(
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                ),
            ),
        )
        // Same text, model correctly leaves deadline unresolved -> validator auto-adds flags.
        val out = validator.validate(
            noSource,
            listOf(
                candidate(
                    deadline = null,
                    deadlineText = "明天 18:00 前",
                    deadlinePrecision = DeadlinePrecision.NONE,
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"),
                ),
            ),
        )
        assertNull(out[0].deadline)
        assertTrue(out[0].needsConfirmation.contains("sourceSentAt"))
        assertTrue(out[0].needsConfirmation.contains("deadline"))

        // Absolute dates are still allowed without sourceSentAt.
        val absolute = validator.validate(
            request("12月11日 18:00 前归还相机", sourceSentAt = null),
            listOf(
                candidate(
                    deadline = "2026-12-11T18:00:00",
                    deadlineText = "12月11日 18:00 前",
                    evidence = mapOf("title" to "归还相机", "deadline" to "12月11日 18:00 前"),
                ),
            ),
        )
        assertEquals("2026-12-11T18:00:00", absolute[0].deadline)
        assertTrue(absolute[0].needsConfirmation.isEmpty())
    }

    @Test
    fun ownerIsPassedThroughAndNonMeOwnersNeedEvidence() {
        val leaderText = request("请各组长明天 18:00 前归还相机")
        expectReason(
            "missing_evidence_owner",
            request = leaderText,
            candidates = listOf(
                candidate(owner = "组长", evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前")),
            ),
        )
        val out = validator.validate(
            leaderText,
            listOf(
                candidate(
                    owner = "组长",
                    evidence = mapOf(
                        "title" to "归还相机",
                        "deadline" to "明天 18:00 前",
                        "owner" to "各组长",
                    ),
                ),
            ),
        )
        assertEquals("组长", out[0].owner)

        // Inferred "我" and explicit null do not need owner evidence and are not rewritten.
        val me = validator.validate(
            request(),
            listOf(candidate(owner = "我", evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"))),
        )
        assertEquals("我", me[0].owner)
        val nobody = validator.validate(
            request(),
            listOf(candidate(owner = null, evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前"))),
        )
        assertNull(nobody[0].owner)
    }

    @Test
    fun materialsAreTrimmedDedupedAndGrounded() {
        val text = "明天 18:00 前归还相机，记得带电池和借用单"
        val out = validator.validate(
            request(text),
            listOf(
                candidate(
                    materials = listOf(" 电池 ", "借用单", "电池"),
                    evidence = mapOf(
                        "title" to "归还相机",
                        "deadline" to "明天 18:00 前",
                        "materials" to "带电池和借用单",
                    ),
                ),
            ),
        )
        assertEquals(listOf("电池", "借用单"), out[0].materials)
        expectReason(
            "blank_material",
            request = request(text),
            candidates = listOf(
                candidate(
                    materials = listOf(" "),
                    evidence = mapOf(
                        "title" to "归还相机",
                        "deadline" to "明天 18:00 前",
                        "materials" to "带电池和借用单",
                    ),
                ),
            ),
        )
    }

    @Test
    fun actionMustBeCreateAndUnknownConfirmationFieldsAreRejected() {
        expectReason(
            "unsupported_action",
            candidates = listOf(candidate(action = "update")),
        )
        expectReason(
            "unknown_confirmation_field",
            candidates = listOf(candidate(needsConfirmation = listOf("somethingElse"))),
        )
        expectReason(
            "too_many_candidates",
            candidates = (1..11).map { candidate() },
        )
        expectReason(
            "blank_title",
            candidates = listOf(candidate(title = "   ")),
        )
        expectReason(
            "invalid_evidence_key",
            candidates = listOf(
                candidate(
                    evidence = mapOf("title" to "归还相机", "deadline" to "明天 18:00 前", "bad key" to "归还相机"),
                ),
            ),
        )
    }
}
