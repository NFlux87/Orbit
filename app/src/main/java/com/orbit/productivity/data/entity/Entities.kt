package com.orbit.productivity.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "notes")
data class NoteEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String = "",
    val documentJson: String, val plainText: String = "", val searchText: String = "", val sortTitle: String = "",
    val createdAt: Long, val updatedAt: Long, val pinned: Boolean = false, val archived: Boolean = false)
@Entity(tableName = "note_images", foreignKeys = [ForeignKey(entity = NoteEntity::class,
    parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("noteId"), Index(value = ["relativePath"], unique = true)])
data class NoteImageEntity(@PrimaryKey val id: String, val noteId: Long, val relativePath: String,
    val mimeType: String, val width: Int, val height: Int, val createdAt: Long)
@Entity(tableName = "tasks")
data class TaskEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String,
    val description: String, val priority: String, val dueEpochDay: Long?, val dueMinuteOfDay: Int?,
    val repeatRuleJson: String, val createdAt: Long, val updatedAt: Long, val generatedThroughEpochDay: Long? = null)
@Entity(tableName = "task_occurrences", foreignKeys = [ForeignKey(entity = TaskEntity::class,
    parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskId"), Index(value = ["taskId", "occurrenceKey"], unique = true), Index("dueEpochDay")])
data class TaskOccurrenceEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val taskId: Long,
    val occurrenceKey: String, val dueEpochDay: Long?, val dueMinuteOfDay: Int?, val titleSnapshot: String,
    val descriptionSnapshot: String, val prioritySnapshot: String, val completedAt: Long? = null)
@Entity(tableName = "task_reminders", primaryKeys = ["taskId", "offsetMinutes"],
    foreignKeys = [ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE)], indices = [Index("taskId")])
data class TaskReminderEntity(val taskId: Long, val offsetMinutes: Int)
@Entity(tableName = "habits")
data class HabitEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
    val description: String, val iconKey: String, val startEpochDay: Long, val reminderMinuteOfDay: Int?,
    val createdAt: Long, val updatedAt: Long)
@Entity(tableName = "habit_schedules", primaryKeys = ["habitId", "effectiveEpochDay"],
    foreignKeys = [ForeignKey(entity = HabitEntity::class, parentColumns = ["id"], childColumns = ["habitId"], onDelete = ForeignKey.CASCADE)], indices = [Index("habitId")])
data class HabitScheduleEntity(val habitId: Long, val effectiveEpochDay: Long, val anchorEpochDay: Long, val scheduleJson: String)
@Entity(tableName = "habit_entries", primaryKeys = ["habitId", "epochDay"],
    foreignKeys = [ForeignKey(entity = HabitEntity::class, parentColumns = ["id"], childColumns = ["habitId"], onDelete = ForeignKey.CASCADE)], indices = [Index("habitId")])
data class HabitEntryEntity(val habitId: Long, val epochDay: Long, val completedAt: Long)
@Entity(tableName = "app_preferences")
data class AppPreferencesEntity(@PrimaryKey val id: Int = 1, val theme: String = "DARK_HIGH_CONTRAST",
    val notificationsEnabled: Boolean = true, val defaultTaskReminderOffsetMinutes: Int? = null,
    val lastDestination: String = "notes", val notesSort: String = "MODIFIED")
@Entity(tableName = "reminder_events", foreignKeys = [
    ForeignKey(entity = TaskOccurrenceEntity::class, parentColumns = ["id"], childColumns = ["taskOccurrenceId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = HabitEntity::class, parentColumns = ["id"], childColumns = ["habitId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskOccurrenceId"), Index("habitId"), Index(value = ["state", "triggerAtMillis"])])
data class ReminderEventEntity(@PrimaryKey val key: String, val kind: String, val taskOccurrenceId: Long? = null,
    val habitId: Long? = null, val scheduledEpochDay: Long? = null, val offsetMinutes: Int? = null,
    val isSnooze: Boolean = false, val triggerAtMillis: Long, val state: String = "PENDING", val deliveredAtMillis: Long? = null) {
    init { require((taskOccurrenceId != null) xor (habitId != null)) }
}
