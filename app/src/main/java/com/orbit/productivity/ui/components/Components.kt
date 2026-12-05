package com.orbit.productivity.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun ProductivityCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
@Composable
fun EmptyState(title: String, message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (actionLabel != null && onAction != null) Button(onClick = onAction) { Text(actionLabel) }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text(title, style = MaterialTheme.typography.headlineLarge) },
        navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = actions, windowInsets = WindowInsets(0, 0, 0, 0))
}
@Composable
fun ErrorMessage(message: String?) { if (message != null) Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
@Composable
fun ConfirmDelete(label: String, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(label) }, text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
fun dateLabel(date: LocalDate): String = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
fun timeLabel(minute: Int): String = LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
fun timestampLabel(value: Long): String = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateControl(label: String, date: LocalDate?, onChange: (LocalDate?) -> Unit, allowClear: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text("$label: ${date?.let(::dateLabel) ?: "None"}") }
        if (date != null && allowClear) IconButton(onClick = { onChange(null) }) { Icon(Icons.Default.Close, "Clear $label") }
    }
    if (open) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate()) }; open = false }) { Text("OK") }
        }, dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeControl(label: String, minute: Int?, onChange: (Int?) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Schedule, null); Spacer(Modifier.width(8.dp)); Text("$label: ${minute?.let(::timeLabel) ?: "None"}") }
        if (minute != null) IconButton(onClick = { onChange(null) }) { Icon(Icons.Default.Close, "Clear $label") }
    }
    if (open) {
        val initial = minute ?: (LocalTime.now().hour * 60 + LocalTime.now().minute)
        val state = rememberTimePickerState(initial / 60, initial % 60, android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current))
        AlertDialog(onDismissRequest = { open = false }, title = { Text(label) }, text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = { onChange(state.hour * 60 + state.minute); open = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
    }
}
val ReminderLabels = linkedMapOf(0 to "At task time", 5 to "5 minutes before", 10 to "10 minutes before", 30 to "30 minutes before", 60 to "1 hour before", 1440 to "1 day before")
@Composable
fun ReminderControl(selected: Set<Int>, enabled: Boolean, onChange: (Set<Int>) -> Unit) {
    Text("Reminders", style = MaterialTheme.typography.titleLarge)
    if (!enabled) Text("Add a date and time to enable reminders", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column { ReminderLabels.forEach { (offset, label) ->
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(if (offset in selected) selected - offset else selected + offset) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = offset in selected, onCheckedChange = { onChange(if (it) selected + offset else selected - offset) }, enabled = enabled)
            Text(label)
        }
    } }
}
