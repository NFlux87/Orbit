package com.orbit.productivity.domain.usecase

import com.orbit.productivity.domain.model.CalendarRule
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

object OccurrenceGenerator {
    fun validate(rule: CalendarRule) {
        when (rule) {
            CalendarRule.None -> Unit
            is CalendarRule.Days -> require(rule.interval > 0) { "Interval must be positive" }
            is CalendarRule.Weeks -> require(rule.interval > 0 && rule.weekdays.isNotEmpty() && rule.weekdays.all { it in 1..7 }) { "Choose valid weekdays and a positive interval" }
            is CalendarRule.Months -> require(rule.interval > 0 && rule.dayOfMonth in 1..31) { "Invalid monthly schedule" }
        }
    }
    fun dates(rule: CalendarRule, anchor: LocalDate, fromInclusive: LocalDate, toInclusive: LocalDate): Sequence<LocalDate> {
        validate(rule)
        require(fromInclusive <= toInclusive)
        return sequence {
            var next = nextOnOrAfter(rule, anchor, fromInclusive)
            while (next != null && next <= toInclusive) {
                yield(next)
                if (next == LocalDate.MAX) break
                next = nextOnOrAfter(rule, anchor, next.plusDays(1))
            }
        }
    }
    fun nextOnOrAfter(rule: CalendarRule, anchor: LocalDate, date: LocalDate): LocalDate? {
        validate(rule)
        val from = maxOf(anchor, date)
        return when (rule) {
            CalendarRule.None -> anchor.takeIf { it >= date }
            is CalendarRule.Days -> {
                val gap = ChronoUnit.DAYS.between(anchor, from)
                anchor.plusDays(((gap + rule.interval - 1) / rule.interval) * rule.interval)
            }
            is CalendarRule.Weeks -> {
                val firstWeek = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val currentWeek = from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val gap = ChronoUnit.WEEKS.between(firstWeek, currentWeek)
                var week = firstWeek.plusWeeks(((gap + rule.interval - 1) / rule.interval) * rule.interval)
                var candidate = rule.weekdays.sorted().map { week.plusDays((it - 1).toLong()) }.firstOrNull { it >= from }
                if (candidate == null) {
                    week = week.plusWeeks(rule.interval.toLong())
                    candidate = week.plusDays((rule.weekdays.min() - 1).toLong())
                }
                candidate
            }
            is CalendarRule.Months -> {
                val original = YearMonth.from(anchor)
                val gap = ChronoUnit.MONTHS.between(original, YearMonth.from(from))
                var month = original.plusMonths(((gap + rule.interval - 1) / rule.interval) * rule.interval)
                var candidate = month.atDay(minOf(rule.dayOfMonth, month.lengthOfMonth()))
                if (candidate < from) {
                    month = month.plusMonths(rule.interval.toLong())
                    candidate = month.atDay(minOf(rule.dayOfMonth, month.lengthOfMonth()))
                }
                candidate
            }
        }
    }
}
