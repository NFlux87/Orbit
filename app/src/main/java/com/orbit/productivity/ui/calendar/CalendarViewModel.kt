package com.orbit.productivity.ui.calendar

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbit.productivity.data.repository.TaskRepository
import com.orbit.productivity.data.repository.TaskScheduleError
import com.orbit.productivity.domain.model.TaskOccurrence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

data class DayTaskCounts(val pending: Int, val completed: Int)
data class CalendarState(val month: YearMonth, val selectedDate: LocalDate, val rows: List<TaskOccurrence> = emptyList(),
    val counts: Map<LocalDate, DayTaskCounts> = emptyMap(), val loading: Boolean = true, val error: String? = null,
    val scheduleErrors: List<TaskScheduleError> = emptyList(), val busyIds: Set<Long> = emptySet()) {
    val selectedRows: List<TaskOccurrence> get() = rows.filter { it.date == selectedDate }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val repository: TaskRepository, private val clock: Clock, private val saved: SavedStateHandle) : ViewModel() {
    val today: LocalDate get() = LocalDate.now(clock)
    private val month = saved.getStateFlow("calendar.month", YearMonth.from(today).toString())
    private val selected = saved.getStateFlow("calendar.selectedDate", today.toEpochDay())
    private val reload = MutableStateFlow(0)
    private val _state = MutableStateFlow(CalendarState(YearMonth.parse(month.value), LocalDate.ofEpochDay(selected.value)))
    val state: StateFlow<CalendarState> = _state.asStateFlow()
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            combine(month, reload) { value, _ -> value }.flatMapLatest { value ->
                val visible = YearMonth.parse(value)
                _state.update { it.copy(month = visible, loading = true, rows = emptyList(), counts = emptyMap()) }
                refresh(visible)
                repository.observeRange(visible.atDay(1), visible.atEndOfMonth()).catch { error ->
                    if (error is CancellationException) throw error
                    _state.update { it.copy(loading = false, error = error.message ?: "Unable to load the calendar.") }
                }
            }.collect { rows ->
                val counts = rows.groupBy { requireNotNull(it.date) }.mapValues { (_, values) ->
                    DayTaskCounts(values.count { !it.isCompleted }, values.count { it.isCompleted })
                }
                _state.update { it.copy(rows = rows, counts = counts, loading = false) }
            }
        }
        viewModelScope.launch { selected.collect { day -> _state.update { it.copy(selectedDate = LocalDate.ofEpochDay(day)) } } }
        viewModelScope.launch {
            reload.flatMapLatest {
                repository.observeScheduleErrors().catch { error ->
                    if (error is CancellationException) throw error
                    _state.update { it.copy(error = error.message ?: "Unable to read task schedules.") }
                }
            }.collect { issues -> _state.update { it.copy(scheduleErrors = issues) } }
        }
    }

    fun select(date: LocalDate) { saved["calendar.selectedDate"] = date.toEpochDay() }
    fun moveMonth(delta: Long) {
        val target = state.value.month.plusMonths(delta)
        saved["calendar.selectedDate"] = target.atDay(minOf(state.value.selectedDate.dayOfMonth, target.lengthOfMonth())).toEpochDay()
        saved["calendar.month"] = target.toString()
    }
    fun thisMonth() { saved["calendar.selectedDate"] = today.toEpochDay(); saved["calendar.month"] = YearMonth.from(today).toString(); refresh() }
    fun refresh() {
        if (state.value.error != null) {
            _state.update { it.copy(error = null) }
            reload.update { it + 1 }
        }
        refresh(YearMonth.parse(month.value))
    }
    private fun refresh(visible: YearMonth) {
        // A newer month request supersedes the foreground observer, not an in-flight transaction.
        val prior = refreshJob
        refreshJob = viewModelScope.launch {
            prior?.join()
            try {
                repository.ensureOccurrencesThrough(visible.atEndOfMonth())
                _state.update { it.copy(error = null) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(error = error.message ?: "Unable to generate this month's task occurrences.") }
            }
        }
    }
    fun complete(id: Long, value: Boolean) {
        if (id in state.value.busyIds) return
        _state.update { it.copy(busyIds = it.busyIds + id, error = null) }
        viewModelScope.launch {
            try { repository.setCompleted(id, value) }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(error = error.message ?: "Unable to change completion.") }
            } finally { _state.update { it.copy(busyIds = it.busyIds - id) } }
        }
    }
}
