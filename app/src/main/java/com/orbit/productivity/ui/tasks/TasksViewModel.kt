package com.orbit.productivity.ui.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbit.productivity.data.repository.TaskPage
import com.orbit.productivity.data.repository.TaskRepository
import com.orbit.productivity.data.repository.TaskScheduleError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

data class TasksState(val completed: Boolean = false, val offset: Int = 0, val page: TaskPage = TaskPage(emptyList(), 0),
    val loading: Boolean = true, val error: String? = null, val scheduleErrors: List<TaskScheduleError> = emptyList(),
    val busyIds: Set<Long> = emptySet())

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TasksViewModel(private val repository: TaskRepository, private val clock: Clock, private val saved: SavedStateHandle) : ViewModel() {
    private val completed = saved.getStateFlow("tasks.completed", false)
    private val offset = saved.getStateFlow("tasks.offset", 0)
    private val reload = MutableStateFlow(0)
    private val _state = MutableStateFlow(TasksState(completed.value, offset.value))
    val state: StateFlow<TasksState> = _state.asStateFlow()
    val today: LocalDate get() = LocalDate.now(clock)

    init {
        viewModelScope.launch {
            combine(completed, offset, reload) { tab, start, _ -> tab to start }.flatMapLatest { (tab, start) ->
                _state.update { it.copy(completed = tab, offset = start, loading = true) }
                repository.observePage(tab, start).catch { error ->
                    if (error is CancellationException) throw error
                    _state.update { it.copy(loading = false, error = error.message ?: "Unable to load tasks.") }
                }
            }.collect { page ->
                if (offset.value > 0 && page.rows.isEmpty() && page.total <= offset.value) {
                    saved["tasks.offset"] = maxOf(0, ((page.total - 1).coerceAtLeast(0) / TaskRepository.PAGE_SIZE) * TaskRepository.PAGE_SIZE)
                } else _state.update { it.copy(page = page, loading = false) }
            }
        }
        viewModelScope.launch {
            reload.flatMapLatest {
                repository.observeScheduleErrors().catch { error ->
                    if (error is CancellationException) throw error
                    _state.update { it.copy(error = error.message ?: "Unable to read task schedules.") }
                }
            }.collect { issues -> _state.update { it.copy(scheduleErrors = issues) } }
        }
    }

    fun selectCompleted(value: Boolean) { saved["tasks.offset"] = 0; saved["tasks.completed"] = value }
    fun previousPage() { saved["tasks.offset"] = maxOf(0, offset.value - TaskRepository.PAGE_SIZE) }
    fun nextPage() { if (offset.value + TaskRepository.PAGE_SIZE < state.value.page.total) saved["tasks.offset"] = offset.value + TaskRepository.PAGE_SIZE }
    fun refresh() = viewModelScope.launch {
        if (state.value.error != null) reload.update { it + 1 }
        try { repository.ensureOccurrencesThrough(today.plusDays(60)); _state.update { it.copy(error = null) } }
        catch (error: Exception) {
            if (error is CancellationException) throw error
            _state.update { it.copy(error = error.message ?: "Unable to update scheduled tasks.") }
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
