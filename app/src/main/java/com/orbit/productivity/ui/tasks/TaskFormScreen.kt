package com.orbit.productivity.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.domain.model.Priority
import com.orbit.productivity.ui.components.DateControl
import com.orbit.productivity.ui.components.ErrorMessage
import com.orbit.productivity.ui.components.ReminderControl
import com.orbit.productivity.ui.components.ScreenHeader
import com.orbit.productivity.ui.components.TimeControl
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskFormScreen(container: AppContainer, taskId: Long?, initialDate: LocalDate?, onBack: () -> Unit,
    onSaved: () -> Unit, onReminderEnabled: () -> Unit) {
    val vm: TaskFormViewModel = viewModel(factory = viewModelFactory {
        initializer { TaskFormViewModel(container.tasks, container.preferences, container.clock,
            createSavedStateHandle(), taskId, initialDate) }
    })
    val state by vm.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var exitDialog by rememberSaveable { mutableStateOf(false) }
    val requestBack = {
        if (!state.saving) {
            if (imeVisible) { keyboard?.hide(); focus.clearFocus() }
            else if (state.dirty) exitDialog = true else onBack()
        }
    }
    val save = {
        focus.clearFocus()
        keyboard?.hide()
        vm.save()
    }
    BackHandler(onBack = requestBack)
    LaunchedEffect(state.saved) {
        if (state.saved) {
            if (state.date != null && state.minute != null && state.reminders.isNotEmpty()) onReminderEnabled()
            onSaved()
        }
    }
    Scaffold(topBar = { ScreenHeader(if (taskId == null) "New Task" else if (state.editingSeries) "Edit series" else "Edit Task",
        onBack = requestBack) }, contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Surface(tonalElevation = 0.dp) {
                Button(onClick = save, enabled = !state.loading && !state.saving && !state.loadError,
                    modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(if (state.saving) "Saving…" else "Save Task") }
            }
        }, modifier = Modifier.imePadding()) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { error -> item {
                ErrorMessage(error)
                if (state.loadError) TextButton(onClick = { vm.load() }) { Text("Retry opening task") }
            } }
            if (state.editingSeries) item {
                Text("Text, description and priority changes apply to incomplete occurrences. Date, time and repeat changes apply from today forward. Completed snapshots and previously overdue scheduling are kept.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                OutlinedTextField(value = state.title, onValueChange = vm::title, label = { Text("Title") },
                    enabled = !state.loading && !state.saving && !state.loadError, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Required") })
            }
            item {
                OutlinedTextField(value = state.description, onValueChange = vm::description,
                    label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                    enabled = !state.loading && !state.saving && !state.loadError)
            }
            item {
                DateControl("Date", state.date, vm::date)
                TimeControl("Time", state.minute, vm::minute, enabled = state.date != null && !state.loading && !state.saving && !state.loadError)
                if (state.date != null && state.minute == null) Text("All-day task", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Text("Priority", style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Priority.entries.forEach { priority ->
                        FilterChip(selected = state.priority == priority, onClick = { vm.priority(priority) },
                            enabled = !state.loading && !state.saving && !state.loadError,
                            label = { Text(priority.name.lowercase().replaceFirstChar { it.titlecase() }) })
                    }
                }
            }
            item {
                Text("Repeat", style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RepeatMode.entries.forEach { mode ->
                        FilterChip(selected = state.repeatMode == mode, onClick = { vm.repeatMode(mode) },
                            enabled = !state.loading && !state.saving && !state.loadError,
                            label = { Text(mode.name.lowercase().replaceFirstChar { it.titlecase() }) })
                    }
                }
                if (state.repeatMode != RepeatMode.NONE && state.date == null) Text("Add a date to anchor this repeat schedule.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.repeatMode == RepeatMode.CUSTOM) item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CustomRepeatUnit.entries.forEach { unit -> FilterChip(selected = state.customUnit == unit,
                        onClick = { vm.customUnit(unit) }, enabled = !state.saving,
                        label = { Text(if (unit == CustomRepeatUnit.DAYS) "Every N days" else "Every N weeks") }) }
                }
                OutlinedTextField(value = state.interval, onValueChange = vm::interval, label = { Text("Interval (positive whole number)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                    enabled = !state.saving, modifier = Modifier.fillMaxWidth())
            }
            if (state.repeatMode == RepeatMode.WEEKLY || state.repeatMode == RepeatMode.CUSTOM && state.customUnit == CustomRepeatUnit.WEEKS) item {
                Text("Selected weekdays", style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..7).forEach { day ->
                        FilterChip(selected = day in state.weekdays, onClick = { vm.weekday(day, day !in state.weekdays) },
                            enabled = !state.saving, label = { Text(DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())) })
                    }
                }
                if (state.weekdays.isEmpty()) Text("Select at least one weekday.", color = MaterialTheme.colorScheme.error)
            }
            if (state.repeatMode == RepeatMode.MONTHLY && state.date != null) item {
                Text("Repeats on day ${state.date!!.dayOfMonth}; shorter months use their last day.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                ReminderControl(state.reminders, state.date != null && state.minute != null && !state.loading && !state.saving && !state.loadError) { selected ->
                    val enabledNewReminder = (selected - state.reminders).isNotEmpty()
                    vm.reminders(selected)
                    if (enabledNewReminder) onReminderEnabled()
                }
            }
        }
    }
    if (exitDialog) AlertDialog(onDismissRequest = { exitDialog = false }, title = { Text("Keep your task changes?") },
        text = { Text("Save your draft before leaving, or explicitly discard it.") },
        confirmButton = { TextButton(onClick = { exitDialog = false; save() }) { Text("Save changes") } },
        dismissButton = {
            Column {
                TextButton(onClick = { exitDialog = false }) { Text("Keep editing") }
                TextButton(onClick = { exitDialog = false; onBack() }) { Text("Discard") }
            }
        })
}
