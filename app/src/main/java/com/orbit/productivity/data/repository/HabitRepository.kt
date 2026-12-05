package com.orbit.productivity.data.repository

import androidx.room.withTransaction
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.*
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.HabitStatisticsCalculator
import com.orbit.productivity.notifications.*
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class HabitRepository(private val db: OrbitDatabase, private val clock: Clock, private val reminders: ReminderReconciler) {
    companion object { val icons = listOf("fitness", "book", "code", "water", "study", "meditation", "walk", "sleep") }
    private fun decode(rows: List<HabitScheduleEntity>) = rows.map {
        HabitSchedule(LocalDate.ofEpochDay(it.effectiveEpochDay), LocalDate.ofEpochDay(it.anchorEpochDay),
            OrbitJson.decodeFromString<HabitFrequency>(it.scheduleJson).also(HabitStatisticsCalculator::validate))
    }
    fun observeHabit(id: Long): Flow<HabitBundle?> = combine(db.habits().observeHabit(id), db.habits().observeSchedules(id), db.habits().observeEntries(id)) { entity, schedules, entries ->
        entity?.let {
            try { HabitBundle(Habit(it), decode(schedules), entries.mapTo(hashSetOf()) { row -> LocalDate.ofEpochDay(row.epochDay) }) }
            catch (error: Exception) { HabitBundle(Habit(it), emptyList(), emptySet(), "Unable to read this habit's schedule: ${error.message}") }
        }
    }.flowOn(Dispatchers.Default)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeAll(): Flow<List<HabitBundle>> = db.habits().observeAll().flatMapLatest { rows ->
        if (rows.isEmpty()) flowOf(emptyList()) else combine(rows.map { observeHabit(it.id) }) { bundles -> bundles.filterNotNull() }
    }

    suspend fun getDraft(id: Long): HabitDraft? = withContext(Dispatchers.IO) {
        val entity = db.habits().habit(id) ?: return@withContext null
        val history = decode(db.habits().schedules(id))
        val schedule = history.lastOrNull() ?: error("Habit has no schedule")
        HabitDraft(entity.name, entity.description, entity.iconKey, LocalDate.ofEpochDay(entity.startEpochDay), entity.reminderMinuteOfDay, schedule.frequency)
    }

    suspend fun save(draft: HabitDraft, id: Long? = null): Long = withContext(Dispatchers.IO) {
        require(draft.name.isNotBlank()) { "Enter a habit name" }
        require(draft.iconKey in icons) { "Choose a supported icon" }
        require(draft.reminderMinuteOfDay == null || draft.reminderMinuteOfDay in 0..1439) { "Choose a valid reminder time" }
        HabitStatisticsCalculator.validate(draft.frequency)
        val today = LocalDate.now(clock)
        val result = db.withTransaction {
            val existing = id?.let { db.habits().habit(it) ?: error("Habit no longer exists") }
            val now = clock.millis()
            val entity = HabitEntity(existing?.id ?: 0, draft.name.trim(), draft.description, draft.iconKey,
                existing?.startEpochDay ?: draft.startDate.toEpochDay(), draft.reminderMinuteOfDay, existing?.createdAt ?: now, now)
            val ownerId = if (existing == null) db.habits().insert(entity) else { db.habits().update(entity); existing.id }
            val start = LocalDate.ofEpochDay(entity.startEpochDay)
            val history = if (existing == null) emptyList() else decode(db.habits().schedules(ownerId))
            if (history.lastOrNull()?.frequency != draft.frequency) {
                val effective = if (today < start || existing == null) start else today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
                db.habits().schedule(HabitScheduleEntity(ownerId, effective.toEpochDay(), effective.toEpochDay(), OrbitJson.encodeToString(draft.frequency)))
            }
            db.reminders().cancelHabit(ownerId)
            ownerId
        }
        reminders.cancelHabitNotifications(result)
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
        result
    }

    suspend fun setCompleted(habitId: Long, date: LocalDate, completed: Boolean) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val habit = db.habits().habit(habitId) ?: error("Habit no longer exists")
            require(date <= LocalDate.now(clock)) { "Future dates cannot be completed" }
            require(HabitStatisticsCalculator.isEligible(LocalDate.ofEpochDay(habit.startEpochDay), decode(db.habits().schedules(habitId)), date)) { "Not scheduled for this date" }
            if (completed) db.habits().complete(HabitEntryEntity(habitId, date.toEpochDay(), clock.millis()))
            else db.habits().undo(habitId, date.toEpochDay())
            db.reminders().cancelHabit(habitId, date.toEpochDay())
        }
        reminders.cancelHabitNotifications(habitId, date.toEpochDay())
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        db.withTransaction { db.reminders().cancelHabit(id); db.habits().delete(id) }
        reminders.cancelHabitNotifications(id)
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
    }
}
