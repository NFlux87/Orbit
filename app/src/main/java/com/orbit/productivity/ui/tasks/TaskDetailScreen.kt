package com.orbit.productivity.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.domain.model.CalendarRule
import com.orbit.productivity.domain.model.OrbitJson
import com.orbit.productivity.ui.components.*

@Composable
fun TaskDetailScreen(container: AppContainer, occurrenceId: Long, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val vm: TaskDetailViewModel = viewModel(factory = viewModelFactory {
        initializer { TaskDetailViewModel(container.tasks, occurrenceId) }
    })
    val state by vm.state.collectAsStateWithLifecycle()
    var deleteDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
    val detail = state.detail
    val repeating = detail?.item?.task?.repeatRuleJson?.let {
        runCatching { OrbitJson.decodeFromString<CalendarRule>(it) != CalendarRule.None }.getOrDefault(true)
    } ?: false
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
        ScreenHeader("Task", onBack, actions = {
            if (detail != null) IconButton(onClick = { deleteDialog = true }, enabled = !state.busy) {
                Icon(Icons.Default.Delete, if (repeating) "Delete series and history" else "Delete Task")
            }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { error -> item {
                ErrorMessage(error)
                TextButton(onClick = vm::load) { Text("Retry") }
            } }
            if (!state.loading && detail == null && !state.deleted) item {
                EmptyState("Task unavailable", "This task occurrence no longer exists.", "Return", onBack)
            }
            if (detail != null) {
                val occurrence = detail.item
                val row = occurrence.occurrence
                item {
                    ProductivityCard {
                        Text(row.titleSnapshot, style = MaterialTheme.typography.headlineMedium,
                            color = if (occurrence.isCompleted) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurface)
                        Text(taskScheduleLabel(occurrence), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (occurrence.isCompleted) "Completed" else "Pending", color = if (occurrence.isCompleted) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurface)
                        Text("Priority: ${row.prioritySnapshot.lowercase().replaceFirstChar { it.titlecase() }}")
                        Text(taskRepeatLabel(occurrence.task.repeatRuleJson))
                        if (row.descriptionSnapshot.isNotBlank()) Text(row.descriptionSnapshot)
                    }
                }
                detail.scheduleError?.let { error -> item { ErrorMessage(error) } }
                item {
                    Button(onClick = { vm.complete(!occurrence.isCompleted) }, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()) { Text(if (occurrence.isCompleted) "Undo completion" else "Mark complete") }
                    OutlinedButton(onClick = { onEdit(occurrence.task.id) }, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()) { Text(if (repeating) "Edit series" else "Edit Task") }
                }
                item {
                    Text("Created ${timestampLabel(occurrence.task.createdAt)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Last edited ${timestampLabel(occurrence.task.updatedAt)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    row.completedAt?.let { Text("Completed ${timestampLabel(it)}", color = Color(0xFF22C55E)) }
                    if (occurrence.occurrence.occurrenceKey != "once") Text("Occurrence: ${occurrence.occurrence.occurrenceKey}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item {
                    Text("Series reminder selections", style = MaterialTheme.typography.titleLarge)
                    if (detail.reminderOffsets.isEmpty()) Text("None", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    detail.reminderOffsets.sorted().forEach { offset -> Text(ReminderLabels[offset] ?: "$offset minutes before") }
                    if (occurrence.isCompleted) Text("Reminders for this completed occurrence are cancelled.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (deleteDialog) ConfirmDelete(if (repeating) "Delete series?" else "Delete Task?",
        if (repeating) "This removes the whole series, every occurrence and its completed history. This cannot be undone."
        else "This removes this task and its completed history. This cannot be undone.",
        onDismiss = { deleteDialog = false }, onConfirm = { deleteDialog = false; vm.delete() })
}
