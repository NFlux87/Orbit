package com.orbit.productivity.domain.usecase

import com.orbit.productivity.domain.model.CalendarRule
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class OccurrenceGeneratorTest {
    private fun date(value: String) = LocalDate.parse(value)
    @Test fun independentDailyIntervals() {
        assertEquals(listOf(5,8,11), OccurrenceGenerator.dates(CalendarRule.Days(3), date("2026-10-05"), date("2026-10-05"), date("2026-10-12")).map { it.dayOfMonth }.toList())
    }
    @Test fun weekdaysAndSkippedWeeks() {
        val rows = OccurrenceGenerator.dates(CalendarRule.Weeks(2, setOf(1,3,5)), date("2026-10-06"), date("2026-10-01"), date("2026-10-23")).toList()
        assertEquals(listOf("2026-10-07","2026-10-09","2026-10-19","2026-10-21","2026-10-23"), rows.map { it.toString() })
    }
    @Test fun monthlyClampDoesNotDrift() {
        assertEquals(listOf("2026-01-31","2026-02-28","2026-03-31"), OccurrenceGenerator.dates(CalendarRule.Months(1,31), date("2026-01-31"), date("2026-01-01"), date("2026-03-31")).map { it.toString() }.toList())
        assertEquals(date("2028-02-29"), OccurrenceGenerator.nextOnOrAfter(CalendarRule.Months(1,31), date("2028-01-31"), date("2028-02-01")))
        assertEquals(date("2028-03-31"), OccurrenceGenerator.nextOnOrAfter(CalendarRule.Months(1,31), date("2028-01-31"), date("2028-03-01")))
    }
    @Test fun distantRangeRetainsOriginalPhase() {
        val rule = CalendarRule.Days(3)
        val anchor = date("2000-01-01")
        val values = OccurrenceGenerator.dates(rule, anchor, date("2090-12-01"), date("2090-12-31")).toList()
        assertTrue(values.all { java.time.temporal.ChronoUnit.DAYS.between(anchor, it) % 3 == 0L })
        assertEquals(values.toSet().size, values.size)
        assertTrue(values.zipWithNext().all { (a,b) -> b == a.plusDays(3) })
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsInvalidRule() { OccurrenceGenerator.nextOnOrAfter(CalendarRule.Weeks(1, emptySet()), date("2026-01-01"), date("2026-01-01")) }
}
