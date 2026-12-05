package com.orbit.productivity.ui.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbit.productivity.data.repository.PreferencesRepository
import com.orbit.productivity.data.repository.TaskRepository
import com.orbit.productivity.data.repository.TaskSaveException
import com.orbit.productivity.domain.model.CalendarRule
import com.orbit.productivity.domain.model.Priority
import com.orbit.productivity.domain.model.TaskDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

enum class RepeatMode { NONE, DAILY, WEEKLY, MONTHLY, CUSTOM }
enum class CustomRepeatUnit { DAYS, WEEKS }
data class TaskFormState(
    val title: String = "", val description: String = "", val date: LocalDate? = null, val minute: Int? = null,
    val priority: Priority = Priority.NONE, val reminders: Set<Int> = emptySet(),
    val repeatMode: RepeatMode = RepeatMode.NONE, val customUnit: CustomRepeatUnit = CustomRepeatUnit.DAYS,
    val interval: String = "1", val weekdays: Set<Int> = emptySet(), val loading: Boolean = true,
    val saving: Boolean = false, val dirty: Boolean = false, val saved: Boolean = false,
    val error: String? = null, val loadError: Boolean = false, val editingSeries: Boolean = false
)

class TaskFormViewModel(private val repository: TaskRepository, private val preferences: PreferencesRepository,
    private val clock: Clock, private val handle: SavedStateHandle, private val taskId: Long?,
    private val initialDate: LocalDate?) : ViewModel() {
    private var defaultOffset: Int? = handle["taskForm.defaultOffset"]
    private var remindersEdited: Boolean = handle["taskForm.remindersEdited"] ?: false
    private var defaultApplied: Boolean = handle["taskForm.defaultApplied"] ?: false
    private var storedId: Long? = handle["taskForm.storedId"] ?: taskId
    private val _state = MutableStateFlow(restore())
    val state: StateFlow<TaskFormState> = _state.asStateFlow()

    init { load() }

    fun load() = viewModelScope.launch {
        if (handle.get<Boolean>("taskForm.initialized") == true) {
            _state.update { it.copy(loading = false) }
            return@launch
        }
        _state.update { it.copy(loading = true, error = null, loadError = false) }
        try {
            defaultOffset = preferences.current().defaultTaskReminderOffsetMinutes
            val draft = if (taskId != null) repository.getDraft(taskId) ?: error("This task no longer exists.")
                else TaskDraft(dueDate = initialDate)
            _state.value = fromDraft(draft)
            handle["taskForm.initialized"] = true
            persist()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            _state.update { it.copy(loading = false, loadError = true, error = error.message ?: "Unable to open this task.") }
        }
    }

    private fun fromDraft(draft: TaskDraft): TaskFormState {
        val mode = when (val rule = draft.rule) {
            CalendarRule.None -> RepeatMode.NONE
            is CalendarRule.Days -> if (rule.interval == 1) RepeatMode.DAILY else RepeatMode.CUSTOM
            is CalendarRule.Weeks -> if (rule.interval == 1) RepeatMode.WEEKLY else RepeatMode.CUSTOM
            is CalendarRule.Months -> RepeatMode.MONTHLY
        }
        val rule = draft.rule
        return TaskFormState(title = draft.title, description = draft.description, date = draft.dueDate,
            minute = draft.dueMinuteOfDay, priority = draft.priority, reminders = draft.reminders, repeatMode = mode,
            customUnit = if (rule is CalendarRule.Weeks) CustomRepeatUnit.WEEKS else CustomRepeatUnit.DAYS,
            interval = when (rule) { is CalendarRule.Days -> rule.interval.toString(); is CalendarRule.Weeks -> rule.interval.toString(); else -> "1" },
            weekdays = (rule as? CalendarRule.Weeks)?.weekdays ?: setOf((draft.dueDate ?: LocalDate.now(clock)).dayOfWeek.value),
            loading = false, editingSeries = taskId != null && rule != CalendarRule.None)
    }

    fun title(value: String) = change { it.copy(title = value) }
    fun description(value: String) = change { it.copy(description = value) }
    fun date(value: LocalDate?) = change { it.copy(date = value, minute = if (value == null) null else it.minute) }
    fun minute(value: Int?) {
        change { old ->
            val selected = if (taskId == null && value != null && !remindersEdited && !defaultApplied) {
                defaultApplied = true
                defaultOffset?.let { setOf(it) } ?: emptySet()
            } else old.reminders
            old.copy(minute = value, reminders = selected)
        }
    }
    fun priority(value: Priority) = change { it.copy(priority = value) }
    fun reminders(value: Set<Int>) { remindersEdited = true; change { it.copy(reminders = value) } }
    fun repeatMode(value: RepeatMode) = change {
        it.copy(repeatMode = value, weekdays = if (value == RepeatMode.WEEKLY && it.repeatMode != RepeatMode.WEEKLY)
            setOf((it.date ?: LocalDate.now(clock)).dayOfWeek.value) else it.weekdays)
    }
    fun customUnit(value: CustomRepeatUnit) = change { it.copy(customUnit = value) }
    fun interval(value: String) = change { it.copy(interval = value.filter(Char::isDigit)) }
    fun weekday(day: Int, selected: Boolean) = change { it.copy(weekdays = if (selected) it.weekdays + day else it.weekdays - day) }

    private fun change(transform: (TaskFormState) -> TaskFormState) {
        if (state.value.loading || state.value.saving || state.value.loadError) return
        _state.update { transform(it).copy(dirty = true, error = null) }
        persist()
    }

    fun save() {
        if (state.value.loading || state.value.saving || state.value.loadError) return
        val draft = try { draft().also(TaskRepository::validate) } catch (error: IllegalArgumentException) {
            _state.update { it.copy(error = error.message) }; return
        }
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                storedId = repository.save(draft, storedId)
                _state.update { it.copy(saving = false, dirty = false, saved = true) }
                persist()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (error is TaskSaveException) {
                    storedId = error.savedTaskId
                    handle["taskForm.storedId"] = storedId
                }
                _state.update { it.copy(saving = false, error = error.message ?: "Unable to save. Your draft is retained.") }
            }
        }
    }

    private fun draft(): TaskDraft {
        val value = state.value
        val interval = if (value.repeatMode == RepeatMode.CUSTOM) value.interval.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("Enter a positive whole-number interval.") else 1
        val rule = when (value.repeatMode) {
            RepeatMode.NONE -> CalendarRule.None
            RepeatMode.DAILY -> CalendarRule.Days()
            RepeatMode.WEEKLY -> CalendarRule.Weeks(weekdays = value.weekdays)
            RepeatMode.MONTHLY -> CalendarRule.Months(dayOfMonth = value.date?.dayOfMonth ?: 1)
            RepeatMode.CUSTOM -> if (value.customUnit == CustomRepeatUnit.DAYS) CalendarRule.Days(interval)
                else CalendarRule.Weeks(interval, value.weekdays)
        }
        return TaskDraft(value.title, value.description, value.priority, value.date, value.minute, rule,
            if (value.date != null && value.minute != null) value.reminders else emptySet())
    }

    private fun persist() {
        val value = state.value
        handle["taskForm.storedId"] = storedId
        handle["taskForm.title"] = value.title
        handle["taskForm.description"] = value.description
        handle["taskForm.date"] = value.date?.toEpochDay()
        handle["taskForm.minute"] = value.minute
        handle["taskForm.priority"] = value.priority.name
        handle["taskForm.reminders"] = value.reminders.toIntArray()
        handle["taskForm.repeatMode"] = value.repeatMode.name
        handle["taskForm.customUnit"] = value.customUnit.name
        handle["taskForm.interval"] = value.interval
        handle["taskForm.weekdays"] = value.weekdays.toIntArray()
        handle["taskForm.dirty"] = value.dirty
        handle["taskForm.editingSeries"] = value.editingSeries
        handle["taskForm.defaultOffset"] = defaultOffset
        handle["taskForm.remindersEdited"] = remindersEdited
        handle["taskForm.defaultApplied"] = defaultApplied
    }

    private fun restore() = TaskFormState(title = handle["taskForm.title"] ?: "", description = handle["taskForm.description"] ?: "",
        date = handle.get<Long>("taskForm.date")?.let(LocalDate::ofEpochDay), minute = handle["taskForm.minute"],
        priority = Priority.valueOf(handle["taskForm.priority"] ?: "NONE"),
        reminders = handle.get<IntArray>("taskForm.reminders")?.toSet() ?: emptySet(),
        repeatMode = RepeatMode.valueOf(handle["taskForm.repeatMode"] ?: "NONE"),
        customUnit = CustomRepeatUnit.valueOf(handle["taskForm.customUnit"] ?: "DAYS"), interval = handle["taskForm.interval"] ?: "1",
        weekdays = handle.get<IntArray>("taskForm.weekdays")?.toSet() ?: emptySet(),
        dirty = handle["taskForm.dirty"] ?: false, editingSeries = handle["taskForm.editingSeries"] ?: false)
}
