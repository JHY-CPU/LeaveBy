package com.aidaily.app.domain

import com.aidaily.core.model.DeadlinePrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RelativeDatesTest {
    private val sentDate = LocalDate.of(2026, 12, 9) // 周三 20:40 发出

    @Test
    fun tomorrowAtExactTimeAnchorsToMessageDateNotImportDate() {
        val resolved = RelativeDates.resolveDeadline("明天 18:00 前", sentDate)!!
        assertEquals(LocalDateTime.of(2026, 12, 10, 18, 0), resolved.dateTime)
        assertEquals(DeadlinePrecision.DATE_TIME, resolved.precision)
    }

    @Test
    fun fridayBeforeIsDatePrecisionAndUsesEndOfDayOnlyInternally() {
        val resolved = RelativeDates.resolveDeadline("周五前", sentDate)!!
        assertEquals(LocalDate.of(2026, 12, 11), resolved.dateTime.toLocalDate())
        assertEquals(DeadlinePrecision.DATE, resolved.precision)
    }

    @Test
    fun nextMondayWithChineseHourResolvesToNextWeek() {
        val resolved = RelativeDates.resolveDeadline("下周一 9点", sentDate)!!
        assertEquals(LocalDateTime.of(2026, 12, 14, 9, 0), resolved.dateTime)
        assertEquals(DeadlinePrecision.DATE_TIME, resolved.precision)
    }

    @Test
    fun relativeDayWithPointTimeResolves() {
        val resolved = RelativeDates.resolveDeadline("后天下午3点", sentDate)!!
        assertEquals(LocalDateTime.of(2026, 12, 11, 15, 0), resolved.dateTime)
    }

    @Test
    fun absoluteDateKeepsDatePrecision() {
        val resolved = RelativeDates.resolveDeadline("12月15日前", sentDate)!!
        assertEquals(LocalDate.of(2026, 12, 15), resolved.dateTime.toLocalDate())
        assertEquals(DeadlinePrecision.DATE, resolved.precision)
    }

    @Test
    fun vaguePromisesAreNotForcedIntoExactDates() {
        assertNull(RelativeDates.resolveDeadline("下课后交", sentDate))
        assertNull(RelativeDates.resolveDeadline("下周再说", sentDate))
        assertNull(RelativeDates.resolveDeadline("尽快", sentDate))
    }

    @Test
    fun windowRangeIsParsedWithoutInventingAnotherDay() {
        val window = RelativeDates.resolveWindow("B203 窗口 16:00–17:00，记得带电池", LocalDate.of(2026, 12, 10))!!
        assertEquals(LocalDateTime.of(2026, 12, 10, 16, 0), window.first)
        assertEquals(LocalDateTime.of(2026, 12, 10, 17, 0), window.second)
    }

    @Test
    fun reversedOrMalformedWindowIsRejected() {
        assertNull(RelativeDates.resolveWindow("窗口 17:00–16:00", LocalDate.of(2026, 12, 10)))
        assertNull(RelativeDates.resolveWindow("营业时间待核实", LocalDate.of(2026, 12, 10)))
    }
}
