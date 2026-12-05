package com.orbit.productivity.domain.usecase

import com.orbit.productivity.data.entity.HabitEntity
import com.orbit.productivity.domain.model.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HabitStatisticsCalculatorTest {
    private fun date(value: String) = LocalDate.parse(value)
    private fun habit(start: String) = Habit(HabitEntity(1, "Routine", "", "book", date(start).toEpochDay(), null, 0, 0))
    private fun schedule(start: String, frequency: HabitFrequency) = HabitSchedule(date(start), date(start), frequency)
    private fun stats(start: String, frequency: HabitFrequency, entries: Set<LocalDate>, asOf: String) = HabitStatisticsCalculator.calculate(habit(start), listOf(schedule(start, frequency)), entries, date(asOf))

    @Test fun pendingFridayAndUnscheduledWeekendRespectScheduledDayStreak() {
        val weekdays = HabitFrequency.Scheduled(CalendarRule.Weeks(1, setOf(1,2,3,4,5)))
        val four = (0L..3L).mapTo(hashSetOf()) { date("2026-10-05").plusDays(it) }
        assertEquals(4, stats("2026-10-05", weekdays, four, "2026-10-09").currentStreak)
        assertEquals(0, stats("2026-10-05", weekdays, four, "2026-10-10").currentStreak)
        assertEquals(5, stats("2026-10-05", weekdays, four + date("2026-10-09"), "2026-10-11").currentStreak)
    }

    @Test fun weeklyGoalsRemainPendingThenExtendAndClosedMissBreaks() {
        val goal = HabitFrequency.WeeklyTarget(3)
        val entries = setOf("2026-09-21", "2026-09-22", "2026-09-23", "2026-09-28", "2026-09-29", "2026-09-30").mapTo(hashSetOf(), ::date)
        assertEquals(2, stats("2026-09-21", goal, entries, "2026-10-06").currentStreak)
        val third = entries + setOf("2026-10-05", "2026-10-06", "2026-10-07").map(::date)
        assertEquals(3, stats("2026-09-21", goal, third, "2026-10-07").currentStreak)
        assertEquals(0, stats("2026-09-21", goal, entries, "2026-10-12").currentStreak)
    }

    @Test fun distinctDatesAndPartialFirstWeekCapQuota() {
        val repeated = listOf(date("2026-10-05"), date("2026-10-05")).toSet()
        val statistics = stats("2026-10-05", HabitFrequency.WeeklyTarget(3), repeated, "2026-10-06")
        assertEquals(1, statistics.weekCompleted)
        assertEquals(0, statistics.currentStreak)
        assertEquals(33, statistics.lifetimePercent)
        val partial = stats("2026-10-10", HabitFrequency.WeeklyTarget(5), setOf(date("2026-10-10"), date("2026-10-11")), "2026-10-11")
        assertEquals(2, partial.weekGoal)
        assertEquals(100, partial.lifetimePercent)
        assertEquals(1, partial.currentStreak)
        assertNull(partial.monthGoal)
    }

    @Test fun revisionDoesNotRewritePastDenominatorAndUnitSwitchResetsContinuity() {
        val history = listOf(schedule("2026-09-28", HabitFrequency.WeeklyTarget(3)), schedule("2026-10-05", HabitFrequency.Scheduled(CalendarRule.Days())))
        val entries = setOf("2026-09-28", "2026-09-29", "2026-09-30", "2026-10-05").mapTo(hashSetOf(), ::date)
        val result = HabitStatisticsCalculator.calculate(habit("2026-09-28"), history, entries, date("2026-10-06"))
        assertEquals(1, result.currentStreak)
        assertEquals(1, result.bestStreak)
        assertEquals("scheduled days", result.streakUnit)
        assertEquals(80, result.lifetimePercent)
        assertFalse(HabitStatisticsCalculator.isEligible(date("2026-09-28"), history, date("2026-09-27")))
    }

    @Test fun weeklyRevisionsKeepPastQuotasAndCapExtraCompletions() {
        val history = listOf(schedule("2026-09-28", HabitFrequency.WeeklyTarget(2)), schedule("2026-10-05", HabitFrequency.WeeklyTarget(4)))
        val entries = setOf("2026-09-28", "2026-09-29", "2026-09-30", "2026-10-05").mapTo(hashSetOf(), ::date)
        val result = HabitStatisticsCalculator.calculate(habit("2026-09-28"), history, entries, date("2026-10-06"))
        assertEquals(50, result.lifetimePercent)
        assertEquals(1, result.currentStreak)
    }

    @Test fun mixedMonthPreservesCompletionsWithoutInventingDailyQuota() {
        val history = listOf(schedule("2026-10-01", HabitFrequency.WeeklyTarget(3)),
            schedule("2026-10-05", HabitFrequency.Scheduled(CalendarRule.Days())))
        val entries = setOf("2026-10-01", "2026-10-02", "2026-10-03", "2026-10-05").mapTo(hashSetOf(), ::date)
        val mixed = HabitStatisticsCalculator.calculate(habit("2026-10-01"), history, entries, date("2026-10-06"))
        assertEquals(4, mixed.monthCompleted)
        assertNull(mixed.monthGoal)
        assertEquals(1, mixed.weekCompleted)
        assertEquals(2, mixed.weekGoal)
        assertEquals(80, mixed.lifetimePercent)
        val nextMonth = HabitStatisticsCalculator.calculate(habit("2026-10-01"), history, entries, date("2026-11-02"))
        assertEquals(0, nextMonth.monthCompleted)
        assertEquals(2, nextMonth.monthGoal)
    }

    @Test fun noOpportunitiesHasNoPercentage() {
        val result = stats("2026-10-10", HabitFrequency.Scheduled(CalendarRule.Days()), emptySet(), "2026-10-05")
        assertNull(result.lifetimePercent)
        assertEquals(0, result.currentStreak)
        assertFalse(result.todayEligible)
    }
}
