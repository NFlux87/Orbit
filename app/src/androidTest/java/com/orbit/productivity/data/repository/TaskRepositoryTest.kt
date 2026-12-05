package com.orbit.productivity.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.AppPreferencesEntity
import com.orbit.productivity.data.entity.ReminderEventEntity
import com.orbit.productivity.domain.model.CalendarRule
import com.orbit.productivity.domain.model.Priority
import com.orbit.productivity.domain.model.TaskDraft
import com.orbit.productivity.notifications.ReconcileReason
import com.orbit.productivity.notifications.ReminderCoordinator
import com.orbit.productivity.notifications.ReminderPlanning
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Disk-backed private Room databases and the real reminder coordinator, never repository mocks. */
@RunWith(AndroidJUnit4::class)
class TaskRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: OrbitDatabase
    private lateinit var coordinator: ReminderCoordinator
    private lateinit var repository: TaskRepository
    private lateinit var databaseName: String
    private val today = LocalDate.of(2026, 10, 5)
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val clock: Clock get() = Clock.fixed(today.atTime(12, 0).atZone(zone).toInstant(), zone)

    @Before fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "task-repository-${UUID.randomUUID()}.db"
        reopen()
    }
    private fun reopen() {
        database = Room.databaseBuilder(context, OrbitDatabase::class.java, databaseName).build()
        coordinator = ReminderCoordinator(context, database, clock)
        repository = TaskRepository(database, clock, coordinator)
    }
    @After fun close() = runBlocking {
        database.preferences().save(AppPreferencesEntity(notificationsEnabled = false))
        coordinator.reconcile(ReconcileReason.PREFERENCES_CHANGE)
        database.close()
        context.deleteDatabase(databaseName)
        Unit
    }

    @Test fun occurrencesAreUniqueAndContiguousDespiteSparseAlarmRows() = runBlocking {
        val anchor = today.minusDays(2)
        val id = repository.save(TaskDraft("Read", dueDate = anchor, rule = CalendarRule.Days(3)))
        val horizon = today.plusDays(60)
        val initial = database.tasks().occurrences(id)
        assertEquals(initial.size, initial.map { it.occurrenceKey }.toSet().size)
        assertTrue(initial.all { it.occurrenceKey == LocalDate.ofEpochDay(it.dueEpochDay!!).toString() })
        assertEquals(horizon.toEpochDay(), database.tasks().task(id)!!.generatedThroughEpochDay)
        assertTrue(initial.any { it.dueEpochDay!! > horizon.toEpochDay() })
        val extended = today.plusDays(100)
        repository.ensureOccurrencesThrough(extended)
        repository.ensureOccurrencesThrough(extended)
        val reloaded = database.tasks().occurrences(id)
        assertEquals(reloaded.size, reloaded.map { it.occurrenceKey }.toSet().size)
        val expected = generateSequence(anchor) { it.plusDays(3) }.takeWhile { it <= extended }.toList()
        assertEquals(expected, reloaded.filter { it.dueEpochDay!! <= extended.toEpochDay() }.map { LocalDate.ofEpochDay(it.dueEpochDay!!) })
        assertEquals(extended.toEpochDay(), database.tasks().task(id)!!.generatedThroughEpochDay)
    }

    @Test fun sparseSchedulePersistsNextWithoutJumpingWatermark() = runBlocking {
        val id = repository.save(TaskDraft("Annual check", dueDate = today, rule = CalendarRule.Days(365)))
        val rows = database.tasks().occurrences(id)
        assertEquals(listOf(today.toEpochDay(), today.plusDays(365).toEpochDay()), rows.map { it.dueEpochDay })
        assertEquals(today.plusDays(60).toEpochDay(), database.tasks().task(id)!!.generatedThroughEpochDay)
        repository.ensureOccurrencesThrough(today.plusDays(400))
        assertEquals(listOf(today.toEpochDay(), today.plusDays(365).toEpochDay(), today.plusDays(730).toEpochDay()),
            database.tasks().occurrences(id).map { it.dueEpochDay })
    }

    @Test fun completingOneOccurrenceCancelsOffsetsAndSnoozeOnlyForItAndSurvivesReload() = runBlocking {
        val id = repository.save(TaskDraft("Assignment", dueDate = today.plusDays(2), dueMinuteOfDay = 900,
            rule = CalendarRule.Days(), reminders = setOf(0, 5)))
        val rows = database.tasks().occurrences(id)
        val chosen = rows[0]
        val next = rows[1]
        val chosenEvents = database.reminders().taskEvents(chosen.id)
        assertEquals(setOf(0, 5), chosenEvents.mapNotNull { it.offsetMinutes }.toSet())
        assertEquals(2, chosenEvents.size)
        database.reminders().upsert(ReminderEventEntity("task-snooze/${chosen.id}", "TASK", taskOccurrenceId = chosen.id,
            scheduledEpochDay = chosen.dueEpochDay, isSnooze = true, triggerAtMillis = clock.millis() + 600_000))
        repository.setCompleted(chosen.id, true)
        val completedAt = database.tasks().occurrence(chosen.id)!!.completedAt
        repository.setCompleted(chosen.id, true)
        assertEquals(completedAt, database.tasks().occurrence(chosen.id)!!.completedAt)
        assertTrue(database.reminders().taskEvents(chosen.id).all { it.state == "CANCELLED" })
        assertNull(database.tasks().occurrence(next.id)!!.completedAt)
        assertTrue(database.reminders().taskEvents(next.id).all { it.state == "PENDING" })
        assertEquals(rows.size, database.tasks().occurrences(id).size)
        database.close()
        reopen()
        assertEquals(completedAt, database.tasks().occurrence(chosen.id)!!.completedAt)
        repository.setCompleted(chosen.id, false)
        assertNull(database.tasks().occurrence(chosen.id)!!.completedAt)
        assertTrue(database.reminders().taskEvents(chosen.id).filter { !it.isSnooze }.all { it.state == "PENDING" })
        assertEquals("CANCELLED", database.reminders().get("task-snooze/${chosen.id}")!!.state)
    }

    @Test fun realNotificationDoneIsIdempotentAndNeverToggles() = runBlocking {
        val id = repository.save(TaskDraft("Notification target", dueDate = today.plusDays(3), dueMinuteOfDay = 800, reminders = setOf(0)))
        val occurrence = database.tasks().occurrences(id).single()
        coordinator.action("TASK_DONE", occurrence.id, null)
        val completed = database.tasks().occurrence(occurrence.id)!!
        coordinator.action("TASK_DONE", occurrence.id, null)
        assertNotNull(completed.completedAt)
        assertEquals(completed, database.tasks().occurrence(occurrence.id))
        assertEquals("CANCELLED", database.reminders().get("task/${occurrence.id}/0")!!.state)
    }

    @Test fun editSeriesRetainsCompletedSnapshotsAndOverdueScheduleButChangesIncompleteDescriptions() = runBlocking {
        val original = TaskDraft("Old title", "Old description", Priority.LOW, today.minusDays(2), 480, CalendarRule.Days(), setOf(0, 5))
        val id = repository.save(original)
        val oldRows = database.tasks().occurrences(id)
        val completed = oldRows.first { it.dueEpochDay == today.plusDays(1).toEpochDay() }
        repository.setCompleted(completed.id, true)
        val snapshot = database.tasks().occurrence(completed.id)!!
        val overdue = oldRows.first { it.dueEpochDay == today.minusDays(2).toEpochDay() }
        val oldToday = oldRows.first { it.dueEpochDay == today.toEpochDay() }
        repository.save(original.copy(title = "New title", description = "New description", priority = Priority.HIGH,
            dueDate = today, dueMinuteOfDay = 960, reminders = setOf(30)), id)
        assertEquals(snapshot, database.tasks().occurrence(completed.id))
        val retained = database.tasks().occurrence(overdue.id)!!
        assertEquals(overdue.dueEpochDay, retained.dueEpochDay)
        assertEquals(480, retained.dueMinuteOfDay)
        assertEquals("New title", retained.titleSnapshot)
        assertEquals("New description", retained.descriptionSnapshot)
        assertEquals("HIGH", retained.prioritySnapshot)
        assertNull(database.tasks().occurrence(oldToday.id))
        val future = database.tasks().occurrences(id).filter { it.completedAt == null && it.dueEpochDay!! >= today.toEpochDay() }
        assertTrue(future.isNotEmpty())
        assertTrue(future.all { it.dueMinuteOfDay == 960 && it.titleSnapshot == "New title" })
        assertEquals(1, database.tasks().occurrences(id).count { it.dueEpochDay == completed.dueEpochDay })
        assertTrue(database.reminders().taskEvents(oldToday.id).isEmpty()) // FK owner cascade removes obsolete ledger rows.
    }

    @Test fun repeatToNoneRetainsHistoryAndStopsFurtherGeneration() = runBlocking {
        val id = repository.save(TaskDraft("Series", dueDate = today.minusDays(2), rule = CalendarRule.Days()))
        val before = database.tasks().occurrences(id)
        val completed = before.first { it.dueEpochDay == today.minusDays(1).toEpochDay() }
        repository.setCompleted(completed.id, true)
        val completedSnapshot = database.tasks().occurrence(completed.id)!!
        repository.save(TaskDraft("Standalone", dueDate = today.plusDays(4)), id)
        repository.ensureOccurrencesThrough(today.plusYears(1))
        val after = database.tasks().occurrences(id)
        assertEquals(3, after.size) // one overdue, one completed history row, one pending once.
        assertEquals(completedSnapshot, database.tasks().occurrence(completed.id))
        assertEquals(1, after.count { it.occurrenceKey == "once" })
        assertEquals(today.plusDays(4).toEpochDay(), after.single { it.occurrenceKey == "once" }.dueEpochDay)
        assertNull(database.tasks().task(id)!!.generatedThroughEpochDay)
    }

    @Test fun completedOnceIsNotCopiedIntoPendingOnRepeatConversion() = runBlocking {
        val id = repository.save(TaskDraft("Once", dueDate = today))
        val once = database.tasks().occurrences(id).single()
        repository.setCompleted(once.id, true)
        val snapshot = database.tasks().occurrence(once.id)!!
        repository.save(TaskDraft("Daily", dueDate = today, rule = CalendarRule.Days()), id)
        repository.ensureOccurrencesThrough(today.plusDays(90))
        val rows = database.tasks().occurrences(id)
        assertEquals(snapshot, database.tasks().occurrence(once.id))
        assertEquals(1, rows.count { it.dueEpochDay == today.toEpochDay() })
        assertTrue(rows.any { it.dueEpochDay == today.plusDays(1).toEpochDay() && it.completedAt == null })
    }

    @Test fun changedDueTimeRearmsFutureOffsetsAndRemovingOffsetsCancelsThem() = runBlocking {
        val draft = TaskDraft("Timed", dueDate = today.plusDays(2), dueMinuteOfDay = 900, reminders = setOf(0, 5))
        val id = repository.save(draft)
        val row = database.tasks().occurrences(id).single()
        val old = database.reminders().get("task/${row.id}/0")!!
        repository.save(draft.copy(dueMinuteOfDay = 960), id)
        val changed = database.reminders().get("task/${row.id}/0")!!
        assertEquals("PENDING", changed.state)
        assertEquals(old.triggerAtMillis + 3_600_000, changed.triggerAtMillis)
        assertEquals(ReminderPlanning.localInstant(today.plusDays(2), 960, zone), changed.triggerAtMillis)
        assertEquals(2, database.reminders().taskEvents(row.id).size)
        repository.save(draft.copy(dueMinuteOfDay = 960, reminders = emptySet()), id)
        assertTrue(database.reminders().taskEvents(row.id).all { it.state == "CANCELLED" })
        assertTrue(database.tasks().reminders(id).isEmpty())
    }

    @Test fun undatedAndAllDayOncePersistAndPagingLoadsFiftyRows() = runBlocking {
        val undated = repository.save(TaskDraft("Undated"))
        val allDay = repository.save(TaskDraft("All day", dueDate = today))
        repeat(50) { repository.save(TaskDraft("Pending $it")) }
        assertEquals("once", database.tasks().occurrences(undated).single().occurrenceKey)
        assertNull(database.tasks().occurrences(undated).single().dueEpochDay)
        assertNull(database.tasks().occurrences(allDay).single().dueMinuteOfDay)
        val first = repository.observePage(false).first()
        val second = repository.observePage(false, 50).first()
        assertEquals(52, first.total)
        assertEquals(50, first.rows.size)
        assertEquals(2, second.rows.size)
        assertEquals(allDay, first.rows.first().task.id)
        assertTrue(first.rows.map { it.id }.toSet().intersect(second.rows.map { it.id }.toSet()).isEmpty())
    }

    @Test fun invalidRestoredRuleReportsErrorAndNeverErasesTheRecord() = runBlocking {
        val id = repository.save(TaskDraft("Preserve me", dueDate = today))
        val original = database.tasks().task(id)!!
        database.tasks().update(original.copy(repeatRuleJson = "{\"kind\":\"future_unknown_rule\"}"))
        repository.ensureOccurrencesThrough(today.plusDays(100))
        val issue = repository.observeScheduleErrors().first().single()
        assertEquals(id, issue.taskId)
        assertTrue(issue.message.contains("retained"))
        assertEquals("{\"kind\":\"future_unknown_rule\"}", database.tasks().task(id)!!.repeatRuleJson)
        assertEquals(1, database.tasks().occurrences(id).size)
        assertEquals(id, repository.observePage(false).first().rows.single().task.id)
    }
}
