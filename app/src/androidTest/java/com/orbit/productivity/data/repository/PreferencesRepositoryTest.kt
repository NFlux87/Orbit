package com.orbit.productivity.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.*
import com.orbit.productivity.notifications.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class PreferencesRepositoryTest {
    private lateinit var db: OrbitDatabase
    private val clock = Clock.fixed(Instant.parse("2026-10-05T12:00:00Z"), ZoneOffset.UTC)
    private val reconciler = object : ReminderReconciler {
        override suspend fun reconcile(reason: ReconcileReason, fromReceiver: Boolean) {}
        override suspend fun cancelTaskNotification(occurrenceId: Long) {}
        override suspend fun cancelHabitNotifications(habitId: Long, epochDay: Long?) {}
    }
    @Before fun open() { db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, OrbitDatabase::class.java).build() }
    @After fun close() { db.close() }
    @Test fun offOnSkipsElapsedButDefaultChangeDoesNotCancelLiveDelivery() = runBlocking {
        val prefs = PreferencesRepository(db, reconciler, clock)
        prefs.initialize()
        val id = db.tasks().insert(TaskEntity(title="Persisted task",description="",priority="HIGH",dueEpochDay=20731,
            dueMinuteOfDay=720, repeatRuleJson="{\"kind\":\"none\"}",createdAt=clock.millis(),updatedAt=clock.millis()))
        val occurrenceId = db.tasks().insertOccurrences(listOf(TaskOccurrenceEntity(taskId=id,occurrenceKey="once",dueEpochDay=20731,
            dueMinuteOfDay=720,titleSnapshot="Persisted task",descriptionSnapshot="",prioritySnapshot="HIGH"))).single()
        val due = ReminderEventEntity("task/$occurrenceId/0","TASK",taskOccurrenceId=occurrenceId,offsetMinutes=0,triggerAtMillis=clock.millis()-1000)
        val future = due.copy(key="task/$occurrenceId/5",offsetMinutes=5,triggerAtMillis=clock.millis()+60_000)
        db.reminders().upsert(due); db.reminders().upsert(future)
        prefs.defaultReminder(30)
        Assert.assertEquals("PENDING",db.reminders().get(due.key)!!.state)
        prefs.notifications(false)
        prefs.notifications(true)
        Assert.assertEquals("SKIPPED",db.reminders().get(due.key)!!.state)
        Assert.assertEquals("PENDING",db.reminders().get(future.key)!!.state)
        Assert.assertEquals("Persisted task",db.tasks().task(id)!!.title)
        Assert.assertEquals(30,prefs.current().defaultTaskReminderOffsetMinutes)
    }
}
