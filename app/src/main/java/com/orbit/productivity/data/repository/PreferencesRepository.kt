package com.orbit.productivity.data.repository

import androidx.room.withTransaction
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.AppPreferencesEntity
import com.orbit.productivity.notifications.ReminderReconciler
import com.orbit.productivity.notifications.ReconcileReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class PreferencesRepository(private val db: OrbitDatabase, private val reminders: ReminderReconciler, private val clock: java.time.Clock) {
    val preferences = db.preferences().observe().map { it ?: AppPreferencesEntity() }
    suspend fun initialize() = db.preferences().initialize(AppPreferencesEntity())
    suspend fun current() = db.preferences().get() ?: AppPreferencesEntity()
    private suspend fun update(change: (AppPreferencesEntity) -> AppPreferencesEntity) = withContext(Dispatchers.IO) {
        db.withTransaction { db.preferences().save(change(current())) }
    }
    suspend fun destination(route: String) { require(route in setOf("notes", "tasks", "calendar", "habits")); update { it.copy(lastDestination = route) } }
    suspend fun notesSort(sort: String) { require(sort in setOf("MODIFIED", "CREATED", "ALPHABETICAL")); update { it.copy(notesSort = sort) } }
    suspend fun theme(value: String) { require(value in setOf("DARK_HIGH_CONTRAST", "OLED_BLACK")); update { it.copy(theme = value) } }
    suspend fun notifications(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val previous = current()
                if (enabled && !previous.notificationsEnabled) db.reminders().skipElapsed(clock.millis())
                db.preferences().save(previous.copy(notificationsEnabled = enabled))
            }
        }
        reminders.reconcile(ReconcileReason.PREFERENCES_CHANGE)
    }
    suspend fun defaultReminder(offset: Int?) { require(offset == null || offset in setOf(0, 5, 10, 30, 60, 1440)); update { it.copy(defaultTaskReminderOffsetMinutes = offset) }; reminders.reconcile(ReconcileReason.PREFERENCES_CHANGE) }
}
