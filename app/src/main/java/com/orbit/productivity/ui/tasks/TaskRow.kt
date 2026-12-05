package com.orbit.productivity.ui.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.orbit.productivity.domain.model.CalendarRule
import com.orbit.productivity.domain.model.OrbitJson
import com.orbit.productivity.domain.model.TaskOccurrence
import com.orbit.productivity.domain.usecase.OccurrenceGenerator
import com.orbit.productivity.ui.components.ProductivityCard
import com.orbit.productivity.ui.components.dateLabel
import com.orbit.productivity.ui.components.timeLabel
import com.orbit.productivity.ui.components.timestampLabel
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

fun repeatLabel(rule: CalendarRule): String = when (rule) {
    CalendarRule.None -> "Does not repeat"
    is CalendarRule.Days -> if (rule.interval == 1) "Daily" else "Every ${rule.interval} days"
    is CalendarRule.Weeks -> "${if (rule.interval == 1) "Weekly" else "Every ${rule.interval} weeks"} on " +
        rule.weekdays.sorted().joinToString(", ") { java.time.DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    is CalendarRule.Months -> if (rule.interval == 1) "Monthly, day ${rule.dayOfMonth}" else "Every ${rule.interval} months, day ${rule.dayOfMonth}"
}

fun taskRepeatLabel(json: String): String = try {
    val rule = OrbitJson.decodeFromString<CalendarRule>(json)
    OccurrenceGenerator.validate(rule)
    repeatLabel(rule)
} catch (_: IllegalArgumentException) { "Saved schedule unavailable" }

fun taskScheduleLabel(item: TaskOccurrence): String = item.date?.let { date ->
    dateLabel(date) + (item.occurrence.dueMinuteOfDay?.let { " · ${timeLabel(it)}" } ?: " · All day")
} ?: "Unscheduled"

@Composable
fun TaskRow(item: TaskOccurrence, now: LocalDateTime, onCompleted: (Boolean) -> Unit, onOpen: () -> Unit,
    busy: Boolean = false) {
    val row = item.occurrence
    val completedColor = Color(0xFF22C55E)
    val date = item.date
    val today = now.toLocalDate()
    val overdue = !item.isCompleted && date != null && (date < today ||
        date == today && row.dueMinuteOfDay?.let { it < now.hour * 60 + now.minute } == true)
    ProductivityCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Checkbox(checked = item.isCompleted, onCheckedChange = onCompleted, enabled = !busy,
                colors = CheckboxDefaults.colors(checkedColor = completedColor, checkmarkColor = Color(0xFF050505)),
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics {
                    contentDescription = if (item.isCompleted) "Undo completion of ${row.titleSnapshot}" else "Complete ${row.titleSnapshot}"
                })
            Column(Modifier.weight(1f).clickable(onClick = onOpen).padding(start = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.titleSnapshot, style = MaterialTheme.typography.titleLarge,
                    color = if (item.isCompleted) completedColor else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (item.isCompleted) TextDecoration.LineThrough else null)
                Text(taskScheduleLabel(item), style = MaterialTheme.typography.bodyMedium,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (overdue) Text("Overdue", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Flag, null, Modifier.size(16.dp), tint = when (row.prioritySnapshot) {
                        "HIGH" -> MaterialTheme.colorScheme.error
                        "MEDIUM" -> Color(0xFFFACC15)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    })
                    Spacer(Modifier.width(6.dp))
                    Text("Priority: ${row.prioritySnapshot.lowercase().replaceFirstChar { it.titlecase() }}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Repeat, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(taskRepeatLabel(item.task.repeatRuleJson), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                row.completedAt?.let {
                    Text("Completed ${timestampLabel(it)}", style = MaterialTheme.typography.bodyMedium, color = completedColor)
                    Text("Created ${timestampLabel(item.task.createdAt)}", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
