package com.orbit.productivity.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.*
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.OccurrenceGenerator
import com.orbit.productivity.domain.usecase.HabitStatisticsCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import java.time.*
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.atomic.AtomicBoolean

// The ledger is authoritative. One alarm wakes the process; no Activity timer is involved.
data class ReminderStatus(val notificationsAllowed: Boolean = false, val taskChannelAllowed: Boolean = false,
    val habitChannelAllowed: Boolean = false, val exactAllowed: Boolean = false, val error: String? = null)
class ReminderCoordinator(private val context: Context, private val db: OrbitDatabase, private val clock: Clock) : ReminderReconciler {
    val notifications = NotificationFactory(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val mutex = Mutex()
    private val dirty = AtomicBoolean(false)
    private val mutableStatus = MutableStateFlow(ReminderStatus())
    val status = mutableStatus.asStateFlow()
    private val tick: PendingIntent get() = PendingIntent.getBroadcast(context, 0,
        Intent().setClassName(context, "com.orbit.productivity.notifications.AlarmTriggerReceiver")
            .setAction("com.orbit.productivity.ALARM_TICK").setData(Uri.parse("orbit://alarm/next")),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun refreshStatus() {
        mutableStatus.value = mutableStatus.value.copy(
            notificationsAllowed = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled(),
            taskChannelAllowed = notifications.allowed("TASK"), habitChannelAllowed = notifications.allowed("HABIT"),
            exactAllowed = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
    }
    override suspend fun cancelTaskNotification(occurrenceId: Long) { notifications.cancelTask(occurrenceId) }
    override suspend fun cancelHabitNotifications(habitId: Long, epochDay: Long?) {
        if (epochDay != null) notifications.cancelHabit(habitId, epochDay)
        else notifications.manager.activeNotifications.filter { it.tag?.startsWith("habit/$habitId/") == true }
            .forEach { notifications.manager.cancel(it.tag, 0) }
    }
    private fun overflow() {
        WorkManager.getInstance(context).enqueueUniqueWork("orbit-reminder-reconcile", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReminderReconcileWorker>().build())
    }
    override suspend fun reconcile(reason: ReconcileReason, fromReceiver: Boolean) =
        reconcileWithin(reason, if (fromReceiver) SystemClock.elapsedRealtime() + 6000 else Long.MAX_VALUE)
    private suspend fun reconcileWithin(reason: ReconcileReason, deadline: Long) = withContext(Dispatchers.IO) {
        dirty.set(true)
        val lockOwner = Any()
        val acquired = if (deadline != Long.MAX_VALUE) withTimeoutOrNull(maxOf(1, deadline - SystemClock.elapsedRealtime())) { mutex.lock(lockOwner); true } ?: false
            else { mutex.lock(lockOwner); true }
        if (!acquired) { if (mutex.holdsLock(lockOwner)) mutex.unlock(lockOwner); overflow(); return@withContext }
        try {
            do {
                dirty.set(false)
                refreshStatus()
                val now = clock.millis()
                val zone = ZoneId.systemDefault()
                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                val preferences = db.preferences().get() ?: AppPreferencesEntity()
                if (!preferences.notificationsEnabled) {
                    alarms.cancel(tick)
                    notifications.manager.cancelAll()
                    return@withContext
                }
                if (reason == ReconcileReason.PERMISSION_CHANGE) db.reminders().skipElapsed(now)
                // Existing elapsed events are handled before potentially expensive materialization.
                dispatchDue(now, today, zone, deadline)
                if (SystemClock.elapsedRealtime() >= deadline) { scheduleEarliest(); overflow(); return@withContext }
                val allowCatchUp = reason in setOf(ReconcileReason.BOOT, ReconcileReason.APP_START, ReconcileReason.APP_RESUME, ReconcileReason.ALARM, ReconcileReason.RECOVERY)
                var cursor = 0L
                while (true) {
                    val tasks = db.tasks().tasksAfter(cursor, 32)
                    if (tasks.isEmpty()) break
                    for (task in tasks) {
                        if (SystemClock.elapsedRealtime() >= deadline) { dirty.set(true); scheduleEarliest(); overflow(); return@withContext }
                        try { db.withTransaction { db.tasks().task(task.id)?.let { planTask(it, now, today, zone, allowCatchUp, reason == ReconcileReason.DATA_CHANGE, deadline) } } }
                        catch (error: IllegalArgumentException) { recordError(task.id, error) }
                        catch (error: SerializationException) { recordError(task.id, error) }
                        cursor = task.id
                    }
                }
                cursor = 0
                while (true) {
                    val habits = db.habits().habitsAfter(cursor, 32)
                    if (habits.isEmpty()) break
                    for (habit in habits) {
                        if (SystemClock.elapsedRealtime() >= deadline) { dirty.set(true); scheduleEarliest(); overflow(); return@withContext }
                        try { db.withTransaction { db.habits().habit(habit.id)?.let { planHabit(it, now, today, zone, allowCatchUp, reason == ReconcileReason.DATA_CHANGE) } } }
                        catch (error: IllegalArgumentException) { recordError(habit.id, error) }
                        catch (error: SerializationException) { recordError(habit.id, error) }
                        cursor = habit.id
                    }
                }
                dispatchDue(clock.millis(), today, zone, deadline)
                scheduleEarliest()
                if (SystemClock.elapsedRealtime() >= deadline && dirty.get()) { overflow(); return@withContext }
            } while (dirty.get())
        } finally { mutex.unlock(lockOwner) }
    }
    private fun recordError(owner: Long, error: Exception) {
        Log.e("OrbitReminders", "Invalid schedule for owner $owner", error)
        mutableStatus.value = mutableStatus.value.copy(error = "A saved schedule could not be read. Open its details to correct it.")
    }
    private suspend fun merge(event: ReminderEventEntity, now: Long, allowCatchUp: Boolean, rearmChanged: Boolean) {
        val previous = db.reminders().get(event.key)
        val planned = ReminderPlanning.merge(previous, event, now, allowCatchUp, rearmChanged)
        if (planned != previous) db.reminders().upsert(planned)
    }
    private suspend fun planTask(task: TaskEntity, now: Long, today: LocalDate, zone: ZoneId, allowCatchUp: Boolean, rearmChanged: Boolean, deadline: Long) {
        val offsets = db.tasks().reminders(task.id).map { it.offsetMinutes }.toSet()
        if (offsets.isEmpty() || task.dueEpochDay == null || task.dueMinuteOfDay == null) return
        val rule = OrbitJson.decodeFromString<CalendarRule>(task.repeatRuleJson)
        OccurrenceGenerator.validate(rule)
        if (rule != CalendarRule.None) {
            val anchor = LocalDate.ofEpochDay(task.dueEpochDay)
            var date = OccurrenceGenerator.nextOnOrAfter(rule, anchor, today.minusDays(1))
            var futureAdded = false
            val completedDates = db.tasks().completedDates(task.id, today.minusDays(1).toEpochDay(), LocalDate.MAX.toEpochDay()).toHashSet()
            while (date != null) {
                if (SystemClock.elapsedRealtime() >= deadline) { dirty.set(true); return }
                if (date.toEpochDay() !in completedDates) {
                    db.tasks().insertOccurrences(listOf(TaskOccurrenceEntity(taskId = task.id, occurrenceKey = date.toString(),
                        dueEpochDay = date.toEpochDay(), dueMinuteOfDay = task.dueMinuteOfDay,
                        titleSnapshot = task.title, descriptionSnapshot = task.description, prioritySnapshot = task.priority)))
                    if (date > today) {
                        if (futureAdded) break
                        futureAdded = true
                    }
                }
                date = OccurrenceGenerator.nextOnOrAfter(rule, anchor, date.plusDays(1))
            }
        }
        for (row in db.tasks().reminderOccurrences(task.id, today.minusDays(1).toEpochDay())) {
            if (SystemClock.elapsedRealtime() >= deadline) { dirty.set(true); return }
            val date = row.dueEpochDay?.let(LocalDate::ofEpochDay) ?: continue
            val minute = row.dueMinuteOfDay ?: continue
            val dueAt = ReminderPlanning.localInstant(date, minute, zone)
            val desired = offsets.map { offset -> ReminderEventEntity("task/${row.id}/$offset", "TASK", taskOccurrenceId = row.id,
                scheduledEpochDay = date.toEpochDay(), offsetMinutes = offset, triggerAtMillis = dueAt - offset * 60_000L) }
            db.withTransaction {
                for (old in db.reminders().taskEvents(row.id)) if (!old.isSnooze && old.offsetMinutes !in offsets && old.state == "PENDING") db.reminders().state(old.key, "CANCELLED")
                for (event in desired) merge(event, now, allowCatchUp, rearmChanged)
            }
        }
    }
    private suspend fun history(id: Long): List<HabitSchedule> = db.habits().schedules(id).map {
        HabitSchedule(LocalDate.ofEpochDay(it.effectiveEpochDay), LocalDate.ofEpochDay(it.anchorEpochDay), OrbitJson.decodeFromString<HabitFrequency>(it.scheduleJson))
    }
    private fun goalMet(date: LocalDate, start: LocalDate, frequency: HabitFrequency.WeeklyTarget, entries: Set<LocalDate>): Boolean {
        val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val end = monday.plusDays(6)
        val goal = minOf(frequency.target, 7 - maxOf(0, java.time.temporal.ChronoUnit.DAYS.between(monday, maxOf(start, monday))).toInt())
        return entries.count { it >= maxOf(start, monday) && it <= end && it <= date } >= goal
    }
    private suspend fun planHabit(habit: HabitEntity, now: Long, today: LocalDate, zone: ZoneId, allowCatchUp: Boolean, rearmChanged: Boolean) {
        val history = history(habit.id)
        val start = LocalDate.ofEpochDay(habit.startEpochDay)
        val entries = recentEntries(habit.id, today)
        val minute = habit.reminderMinuteOfDay
        val desired = mutableSetOf<String>()
        if (minute != null) {
            var date = maxOf(today, start)
            var futureFound = false
            // Jump scheduled intervals; a flexible goal skips directly to the next Monday when met.
            var iterations = 0
            while (iterations++ < 32 && !futureFound) {
                val schedule = HabitStatisticsCalculator.effectiveSchedule(history, date) ?: break
                val nextRevision = history.firstOrNull { it.effectiveDate > date }
                val frequency = schedule.frequency
                if (frequency is HabitFrequency.Scheduled) {
                    val next = OccurrenceGenerator.nextOnOrAfter(frequency.rule, schedule.anchor, date) ?: break
                    if (nextRevision != null && next >= nextRevision.effectiveDate) { date = nextRevision.effectiveDate; continue }
                    date = next
                } else if (frequency is HabitFrequency.WeeklyTarget && goalMet(date, start, frequency, entries)) {
                    date = date.with(TemporalAdjusters.next(DayOfWeek.MONDAY)); continue
                }
                if (date !in entries && HabitStatisticsCalculator.isEligible(start, history, date)) {
                    val event = ReminderEventEntity("habit/${habit.id}/${date.toEpochDay()}", "HABIT", habitId = habit.id,
                        scheduledEpochDay = date.toEpochDay(), triggerAtMillis = ReminderPlanning.localInstant(date, minute, zone))
                    desired += event.key
                    merge(event, now, allowCatchUp, rearmChanged)
                    futureFound = event.triggerAtMillis > now
                }
                date = date.plusDays(1)
            }
        }
        for (old in db.reminders().pendingHabitEvents(habit.id)) if (!old.isSnooze && old.key !in desired) db.reminders().state(old.key, "CANCELLED")
    }
    private suspend fun valid(event: ReminderEventEntity, now: Long, today: LocalDate, zone: ZoneId): Pair<TaskOccurrenceEntity?, HabitEntity?>? {
        if (!notifications.allowed(event.kind)) return null
        if (event.taskOccurrenceId != null) {
            val row = db.tasks().occurrence(event.taskOccurrenceId) ?: return null
            if (row.completedAt != null || row.dueEpochDay == null || row.dueMinuteOfDay == null) return null
            val dueAt = ReminderPlanning.localInstant(LocalDate.ofEpochDay(row.dueEpochDay), row.dueMinuteOfDay, zone)
            if (!event.isSnooze && (db.tasks().reminders(row.taskId).none { it.offsetMinutes == event.offsetMinutes } ||
                event.triggerAtMillis != dueAt - (event.offsetMinutes ?: 0) * 60_000L)) return null
            if (dueAt < now - 86_400_000L) return null
            return row to null
        }
        val habit = db.habits().habit(event.habitId!!) ?: return null
        if (event.scheduledEpochDay != today.toEpochDay()) return null
        if (habit.reminderMinuteOfDay == null) return null
        if (!event.isSnooze && event.triggerAtMillis != ReminderPlanning.localInstant(today, habit.reminderMinuteOfDay, zone)) return null
        val history = history(habit.id)
        val start = LocalDate.ofEpochDay(habit.startEpochDay)
        if (!HabitStatisticsCalculator.isEligible(start, history, today)) return null
        val entries = recentEntries(habit.id, today)
        if (today in entries) return null
        val frequency = HabitStatisticsCalculator.effectiveSchedule(history, today)?.frequency
        if (frequency is HabitFrequency.WeeklyTarget && goalMet(today, start, frequency, entries)) return null
        return null to habit
    }
    private suspend fun dispatchDue(now: Long, today: LocalDate, zone: ZoneId, deadline: Long) {
        while (SystemClock.elapsedRealtime() < deadline) {
            val due = db.reminders().due(now, 192)
            if (due.isEmpty()) return
            val active = notifications.activeEventKeys()
            val owners = ReminderPlanning.chooseDue(due).take(32)
            for (candidate in owners) {
                if (SystemClock.elapsedRealtime() >= deadline) break
                db.withTransaction {
                    val siblings = if (candidate.taskOccurrenceId != null) db.reminders().taskDue(candidate.taskOccurrenceId, now)
                        else db.reminders().habitDue(candidate.habitId!!, candidate.scheduledEpochDay!!, now)
                    val event = ReminderPlanning.chooseDue(siblings).singleOrNull() ?: return@withTransaction
                    for (other in siblings) if (other.key != event.key) db.reminders().state(other.key, "SKIPPED")
                    val owner = try { valid(event, now, today, zone) }
                        catch (error: IllegalArgumentException) { recordError(event.habitId ?: event.taskOccurrenceId!!, error); null }
                        catch (error: SerializationException) { recordError(event.habitId ?: event.taskOccurrenceId!!, error); null }
                    if (owner == null) { db.reminders().state(event.key, "SKIPPED"); return@withTransaction }
                    try {
                        notifications.post(event, owner.first, owner.second, today, active)
                        db.reminders().state(event.key, "DELIVERED", now)
                    } catch (_: SecurityException) {
                        db.reminders().state(event.key, "SKIPPED")
                        refreshStatus()
                    }
                }
            }
        }
        if (db.reminders().due(now, 1).isNotEmpty()) { dirty.set(true); overflow() }
    }
    private suspend fun scheduleEarliest() {
        val event = db.reminders().earliest()
        if (event == null) { alarms.cancel(tick); return }
        val whenAt = maxOf(clock.millis() + 1000, event.triggerAtMillis)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, tick); return }
            catch (_: SecurityException) { refreshStatus() }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, tick)
    }
    suspend fun action(action: String, ownerId: Long, day: Long?) = withContext(Dispatchers.IO) {
        val now = clock.millis()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (action == "TASK_DONE" || action == "TASK_SNOOZE") {
            notifications.cancelTask(ownerId)
            db.withTransaction {
                val row = db.tasks().occurrence(ownerId)
                if (row == null || row.completedAt != null) { db.reminders().cancelTask(ownerId); return@withTransaction }
                if (action == "TASK_DONE") { db.tasks().complete(ownerId, now); db.reminders().cancelTask(ownerId) }
                else db.reminders().upsert(ReminderEventEntity("task-snooze/$ownerId", "TASK", taskOccurrenceId = ownerId,
                    scheduledEpochDay = row.dueEpochDay, isSnooze = true, triggerAtMillis = now + 600_000))
            }
        } else if ((action == "HABIT_DONE" || action == "HABIT_REMIND_LATER") && day != null) {
            notifications.cancelHabit(ownerId, day)
            db.withTransaction {
                val habit = db.habits().habit(ownerId) ?: return@withTransaction
                val date = LocalDate.ofEpochDay(day)
                val eligible = date <= today && HabitStatisticsCalculator.isEligible(LocalDate.ofEpochDay(habit.startEpochDay), history(ownerId), date)
                val done = db.habits().entryExists(ownerId, day)
                if (!eligible || done) { db.reminders().cancelHabit(ownerId, day); return@withTransaction }
                if (action == "HABIT_DONE") { db.habits().complete(HabitEntryEntity(ownerId, day, now)); db.reminders().cancelHabit(ownerId, day) }
                else if (date == today && Instant.ofEpochMilli(now + 600_000).atZone(zone).toLocalDate() == date)
                    db.reminders().upsert(ReminderEventEntity("habit-snooze/$ownerId/$day", "HABIT", habitId = ownerId,
                        scheduledEpochDay = day, isSnooze = true, triggerAtMillis = now + 600_000))
            }
        }
    }
    private suspend fun recentEntries(id: Long, today: LocalDate): Set<LocalDate> = db.habits().entriesBetween(id,
        today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay(), today.toEpochDay())
        .map { LocalDate.ofEpochDay(it.epochDay) }.toSet()
    suspend fun actionAndReconcile(action: String, ownerId: Long, day: Long?) {
        val deadline = SystemClock.elapsedRealtime() + 6000
        action(action, ownerId, day)
        reconcileWithin(ReconcileReason.DATA_CHANGE, deadline)
    }
}
