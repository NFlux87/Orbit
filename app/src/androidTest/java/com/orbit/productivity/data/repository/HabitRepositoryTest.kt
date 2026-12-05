package com.orbit.productivity.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.ReminderEventEntity
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.notifications.*
import java.time.*
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HabitRepositoryTest {
    private lateinit var db: OrbitDatabase
    private lateinit var repository: HabitRepository
    private val clock = Clock.fixed(Instant.parse("2026-10-05T12:00:00Z"), ZoneOffset.UTC)
    private lateinit var databaseName: String
    private val cancellations = mutableListOf<Pair<Long, Long?>>()
    private val reminders = object : ReminderReconciler {
        override suspend fun reconcile(reason: ReconcileReason, fromReceiver: Boolean) = Unit
        override suspend fun cancelTaskNotification(occurrenceId: Long) = Unit
        override suspend fun cancelHabitNotifications(habitId: Long, epochDay: Long?) { cancellations += habitId to epochDay }
    }
    @Before fun setup() {
        databaseName = "habit-test-${UUID.randomUUID()}.db"
        db = Room.databaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, OrbitDatabase::class.java, databaseName).build()
        repository = HabitRepository(db, clock, reminders)
    }
    @After fun cleanup() { db.close(); InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(databaseName) }

    @Test fun doneIsUniqueCorrectionPersistsAndCancelsOnlyReferencedDate() = runBlocking {
        val today = LocalDate.of(2026,10,5)
        val id = repository.save(HabitDraft(name = "Read", startDate = today.minusDays(10), frequency = HabitFrequency.WeeklyTarget(3)))
        db.reminders().upsert(ReminderEventEntity("habit/$id/${today.toEpochDay()}", "HABIT", habitId = id, scheduledEpochDay = today.toEpochDay(), triggerAtMillis = clock.millis() + 60000))
        val tomorrow = today.plusDays(1)
        db.reminders().upsert(ReminderEventEntity("habit/$id/${tomorrow.toEpochDay()}", "HABIT", habitId = id, scheduledEpochDay = tomorrow.toEpochDay(), triggerAtMillis = clock.millis() + 86400000))
        repository.setCompleted(id, today, true)
        repository.setCompleted(id, today, true)
        assertEquals(1, db.habits().entries(id).size)
        assertEquals("CANCELLED", db.reminders().get("habit/$id/${today.toEpochDay()}")!!.state)
        assertEquals("PENDING", db.reminders().get("habit/$id/${tomorrow.toEpochDay()}")!!.state)
        assertTrue(cancellations.contains(id to today.toEpochDay()))
        repository.setCompleted(id, today, false)
        assertTrue(db.habits().entries(id).isEmpty())
        repository.setCompleted(id, today.minusDays(1), true)
        db.close()
        db = Room.databaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, OrbitDatabase::class.java, databaseName).build()
        repository = HabitRepository(db, clock, reminders)
        assertEquals(setOf(today.minusDays(1)), repository.observeHabit(id).first()!!.entries)
    }

    @Test fun editStartsStrictlyNextMondayAndKeepsOriginalBoundary() = runBlocking {
        val start = LocalDate.of(2026,9,28)
        val id = repository.save(HabitDraft(name = "Walk", startDate = start))
        repository.setCompleted(id, start, true)
        repository.save(HabitDraft(name = "Walk edited", startDate = LocalDate.of(2026,1,1), frequency = HabitFrequency.WeeklyTarget(2)), id)
        val bundle = repository.observeHabit(id).first()!!
        assertEquals(start, bundle.habit.startDate)
        assertEquals(2, bundle.schedules.size)
        assertEquals(LocalDate.of(2026,10,12), bundle.schedules.last().effectiveDate)
        assertEquals(setOf(start), bundle.entries)
        repository.save(repository.getDraft(id)!!.copy(frequency = HabitFrequency.WeeklyTarget(4)), id)
        assertEquals(2, db.habits().schedules(id).size)
    }

    @Test fun futureStartReplacesInitialScheduleAndInvalidDatesDoNotWrite() = runBlocking {
        val start = LocalDate.of(2026,10,10)
        val id = repository.save(HabitDraft(name = "Future", startDate = start))
        repository.save(repository.getDraft(id)!!.copy(frequency = HabitFrequency.WeeklyTarget(5)), id)
        assertEquals(1, db.habits().schedules(id).size)
        assertEquals(start.toEpochDay(), db.habits().schedules(id).single().effectiveEpochDay)
        try { repository.setCompleted(id, LocalDate.of(2026,10,5), true); fail("Before-start completion accepted") } catch (_: IllegalArgumentException) { }
        try { repository.setCompleted(id, start, true); fail("Future completion accepted") } catch (_: IllegalArgumentException) { }
        assertTrue(db.habits().entries(id).isEmpty())
    }

    @Test fun offScheduleIsRejectedAndDeleteCascadesHistory() = runBlocking {
        val id = repository.save(HabitDraft(name = "Monday", startDate = LocalDate.of(2026,9,28), frequency = HabitFrequency.Scheduled(CalendarRule.Weeks(1, setOf(1)))))
        try { repository.setCompleted(id, LocalDate.of(2026,10,4), true); fail("Sunday completion accepted") } catch (_: IllegalArgumentException) { }
        repository.setCompleted(id, LocalDate.of(2026,9,28), true)
        repository.delete(id)
        assertNull(db.habits().habit(id))
        assertTrue(db.habits().entries(id).isEmpty())
        assertTrue(db.habits().schedules(id).isEmpty())
    }
}
