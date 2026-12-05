package com.orbit.productivity.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbit.productivity.data.repository.TaskDetail
import com.orbit.productivity.data.repository.TaskRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class TaskDetailState(val detail: TaskDetail? = null, val loading: Boolean = true,
    val busy: Boolean = false, val error: String? = null, val deleted: Boolean = false)

class TaskDetailViewModel(private val repository: TaskRepository, private val occurrenceId: Long) : ViewModel() {
    private val _state = MutableStateFlow(TaskDetailState())
    val state: StateFlow<TaskDetailState> = _state.asStateFlow()
    private var observer: Job? = null
    init { load() }
    fun load() {
        observer?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        observer = viewModelScope.launch {
            repository.observeDetail(occurrenceId).catch { error ->
                if (error is CancellationException) throw error
                _state.update { it.copy(loading = false, error = error.message ?: "Unable to open this task.") }
            }.collect { detail -> _state.update { it.copy(detail = detail, loading = false) } }
        }
    }
    fun complete(value: Boolean) = action { repository.setCompleted(occurrenceId, value) }
    fun delete() {
        val id = state.value.detail?.item?.task?.id ?: return
        action {
            repository.delete(id)
            _state.update { it.copy(deleted = true) }
        }
    }
    private fun action(block: suspend () -> Unit) {
        if (state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try { block() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(error = error.message ?: "Unable to update this task.") }
            } finally { _state.update { it.copy(busy = false) } }
        }
    }
}
