package com.orbit.productivity.data.dao

import androidx.room.*
import com.orbit.productivity.data.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE archived=:archived AND searchText LIKE :query ESCAPE '\\' ORDER BY pinned DESC, CASE WHEN :sort='ALPHABETICAL' THEN sortTitle END ASC, CASE WHEN :sort='CREATED' THEN createdAt WHEN :sort='MODIFIED' THEN updatedAt END DESC, id DESC")
    fun observeList(archived: Boolean, query: String, sort: String): Flow<List<NoteEntity>>
    @Query("SELECT * FROM notes WHERE id=:id") fun observe(id: Long): Flow<NoteEntity?>
    @Query("SELECT * FROM notes WHERE id=:id") suspend fun get(id: Long): NoteEntity?
    @Insert suspend fun insert(note: NoteEntity): Long
    @Query("UPDATE notes SET title=:title, documentJson=:json, plainText=:plain, searchText=:search, sortTitle=:sortTitle, updatedAt=:changedAt WHERE id=:id")
    suspend fun saveContent(id: Long, title: String, json: String, plain: String, search: String, sortTitle: String, changedAt: Long)
    @Query("UPDATE notes SET pinned=:pinned WHERE id=:id") suspend fun pin(id: Long, pinned: Boolean)
    @Query("UPDATE notes SET archived=:archived WHERE id=:id") suspend fun archive(id: Long, archived: Boolean)
    @Query("DELETE FROM notes WHERE id=:id") suspend fun delete(id: Long)
    @Query("SELECT * FROM note_images WHERE noteId=:noteId") fun observeImages(noteId: Long): Flow<List<NoteImageEntity>>
    @Query("SELECT * FROM note_images WHERE noteId=:noteId") suspend fun images(noteId: Long): List<NoteImageEntity>
    @Insert suspend fun insertImages(images: List<NoteImageEntity>)
    @Query("DELETE FROM note_images WHERE id IN (:ids)") suspend fun deleteImages(ids: List<String>)
}
@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY id") suspend fun allTasks(): List<TaskEntity>
    @Query("SELECT * FROM tasks ORDER BY id") fun observeTasks(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM tasks WHERE id>:after ORDER BY id LIMIT :limit") suspend fun tasksAfter(after: Long, limit: Int): List<TaskEntity>
    @Query("SELECT * FROM tasks WHERE id=:id") suspend fun task(id: Long): TaskEntity?
    @Query("SELECT * FROM tasks WHERE id=:id") fun observeTask(id: Long): Flow<TaskEntity?>
    @Insert suspend fun insert(task: TaskEntity): Long
    @Update suspend fun update(task: TaskEntity)
    @Query("DELETE FROM tasks WHERE id=:id") suspend fun delete(id: Long)
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun insertOccurrences(rows: List<TaskOccurrenceEntity>): List<Long>
    @Update suspend fun updateOccurrence(row: TaskOccurrenceEntity)
    @Query("SELECT * FROM task_occurrences WHERE id=:id") suspend fun occurrence(id: Long): TaskOccurrenceEntity?
    @Query("SELECT * FROM task_occurrences WHERE id=:id") fun observeOccurrence(id: Long): Flow<TaskOccurrenceEntity?>
    @Query("SELECT * FROM task_occurrences WHERE taskId=:taskId ORDER BY dueEpochDay, id") suspend fun occurrences(taskId: Long): List<TaskOccurrenceEntity>
    @Query("SELECT dueEpochDay FROM task_occurrences WHERE taskId=:taskId AND completedAt IS NOT NULL AND dueEpochDay BETWEEN :from AND :to") suspend fun completedDates(taskId: Long, from: Long, to: Long): List<Long>
    @Query("SELECT * FROM task_occurrences WHERE taskId=:taskId AND completedAt IS NULL AND dueEpochDay>=:from ORDER BY dueEpochDay LIMIT 1") suspend fun nextIncomplete(taskId: Long, from: Long): TaskOccurrenceEntity?
    @Query("SELECT * FROM task_occurrences WHERE taskId=:taskId AND completedAt IS NULL AND dueEpochDay>=:from ORDER BY dueEpochDay LIMIT 128") suspend fun reminderOccurrences(taskId: Long, from: Long): List<TaskOccurrenceEntity>
    @Query("SELECT * FROM task_occurrences WHERE (completedAt IS NOT NULL)=:completed ORDER BY CASE WHEN completedAt IS NOT NULL THEN -completedAt END, CASE WHEN dueEpochDay IS NULL THEN 1 ELSE 0 END, dueEpochDay, COALESCE(dueMinuteOfDay,-1), CASE prioritySnapshot WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 WHEN 'LOW' THEN 2 ELSE 3 END, id LIMIT :limit")
    fun observeOccurrences(completed: Boolean, limit: Int): Flow<List<TaskOccurrenceEntity>>
    @Query("SELECT COUNT(*) FROM task_occurrences WHERE (completedAt IS NOT NULL)=:completed") fun countOccurrences(completed: Boolean): Flow<Int>
    @Query("SELECT * FROM task_occurrences WHERE (completedAt IS NOT NULL)=:completed ORDER BY CASE WHEN completedAt IS NOT NULL THEN -completedAt END, CASE WHEN dueEpochDay IS NULL THEN 2 WHEN dueEpochDay<:today THEN 0 ELSE 1 END, dueEpochDay, COALESCE(dueMinuteOfDay,-1), CASE prioritySnapshot WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 WHEN 'LOW' THEN 2 ELSE 3 END, id LIMIT :limit OFFSET :offset")
    fun observeOccurrencesPage(completed: Boolean, today: Long, limit: Int, offset: Int): Flow<List<TaskOccurrenceEntity>>
    @Query("SELECT * FROM task_occurrences WHERE dueEpochDay BETWEEN :from AND :to ORDER BY dueEpochDay, COALESCE(dueMinuteOfDay,-1), id") fun observeRange(from: Long, to: Long): Flow<List<TaskOccurrenceEntity>>
    @Query("UPDATE task_occurrences SET completedAt=:at WHERE id=:id AND completedAt IS NULL") suspend fun complete(id: Long, at: Long): Int
    @Query("UPDATE task_occurrences SET completedAt=NULL WHERE id=:id") suspend fun undo(id: Long)
    @Query("UPDATE task_occurrences SET titleSnapshot=:title,descriptionSnapshot=:description,prioritySnapshot=:priority WHERE taskId=:taskId AND completedAt IS NULL") suspend fun descriptions(taskId: Long, title: String, description: String, priority: String)
    @Query("DELETE FROM task_occurrences WHERE taskId=:taskId AND completedAt IS NULL AND dueEpochDay>=:today") suspend fun deleteFuture(taskId: Long, today: Long)
    @Query("DELETE FROM task_occurrences WHERE id=:id") suspend fun deleteOccurrence(id: Long)
    @Query("SELECT * FROM task_reminders WHERE taskId=:id") suspend fun reminders(id: Long): List<TaskReminderEntity>
    @Query("SELECT * FROM task_reminders WHERE taskId=:id") fun observeReminders(id: Long): Flow<List<TaskReminderEntity>>
    @Query("DELETE FROM task_reminders WHERE taskId=:id") suspend fun clearReminders(id: Long)
    @Insert suspend fun insertReminders(rows: List<TaskReminderEntity>)
}
@Dao
interface HabitDao {
    @Query("SELECT * FROM habits ORDER BY createdAt, id") fun observeAll(): Flow<List<HabitEntity>>
    @Query("SELECT * FROM habits WHERE id>:after ORDER BY id LIMIT :limit") suspend fun habitsAfter(after: Long, limit: Int): List<HabitEntity>
    @Query("SELECT * FROM habits WHERE id=:id") suspend fun habit(id: Long): HabitEntity?
    @Query("SELECT * FROM habits WHERE id=:id") fun observeHabit(id: Long): Flow<HabitEntity?>
    @Insert suspend fun insert(habit: HabitEntity): Long
    @Update suspend fun update(habit: HabitEntity)
    @Query("DELETE FROM habits WHERE id=:id") suspend fun delete(id: Long)
    @Query("SELECT * FROM habit_schedules WHERE habitId=:id ORDER BY effectiveEpochDay") suspend fun schedules(id: Long): List<HabitScheduleEntity>
    @Query("SELECT * FROM habit_schedules WHERE habitId=:id ORDER BY effectiveEpochDay") fun observeSchedules(id: Long): Flow<List<HabitScheduleEntity>>
    @Upsert suspend fun schedule(row: HabitScheduleEntity)
    @Query("SELECT * FROM habit_entries WHERE habitId=:id ORDER BY epochDay") suspend fun entries(id: Long): List<HabitEntryEntity>
    @Query("SELECT * FROM habit_entries WHERE habitId=:id AND epochDay BETWEEN :from AND :to ORDER BY epochDay") suspend fun entriesBetween(id: Long, from: Long, to: Long): List<HabitEntryEntity>
    @Query("SELECT EXISTS(SELECT 1 FROM habit_entries WHERE habitId=:id AND epochDay=:day)") suspend fun entryExists(id: Long, day: Long): Boolean
    @Query("SELECT * FROM habit_entries WHERE habitId=:id ORDER BY epochDay") fun observeEntries(id: Long): Flow<List<HabitEntryEntity>>
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun complete(row: HabitEntryEntity): Long
    @Query("DELETE FROM habit_entries WHERE habitId=:id AND epochDay=:day") suspend fun undo(id: Long, day: Long)
}
@Dao
interface PreferencesDao {
    @Query("SELECT * FROM app_preferences WHERE id=1") fun observe(): Flow<AppPreferencesEntity?>
    @Query("SELECT * FROM app_preferences WHERE id=1") suspend fun get(): AppPreferencesEntity?
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun initialize(row: AppPreferencesEntity)
    @Upsert suspend fun save(row: AppPreferencesEntity)
}
@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminder_events WHERE key=:key") suspend fun get(key: String): ReminderEventEntity?
    @Query("SELECT * FROM reminder_events WHERE taskOccurrenceId=:id") suspend fun taskEvents(id: Long): List<ReminderEventEntity>
    @Query("SELECT * FROM reminder_events WHERE habitId=:id") suspend fun habitEvents(id: Long): List<ReminderEventEntity>
    @Query("SELECT * FROM reminder_events WHERE habitId=:id AND state='PENDING'") suspend fun pendingHabitEvents(id: Long): List<ReminderEventEntity>
    @Query("SELECT * FROM reminder_events WHERE taskOccurrenceId=:id AND state='PENDING' AND triggerAtMillis<=:now") suspend fun taskDue(id: Long, now: Long): List<ReminderEventEntity>
    @Query("SELECT * FROM reminder_events WHERE habitId=:id AND scheduledEpochDay=:day AND state='PENDING' AND triggerAtMillis<=:now") suspend fun habitDue(id: Long, day: Long, now: Long): List<ReminderEventEntity>
    @Upsert suspend fun upsert(row: ReminderEventEntity)
    @Query("SELECT * FROM reminder_events WHERE state='PENDING' ORDER BY triggerAtMillis LIMIT 1") suspend fun earliest(): ReminderEventEntity?
    @Query("SELECT * FROM reminder_events WHERE state='PENDING' AND triggerAtMillis<=:now ORDER BY triggerAtMillis LIMIT :limit") suspend fun due(now: Long, limit: Int): List<ReminderEventEntity>
    @Query("UPDATE reminder_events SET state=:state,deliveredAtMillis=:at WHERE key=:key") suspend fun state(key: String, state: String, at: Long? = null)
    @Query("UPDATE reminder_events SET state='CANCELLED' WHERE taskOccurrenceId=:id AND state='PENDING'") suspend fun cancelTask(id: Long)
    @Query("UPDATE reminder_events SET state='CANCELLED' WHERE habitId=:id AND (:day IS NULL OR scheduledEpochDay=:day) AND state='PENDING'") suspend fun cancelHabit(id: Long, day: Long? = null)
    @Query("UPDATE reminder_events SET state='SKIPPED' WHERE state='PENDING' AND triggerAtMillis<=:now") suspend fun skipElapsed(now: Long)
}
