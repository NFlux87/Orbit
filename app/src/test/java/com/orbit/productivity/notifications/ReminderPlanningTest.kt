package com.orbit.productivity.notifications

import com.orbit.productivity.data.entity.ReminderEventEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReminderPlanningTest {
    @Test fun dstGapAndOverlapResolveOnce() {
        val zone = ZoneId.of("Europe/Berlin")
        val gap = Instant.ofEpochMilli(ReminderPlanning.localInstant(LocalDate.parse("2026-03-29"), 150, zone)).atZone(zone)
        assertEquals(LocalTime.of(3,30), gap.toLocalTime())
        val overlap = Instant.ofEpochMilli(ReminderPlanning.localInstant(LocalDate.parse("2026-10-25"), 150, zone)).atZone(zone)
        assertEquals(ZoneOffset.ofHours(2), overlap.offset)
    }
    private fun event(offset: Int, trigger: Long) = ReminderEventEntity("task/7/$offset", "TASK", taskOccurrenceId=7, offsetMinutes=offset, triggerAtMillis=trigger)
    @Test fun independentOffsetsCollapseOnlyWhenOverdue() {
        val early = event(5, 100)
        val atTime = event(0, 400)
        assertNotEquals(early.key, atTime.key)
        val unrelated = ReminderEventEntity("task/8/0", "TASK", taskOccurrenceId=8, triggerAtMillis=400)
        assertEquals(setOf(atTime, unrelated), ReminderPlanning.chooseDue(listOf(early, atTime, unrelated)).toSet())
    }
    @Test fun deliveredEventIsNotReplayedOnOrdinaryReconcile() {
        val pending = event(0, 400)
        val delivered = pending.copy(state="DELIVERED", deliveredAtMillis=401)
        assertEquals(delivered, ReminderPlanning.merge(delivered, pending, 900, true))
    }
    @Test fun timezoneReinterpretationDoesNotReplayDeliveredOffset() {
        val delivered = event(0,400).copy(state="DELIVERED", deliveredAtMillis=401)
        val moved = event(0,1200)
        assertEquals("DELIVERED", ReminderPlanning.merge(delivered,moved,900,false,rearmChanged=false).state)
        assertEquals("PENDING", ReminderPlanning.merge(delivered,moved,900,false,rearmChanged=true).state)
    }
    @Test fun completionUndoDoesNotReplayPastAlarm() {
        val pending = event(0, 400)
        assertEquals("SKIPPED", ReminderPlanning.merge(pending.copy(state="CANCELLED"), pending, 900, true).state)
        assertEquals("PENDING", ReminderPlanning.merge(event(0,1200).copy(state="CANCELLED"),event(0,1200),900,false).state)
    }
    @Test fun enablingOnlyPlansFutureEvents() {
        assertEquals("SKIPPED", ReminderPlanning.merge(null,event(0,400),900,false).state)
        assertEquals("PENDING", ReminderPlanning.merge(null,event(0,1200),900,false).state)
    }
}
