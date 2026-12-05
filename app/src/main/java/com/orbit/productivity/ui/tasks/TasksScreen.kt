package com.orbit.productivity.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.ui.components.EmptyState
import com.orbit.productivity.ui.components.ErrorMessage

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasksScreen(container: AppContainer, onCreate: () -> Unit, onOpen: (Long) -> Unit) {
    val vm: TasksViewModel = viewModel(factory = viewModelFactory {
        initializer { TasksViewModel(container.tasks, container.clock, createSavedStateHandle()) }
    })
    val state by vm.state.collectAsStateWithLifecycle()
    val now = java.time.LocalDateTime.now(container.clock)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(onClick = onCreate, shape = RoundedCornerShape(16.dp)) { Icon(Icons.Default.Add, "New Task") }
        }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !state.completed, onClick = { vm.selectCompleted(false) }, label = { Text("Active") })
                FilterChip(selected = state.completed, onClick = { vm.selectCompleted(true) }, label = { Text("Completed") })
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                state.error?.let { error -> item {
                    ErrorMessage(error)
                    TextButton(onClick = { vm.refresh() }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Retry") }
                } }
                items(state.scheduleErrors, key = { "error/${it.taskId}" }) { issue ->
                    ErrorMessage("${issue.title}: ${issue.message}")
                }
                if (state.loading && state.page.rows.isEmpty()) item {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                }
                if (!state.loading && state.page.total == 0) item {
                    if (state.completed) EmptyState("No completed tasks", "Your completed work stays here, with its history.")
                    else EmptyState("No tasks yet", "Make room for your next step.", "Create Task", onCreate)
                }
                items(state.page.rows, key = { it.id }) { item ->
                    TaskRow(item, now, { vm.complete(item.id, it) }, { onOpen(item.id) }, item.id in state.busyIds)
                }
                if (state.page.total > 0) item {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("${state.offset + 1}–${state.offset + state.page.rows.size} of ${state.page.total}",
                            style = MaterialTheme.typography.bodyMedium)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = vm::previousPage, enabled = state.offset > 0) { Text("Previous 50") }
                            OutlinedButton(onClick = vm::nextPage,
                                enabled = state.offset + state.page.rows.size < state.page.total) { Text("Next 50") }
                        }
                    }
                }
            }
        }
    }
}
