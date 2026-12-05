package com.orbit.productivity.domain.usecase

import com.orbit.productivity.domain.model.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

object HabitStatisticsCalculator {
    fun effectiveSchedule(history: List<HabitSchedule>, date: LocalDate): HabitSchedule? {
        var best: HabitSchedule? = null
        for (schedule in history) {
            if (schedule.effectiveDate <= date && (best == null || schedule.effectiveDate > best.effectiveDate)) {
                best = schedule
            }
        }
        return best
    }

    fun validate(frequency: HabitFrequency) {
        when (frequency) {
            is HabitFrequency.WeeklyTarget -> require(frequency.target in 1..7) { "Weekly goal must be between 1 and 7" }
            is HabitFrequency.Scheduled -> OccurrenceGenerator.validate(frequency.rule)
        }
    }

    fun isEligible(start: LocalDate, history: List<HabitSchedule>, date: LocalDate): Boolean {
        if (date < start) return false
        val schedule = effectiveSchedule(history, date) ?: return false
        validate(schedule.frequency)
        return when (val frequency = schedule.frequency) {
            is HabitFrequency.WeeklyTarget -> true
            is HabitFrequency.Scheduled -> OccurrenceGenerator.nextOnOrAfter(frequency.rule, schedule.anchor, date) == date
        }
    }

    private fun monday(date: LocalDate) = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private data class Opportunity(val end: LocalDate, val weekly: Boolean, val goal: Int, val completed: Int, val segment: Int)

    fun calculate(habit: Habit, scheduleHistory: List<HabitSchedule>, entries: Set<LocalDate>, asOf: LocalDate): HabitStatistics {
        val history = scheduleHistory.sortedBy { it.effectiveDate }
        history.forEach { validate(it.frequency) }
        val currentWeekly = effectiveSchedule(history, asOf)?.frequency is HabitFrequency.WeeklyTarget
        val completed = entries.filterTo(hashSetOf()) { it <= asOf && isEligible(habit.startDate, history, it) }
        val opportunities = mutableListOf<Opportunity>()
        var segment = 0
        var previousUnit: Boolean? = null
        history.forEachIndexed { index, schedule ->
            val from = maxOf(habit.startDate, schedule.effectiveDate)
            val end = minOf(asOf, history.getOrNull(index + 1)?.effectiveDate?.minusDays(1) ?: asOf)
            if (from > end) return@forEachIndexed
            val weekly = schedule.frequency is HabitFrequency.WeeklyTarget
            if (previousUnit != null && previousUnit != weekly) segment++
            previousUnit = weekly
            when (val frequency = schedule.frequency) {
                is HabitFrequency.Scheduled -> OccurrenceGenerator.dates(frequency.rule, schedule.anchor, from, end).forEach { date ->
                    opportunities += Opportunity(date, false, 1, if (date in completed) 1 else 0, segment)
                }
                is HabitFrequency.WeeklyTarget -> {
                    var week = monday(from)
                    while (week <= end) {
                        val eligibleFrom = maxOf(from, week)
                        // Current week uses its full quota, but the partial first week is capped.
                        val eligibleTo = minOf(week.plusDays(6), history.getOrNull(index + 1)?.effectiveDate?.minusDays(1) ?: week.plusDays(6))
                        val goal = minOf(frequency.target, (eligibleTo.toEpochDay() - eligibleFrom.toEpochDay() + 1).toInt())
                        val count = completed.count { it >= eligibleFrom && it <= minOf(end, eligibleTo) }
                        opportunities += Opportunity(week.plusDays(6), true, goal, minOf(count, goal), segment)
                        week = week.plusWeeks(1)
                    }
                }
            }
        }
        var run = 0
        var best = 0
        var lastSegment = -1
        for (opportunity in opportunities) {
            if (opportunity.segment != lastSegment) run = 0
            lastSegment = opportunity.segment
            if (opportunity.weekly != currentWeekly) { run = 0; continue }
            val success = opportunity.completed >= opportunity.goal
            if (success) { run++; best = maxOf(best, run) }
            else if (opportunity.end < asOf) run = 0
            // An incomplete today / current week remains pending until it closes.
        }
        val currentSchedule = effectiveSchedule(history, asOf)
        if ((currentSchedule?.frequency is HabitFrequency.WeeklyTarget) != previousUnit) run = 0
        val weekStart = monday(asOf)
        val monthStart = asOf.withDayOfMonth(1)
        val weekCompleted = completed.count { it >= weekStart }
        val monthCompleted = completed.count { it >= monthStart }
        val weekGoal = if (currentWeekly) {
            val frequency = currentSchedule!!.frequency as HabitFrequency.WeeklyTarget
            minOf(frequency.target, maxOf(0, (weekStart.plusDays(6).toEpochDay() - maxOf(weekStart, habit.startDate).toEpochDay() + 1).toInt()))
        } else opportunities.count { !it.weekly && it.end >= weekStart && it.end <= asOf }
        val monthHasWeeklySegment = history.indices.any { index ->
            val schedule = history[index]
            val segmentStart = maxOf(habit.startDate, schedule.effectiveDate, monthStart)
            val segmentEnd = minOf(asOf, history.getOrNull(index + 1)?.effectiveDate?.minusDays(1) ?: asOf)
            schedule.frequency is HabitFrequency.WeeklyTarget && segmentStart <= segmentEnd
        }
        val monthGoal = if (monthHasWeeklySegment) null else opportunities.count { !it.weekly && it.end >= monthStart && it.end <= asOf }
        val denominator = opportunities.sumOf { it.goal.toLong() }
        val numerator = opportunities.sumOf { it.completed.toLong() }
        return HabitStatistics(run, best, if (currentWeekly) "weeks" else "scheduled days", weekCompleted, weekGoal,
            monthCompleted, monthGoal, if (denominator == 0L) null else (100.0 * numerator / denominator).roundToInt(),
            isEligible(habit.startDate, history, asOf))
    }
}
