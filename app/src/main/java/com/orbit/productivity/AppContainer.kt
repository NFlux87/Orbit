package com.orbit.productivity

import android.content.Context
import androidx.room.Room
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.repository.*
import com.orbit.productivity.notifications.ReminderCoordinator
import com.orbit.productivity.utils.NoteImageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Clock

class AppContainer(context: Context) {
    val clock: Clock = object : Clock() {
        override fun getZone(): java.time.ZoneId = java.time.ZoneId.systemDefault()
        override fun withZone(zone: java.time.ZoneId): Clock = Clock.system(zone)
        override fun instant(): java.time.Instant = java.time.Instant.now()
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database = Room.databaseBuilder(context.applicationContext, OrbitDatabase::class.java, "orbit.db").build()
    val reminders = ReminderCoordinator(context.applicationContext, database, clock)
    val images = NoteImageStore(context.applicationContext, clock)
    val notes = NoteRepository(database, images, clock, scope)
    val tasks = TaskRepository(database, clock, reminders)
    val habits = HabitRepository(database, clock, reminders)
    val preferences = PreferencesRepository(database, reminders, clock)
}
