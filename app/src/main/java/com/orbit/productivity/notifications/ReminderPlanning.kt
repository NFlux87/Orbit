package com.orbit.productivity.notifications

import com.orbit.productivity.data.entity.ReminderEventEntity
import java.time.LocalDate
import java.time.ZoneId

object ReminderPlanning {
    fun localInstant(date: LocalDate, minute: Int, zone: ZoneId): Long {
        require(minute in 0..1439)
        return date.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
    }
    fun merge(previous: ReminderEventEntity?, desired: ReminderEventEntity, now: Long, allowCatchUp: Boolean, rearmChanged: Boolean = true): ReminderEventEntity {
        if (previous != null && previous.triggerAtMillis == desired.triggerAtMillis) {
            if (previous.state != "CANCELLED") return previous
            if (desired.triggerAtMillis <= now) return desired.copy(state = "SKIPPED")
        }
        if (previous?.state == "DELIVERED" && !rearmChanged) return previous.copy(triggerAtMillis = desired.triggerAtMillis)
        if (desired.triggerAtMillis <= now && (!allowCatchUp || previous != null)) return desired.copy(state = "SKIPPED")
        return desired
    }
    fun ownerTag(event: ReminderEventEntity): String = event.taskOccurrenceId?.let { "task/$it" }
        ?: "habit/${event.habitId}/${event.scheduledEpochDay}"
    fun chooseDue(rows: List<ReminderEventEntity>): List<ReminderEventEntity> = rows.groupBy(::ownerTag).values.map { group ->
        group.maxWith(compareBy<ReminderEventEntity> { it.triggerAtMillis }.thenBy { it.isSnooze }.thenBy { it.key })
    }
}
