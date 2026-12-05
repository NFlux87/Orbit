package com.orbit.productivity.data.repository

import androidx.room.withTransaction
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.TaskEntity
import com.orbit.productivity.data.entity.TaskOccurrenceEntity
import com.orbit.productivity.data.entity.TaskReminderEntity
import com.orbit.productivity.domain.model.CalendarRule
import com.orbit.productivity.domain.model.OrbitJson
import com.orbit.productivity.domain.model.Priority
import com.orbit.productivity.domain.model.TaskDraft
import com.orbit.productivity.domain.model.TaskOccurrence
import com.orbit.productivity.domain.usecase.OccurrenceGenerator
import com.orbit.productivity.notifications.ReconcileReason
import com.orbit.productivity.notifications.ReminderReconciler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.time.Clock
import java.time.LocalDate

/** A corrupt restored definition is kept intact and is reported alongside its rows. */
data class TaskScheduleError(val taskId: Long, val title: String, val message: String)
data class TaskPage(val rows: List<TaskOccurrence>, val total: Int)
data class TaskDetail(val item: TaskOccurrence, val reminderOffsets: Set<Int>, val scheduleError: String?)
class TaskSaveException(val savedTaskId: Long, cause: Exception) :
    IllegalStateException("Your task was stored, but scheduling could not finish. Retry Save Task; your draft is retained.", cause)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TaskRepository(
    private val db: OrbitDatabase,
    private val clock: Clock,
    private val reminders: ReminderReconciler
) {
    private val writes = Mutex()
    private val dao = db.tasks()

    fun observePage(completed: Boolean, offset: Int = 0): Flow<TaskPage> {
        require(offset >= 0)
        return combine(
            dao.observeOccurrencesPage(completed, LocalDate.now(clock).toEpochDay(), PAGE_SIZE, offset),
            dao.countOccurrences(completed), dao.observeTasks()
        ) { rows, count, tasks ->
            val owners = tasks.associateBy { it.id }
            TaskPage(rows.mapNotNull { row -> owners[row.taskId]?.let { TaskOccurrence(row, it) } }, count)
        }.flowOn(Dispatchers.IO)
    }

    fun observeRange(from: LocalDate, to: LocalDate): Flow<List<TaskOccurrence>> {
        require(from <= to)
        return combine(dao.observeRange(from.toEpochDay(), to.toEpochDay()), dao.observeTasks()) { rows, tasks ->
            val owners = tasks.associateBy { it.id }
            rows.mapNotNull { row -> owners[row.taskId]?.let { TaskOccurrence(row, it) } }
        }.flowOn(Dispatchers.IO)
    }

    fun observeDetail(occurrenceId: Long): Flow<TaskDetail?> = dao.observeOccurrence(occurrenceId).flatMapLatest { row ->
        if (row == null) flowOf(null)
        else combine(dao.observeTask(row.taskId), dao.observeReminders(row.taskId)) { task, offsets ->
            task?.let { TaskDetail(TaskOccurrence(row, it), offsets.map { offset -> offset.offsetMinutes }.toSet(), ruleError(it)) }
        }
    }.flowOn(Dispatchers.IO)

    fun observeScheduleErrors(): Flow<List<TaskScheduleError>> = dao.observeTasks().map { tasks ->
        tasks.mapNotNull { task -> ruleError(task)?.let { TaskScheduleError(task.id, task.title, it) } }
    }.flowOn(Dispatchers.IO)

    suspend fun getDraft(id: Long): TaskDraft? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val task = dao.task(id) ?: return@withTransaction null
            TaskDraft(task.title, task.description, Priority.valueOf(task.priority),
                task.dueEpochDay?.let(LocalDate::ofEpochDay), task.dueMinuteOfDay, decodeRule(task),
                dao.reminders(id).map { it.offsetMinutes }.toSet())
        }
    }

    suspend fun save(draft: TaskDraft, id: Long? = null): Long = withContext(Dispatchers.IO) {
        validate(draft)
        val cancelCards = mutableSetOf<Long>()
        val savedId = writes.withLock {
            val today = LocalDate.now(clock)
            val now = clock.millis()
            val json = OrbitJson.encodeToString<CalendarRule>(draft.rule)
            val result = db.withTransaction {
                val previous = id?.let { dao.task(it) ?: error("This task no longer exists.") }
                if (previous != null) decodeRule(previous) // Never overwrite an unreadable restored record.
                val entity = TaskEntity(id = previous?.id ?: 0, title = draft.title.trim(), description = draft.description,
                    priority = draft.priority.name, dueEpochDay = draft.dueDate?.toEpochDay(),
                    dueMinuteOfDay = draft.dueMinuteOfDay, repeatRuleJson = json,
                    createdAt = previous?.createdAt ?: now, updatedAt = now,
                    generatedThroughEpochDay = previous?.generatedThroughEpochDay)
                val taskId = previous?.id ?: dao.insert(entity)
                val task = entity.copy(id = taskId)
                val oldOffsets = dao.reminders(taskId).map { it.offsetMinutes }.toSet()
                dao.clearReminders(taskId)
                dao.insertReminders(draft.reminders.sorted().map { TaskReminderEntity(taskId, it) })
                if (previous == null) {
                    if (draft.rule == CalendarRule.None) dao.insertOccurrences(listOf(occurrence(task, "once", draft.dueDate)))
                    taskId
                } else {
                    val oldRule = decodeRule(previous)
                    val scheduleChanged = previous.dueEpochDay != task.dueEpochDay ||
                        previous.dueMinuteOfDay != task.dueMinuteOfDay || oldRule != draft.rule
                    val existing = dao.occurrences(taskId)
                    dao.descriptions(taskId, task.title, task.description, task.priority)
                    if (scheduleChanged || oldOffsets != draft.reminders) {
                        existing.filter { it.completedAt == null }.forEach {
                            db.reminders().cancelTask(it.id)
                            cancelCards += it.id
                        }
                    }
                    if (oldRule == CalendarRule.None && draft.rule == CalendarRule.None) {
                        // A completed snapshot remains immutable; editing a definition never reopens it.
                        existing.firstOrNull { it.occurrenceKey == "once" && it.completedAt == null }?.let {
                            dao.updateOccurrence(occurrence(task, "once", draft.dueDate).copy(id = it.id))
                        }
                        if (existing.none { it.occurrenceKey == "once" }) {
                            dao.insertOccurrences(listOf(occurrence(task, "once", draft.dueDate)))
                        }
                        dao.update(task.copy(generatedThroughEpochDay = null))
                    } else if (scheduleChanged) {
                        // Historical overdue scheduling and all completed snapshots are deliberately retained.
                        dao.deleteFuture(taskId, today.toEpochDay())
                        existing.filter { it.completedAt == null && it.dueEpochDay == null }.forEach { dao.deleteOccurrence(it.id) }
                        if (draft.rule == CalendarRule.None) {
                            val once = dao.occurrences(taskId).firstOrNull { it.occurrenceKey == "once" }
                            if (once == null) dao.insertOccurrences(listOf(occurrence(task, "once", draft.dueDate)))
                            // A preserved overdue/completed once is not converted to a new pending copy.
                            dao.update(task.copy(generatedThroughEpochDay = null))
                        } else {
                            val horizon = today.plusDays(HORIZON_DAYS)
                            insertRange(task, draft.rule, today, horizon)
                            insertSparseNext(task, draft.rule, horizon)
                            // This cutover intentionally does not regenerate historical dates under the new rule.
                            dao.update(task.copy(generatedThroughEpochDay = maxOf(horizon, draft.dueDate!!.minusDays(1)).toEpochDay()))
                        }
                    } else dao.update(task)
                    taskId
                }
            }
            try {
                cancelCards.forEach { reminders.cancelTaskNotification(it) }
                val saved = dao.task(result) ?: error("This task no longer exists.")
                generateThrough(saved, today.plusDays(HORIZON_DAYS))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                throw TaskSaveException(result, error)
            }
            result
        }
        try {
            reminders.reconcile(ReconcileReason.DATA_CHANGE)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw TaskSaveException(savedId, error)
        }
        savedId
    }

    /** Chunked contiguous history catch-up; sparse alarm rows never advance this watermark. */
    suspend fun ensureOccurrencesThrough(end: LocalDate): Unit = withContext(Dispatchers.IO) {
        writes.withLock {
            val horizon = maxOf(end, LocalDate.now(clock).plusDays(HORIZON_DAYS))
            var after = 0L
            while (true) {
                val batch = dao.tasksAfter(after, OWNER_BATCH)
                if (batch.isEmpty()) break
                for (task in batch) {
                    if (ruleError(task) == null) generateThrough(task, horizon)
                    after = task.id
                }
            }
        }
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
    }

    suspend fun setCompleted(occurrenceId: Long, completed: Boolean): Unit = withContext(Dispatchers.IO) {
        writes.withLock {
            db.withTransaction {
                val row = dao.occurrence(occurrenceId) ?: return@withTransaction
                if (completed) dao.complete(occurrenceId, clock.millis()) else if (row.completedAt != null) dao.undo(occurrenceId)
                db.reminders().cancelTask(occurrenceId)
            }
        }
        reminders.cancelTaskNotification(occurrenceId)
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
    }

    suspend fun delete(taskId: Long): Unit = withContext(Dispatchers.IO) {
        val cards = writes.withLock {
            db.withTransaction {
                val ids = dao.occurrences(taskId).map { it.id }
                ids.forEach { db.reminders().cancelTask(it) }
                dao.delete(taskId)
                ids
            }
        }
        cards.forEach { reminders.cancelTaskNotification(it) }
        reminders.reconcile(ReconcileReason.DATA_CHANGE)
    }

    private suspend fun generateThrough(initial: TaskEntity, end: LocalDate) {
        val rule = decodeRule(initial)
        if (rule == CalendarRule.None) return
        var task = initial
        val anchor = LocalDate.ofEpochDay(requireNotNull(task.dueEpochDay))
        var from = task.generatedThroughEpochDay?.let { LocalDate.ofEpochDay(it).plusDays(1) } ?: anchor
        from = maxOf(anchor, from)
        while (from <= end) {
            val chunkEnd = minOf(end, from.plusDays(GENERATION_CHUNK_DAYS - 1))
            val advanced = db.withTransaction {
                // Owner deletion/edit from another writer cannot be resurrected.
                val current = dao.task(task.id) ?: return@withTransaction null
                if (current.repeatRuleJson != task.repeatRuleJson || current.dueEpochDay != task.dueEpochDay) return@withTransaction null
                insertRange(current, rule, from, chunkEnd)
                current.copy(generatedThroughEpochDay = chunkEnd.toEpochDay()).also { dao.update(it) }
            }
            task = advanced ?: return
            from = chunkEnd.plusDays(1)
        }
        db.withTransaction {
            dao.task(task.id)?.takeIf { it.repeatRuleJson == task.repeatRuleJson && it.dueEpochDay == task.dueEpochDay }
                ?.let { insertSparseNext(it, rule, maxOf(end, anchor.minusDays(1))) }
        }
    }

    private suspend fun insertRange(task: TaskEntity, rule: CalendarRule, from: LocalDate, to: LocalDate) {
        val anchor = LocalDate.ofEpochDay(requireNotNull(task.dueEpochDay))
        val completedDates = dao.completedDates(task.id, from.toEpochDay(), to.toEpochDay()).toHashSet()
        val rows = OccurrenceGenerator.dates(rule, anchor, from, to)
            .filter { it.toEpochDay() !in completedDates }
            .map { occurrence(task, it.toString(), it) }.toList()
        if (rows.isNotEmpty()) dao.insertOccurrences(rows)
    }

    private suspend fun insertSparseNext(task: TaskEntity, rule: CalendarRule, horizon: LocalDate) {
        val anchor = LocalDate.ofEpochDay(requireNotNull(task.dueEpochDay))
        val from = horizon.plusDays(1)
        val completedDates = dao.completedDates(task.id, from.toEpochDay(), LocalDate.MAX.toEpochDay()).toHashSet()
        var next = OccurrenceGenerator.nextOnOrAfter(rule, anchor, from)
        while (next != null && next.toEpochDay() in completedDates) {
            next = OccurrenceGenerator.nextOnOrAfter(rule, anchor, next.plusDays(1))
        }
        next?.let { dao.insertOccurrences(listOf(occurrence(task, it.toString(), it))) }
    }

    private fun occurrence(task: TaskEntity, key: String, date: LocalDate?) = TaskOccurrenceEntity(
        taskId = task.id, occurrenceKey = key, dueEpochDay = date?.toEpochDay(), dueMinuteOfDay = task.dueMinuteOfDay,
        titleSnapshot = task.title, descriptionSnapshot = task.description, prioritySnapshot = task.priority)

    private fun decodeRule(task: TaskEntity): CalendarRule {
        try {
            val rule = OrbitJson.decodeFromString<CalendarRule>(task.repeatRuleJson)
            OccurrenceGenerator.validate(rule)
            require(rule == CalendarRule.None || task.dueEpochDay != null) { "Repeating tasks need a date." }
            require(task.dueMinuteOfDay == null || task.dueMinuteOfDay in 0..1439 && task.dueEpochDay != null) { "Invalid task time." }
            Priority.valueOf(task.priority)
            return rule
        } catch (error: Exception) {
            throw IllegalArgumentException("This task's saved schedule cannot be read. Its data has been retained.", error)
        }
    }

    private fun ruleError(task: TaskEntity): String? = try { decodeRule(task); null } catch (error: IllegalArgumentException) { error.message }

    companion object {
        const val PAGE_SIZE = 50
        private const val OWNER_BATCH = 32
        private const val GENERATION_CHUNK_DAYS = 180L
        private const val HORIZON_DAYS = 60L
        val REMINDER_OFFSETS = setOf(0, 5, 10, 30, 60, 1440)
        fun validate(draft: TaskDraft) {
            require(draft.title.isNotBlank()) { "Enter a task title." }
            require(draft.dueMinuteOfDay == null || draft.dueDate != null) { "Choose a date before adding a time." }
            require(draft.dueMinuteOfDay == null || draft.dueMinuteOfDay in 0..1439) { "Choose a valid time." }
            OccurrenceGenerator.validate(draft.rule)
            require(draft.rule == CalendarRule.None || draft.dueDate != null) { "Repeating tasks need a date." }
            require(draft.reminders.all { it in REMINDER_OFFSETS }) { "Choose a supported reminder." }
            require(draft.reminders.isEmpty() || draft.dueDate != null && draft.dueMinuteOfDay != null) { "Add a date and time to enable reminders." }
        }
    }
}
