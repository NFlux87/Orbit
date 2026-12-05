package com.orbit.productivity.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.orbit.productivity.data.dao.*
import com.orbit.productivity.data.entity.*

@Database(entities = [NoteEntity::class, NoteImageEntity::class, TaskEntity::class,
    TaskOccurrenceEntity::class, TaskReminderEntity::class, HabitEntity::class,
    HabitScheduleEntity::class, HabitEntryEntity::class, AppPreferencesEntity::class,
    ReminderEventEntity::class], version = 1, exportSchema = true)
abstract class OrbitDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
    abstract fun tasks(): TaskDao
    abstract fun habits(): HabitDao
    abstract fun preferences(): PreferencesDao
    abstract fun reminders(): ReminderDao
}
