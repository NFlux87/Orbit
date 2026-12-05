package com.orbit.productivity.ui.calendar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.ui.components.ErrorMessage
import com.orbit.productivity.ui.components.MonthGrid
import com.orbit.productivity.ui.components.dateLabel
import com.orbit.productivity.ui.tasks.TaskRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun CalendarScreen(container: AppContainer, onCreate: (LocalDate) -> Unit, onOpen: (Long) -> Unit) {
    val vm: CalendarViewModel = viewModel(factory = viewModelFactory {
        initializer { CalendarViewModel(container.tasks, container.clock, createSavedStateHandle()) }
    })
    val state by vm.state.collectAsStateWithLifecycle()
    val now = java.time.LocalDateTime.now(container.clock)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(onClick = { onCreate(state.selectedDate) }, shape = RoundedCornerShape(16.dp)) {
                Icon(Icons.Default.Add, "New Task for ${dateLabel(state.selectedDate)}")
            }
        }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.moveMonth(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                    Text(state.month.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.moveMonth(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                }
                TextButton(onClick = vm::thisMonth, modifier = Modifier.padding(horizontal = 16.dp)) { Text("This month") }
            }
            state.error?.let { error -> item {
                ErrorMessage(error)
                TextButton(onClick = vm::refresh, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Retry") }
            } }
            items(state.scheduleErrors, key = { "error/${it.taskId}" }) { issue -> ErrorMessage("${issue.title}: ${issue.message}") }
            item {
                MonthGrid(month = state.month, selected = state.selectedDate, today = vm.today,
                    description = { date ->
                        val counts = state.counts[date]
                        when {
                            counts == null -> "No scheduled tasks."
                            counts.pending > 0 -> "${counts.pending} pending tasks${if (date < vm.today) ", overdue" else ""}; ${counts.completed} completed tasks."
                            else -> "${counts.completed} tasks, all completed."
                        }
                    }, indicator = { date ->
                        state.counts[date]?.let { counts ->
                            if (counts.pending > 0) Text("${counts.pending} P", style = MaterialTheme.typography.labelSmall,
                                color = if (date == state.selectedDate) MaterialTheme.colorScheme.onPrimary else if (date < vm.today) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            if (counts.completed > 0) Text("${counts.completed} ✓", style = MaterialTheme.typography.labelSmall,
                                color = if (date == state.selectedDate) MaterialTheme.colorScheme.onPrimary else Color(0xFF22C55E))
                        }
                    }, onSelect = vm::select)
            }
            item {
                Text("P: pending · ✓: completed · outline: today", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                Text(dateLabel(state.selectedDate), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp))
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                if (!state.loading && state.selectedRows.isEmpty()) {
                    Text("Nothing scheduled for this date.", modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { onCreate(state.selectedDate) }, modifier = Modifier.padding(horizontal = 16.dp)) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add Task")
                }
            }
            items(state.selectedRows, key = { it.id }) { item ->
                TaskRow(item, now, { vm.complete(item.id, it) }, { onOpen(item.id) }, item.id in state.busyIds)
            }
        }
    }
}
