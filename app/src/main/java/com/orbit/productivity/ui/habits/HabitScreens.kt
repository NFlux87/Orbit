package com.orbit.productivity.ui.habits

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbit.productivity.AppContainer
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.HabitStatisticsCalculator
import com.orbit.productivity.ui.components.*
import java.time.LocalDate
import java.time.YearMonth

internal fun habitIcon(key: String): ImageVector = when (key) {
    "book" -> Icons.Default.MenuBook
    "code" -> Icons.Default.Code
    "water" -> Icons.Default.WaterDrop
    "study" -> Icons.Default.School
    "meditation" -> Icons.Default.SelfImprovement
    "walk" -> Icons.Default.DirectionsWalk
    "sleep" -> Icons.Default.Bedtime
    else -> Icons.Default.FitnessCenter
}

@Composable
fun HabitsScreen(container: AppContainer, onCreate: () -> Unit, onOpen: (Long) -> Unit) {
    val vm: HabitViewModel = viewModel(factory = habitFactory(container.habits, container.clock))
    val habits by vm.habits.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val today = LocalDate.now(container.clock)
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), floatingActionButton = {
        FloatingActionButton(onClick = onCreate, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.Add, "New Habit")
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ErrorMessage(error)
            when {
                habits == null -> CircularProgressIndicator(Modifier.padding(24.dp))
                habits!!.isEmpty() -> EmptyState("No habits yet.", "Build your first routine.", "Create Habit", onCreate)
                else -> LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(habits!!, key = { it.habit.id }) { bundle -> HabitRow(bundle, today, { vm.toggle(bundle, it) }, { onOpen(bundle.habit.id) }) }
                }
            }
        }
    }
}

@Composable
fun HabitRow(bundle: HabitBundle, today: LocalDate, onToggle: (LocalDate) -> Unit, onOpen: () -> Unit) {
    val stats by produceState<HabitStatistics?>(null, bundle, today) {
        value = if (bundle.error == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            HabitStatisticsCalculator.calculate(bundle.habit, bundle.schedules, bundle.entries, today)
        } else null
    }
    val checked = today in bundle.entries
    val color by animateColorAsState(if (checked) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurface, animationSpec = androidx.compose.animation.core.tween(150), label = "Habit completion")
    ProductivityCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, { onToggle(today) }, enabled = stats?.todayEligible == true,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Complete ${bundle.habit.entity.name} for today"; stateDescription = if (checked) "Completed" else if (stats?.todayEligible == true) "Not completed" else "Not scheduled" })
            Column(Modifier.weight(1f).clickable(onClick = onOpen).padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(habitIcon(bundle.habit.entity.iconKey), null); Spacer(Modifier.width(8.dp)); Text(bundle.habit.entity.name, color = color, style = MaterialTheme.typography.titleMedium) }
                val frequency = HabitStatisticsCalculator.effectiveSchedule(bundle.schedules, today)?.frequency
                Text(frequency?.let(::frequencyLabel) ?: "Starts ${dateLabel(bundle.habit.startDate)}", style = MaterialTheme.typography.bodyMedium)
                Text(if (stats?.todayEligible != true) "Not scheduled" else if (frequency is HabitFrequency.WeeklyTarget) "This week: ${stats?.weekCompleted ?: 0}/${stats?.weekGoal ?: 0}" else if (checked) "Completed today" else "Scheduled today")
                bundle.habit.entity.reminderMinuteOfDay?.let { Text("Reminder ${timeLabel(it)}", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        ErrorMessage(bundle.error)
        HistoryStrip(bundle, today, onToggle)
        PendingSchedule(bundle, today)
    }
}

@Composable
private fun HistoryStrip(bundle: HabitBundle, today: LocalDate, onToggle: (LocalDate) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        repeat(7) { offset ->
            val date = today.minusDays((6 - offset).toLong())
            val eligible = bundle.error == null && HabitStatisticsCalculator.isEligible(bundle.habit.startDate, bundle.schedules, date)
            TextButton(onClick = { onToggle(date) }, enabled = eligible, modifier = Modifier.widthIn(min = 48.dp).semantics {
                contentDescription = "${dateLabel(date)} ${if (date in bundle.entries) "Completed" else if (eligible) "Not completed" else "Not scheduled"}"
            }) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(date.dayOfWeek.name.take(1)); Text(if (date in bundle.entries) "✓" else "${date.dayOfMonth}") } }
        }
    }
}

@Composable
internal fun PendingSchedule(bundle: HabitBundle, today: LocalDate) {
    bundle.schedules.firstOrNull { it.effectiveDate > today }?.let { Text("${frequencyLabel(it.frequency)} starts ${dateLabel(it.effectiveDate)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
}

@Composable
fun HabitDetailScreen(container: AppContainer, habitId: Long, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val vm: HabitViewModel = viewModel(factory = habitFactory(container.habits, container.clock))
    val bundle by remember(habitId) { vm.detail(habitId) }.collectAsStateWithLifecycle(initialValue = null)
    val error by vm.error.collectAsStateWithLifecycle()
    val monthValue by vm.month.collectAsStateWithLifecycle()
    val selectedValue by vm.selected.collectAsStateWithLifecycle()
    val month = YearMonth.parse(monthValue)
    val selected = LocalDate.parse(selectedValue)
    val today = LocalDate.now(container.clock)
    var delete by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(habitId) { vm.detail(habitId).collect { loaded = true } }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Habit", onBack) { IconButton({ onEdit(habitId) }, enabled = bundle != null) { Icon(Icons.Default.Edit, "Edit habit") }; IconButton({ delete = true }, enabled = bundle != null) { Icon(Icons.Default.Delete, "Delete habit") } }
        ErrorMessage(error)
        val data = bundle
        if (data == null) { if (loaded) EmptyState("Habit unavailable", "This habit may have been deleted.", "Back", onBack) else CircularProgressIndicator() }
        else {
            val stats by produceState<HabitStatistics?>(null, data, today) { value = if (data.error == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { HabitStatisticsCalculator.calculate(data.habit, data.schedules, data.entries, today) } else null }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item { ProductivityCard {
                    Icon(habitIcon(data.habit.entity.iconKey), data.habit.entity.iconKey)
                    Text(data.habit.entity.name, style = MaterialTheme.typography.headlineSmall)
                    if (data.habit.entity.description.isNotBlank()) Text(data.habit.entity.description)
                    Text("Created ${timestampLabel(data.habit.entity.createdAt)}")
                    Text("Start ${dateLabel(data.habit.startDate)}")
                    HabitStatisticsCalculator.effectiveSchedule(data.schedules, today)?.let { Text(frequencyLabel(it.frequency)) }
                    data.habit.entity.reminderMinuteOfDay?.let { Text("Reminder ${timeLabel(it)}") }
                    PendingSchedule(data, today)
                    ErrorMessage(data.error)
                } }
                stats?.let { statistics -> item { ProductivityCard {
                    Text("Current streak: ${statistics.currentStreak} ${statistics.streakUnit}")
                    Text("Best streak: ${statistics.bestStreak} ${statistics.streakUnit}")
                    Text("This week: ${statistics.weekCompleted}/${statistics.weekGoal}" + if (statistics.weekGoal > 0) " (${minOf(100, statistics.weekCompleted * 100 / statistics.weekGoal)}%)" else " (—)")
                    Text(if (statistics.monthGoal == null) "This month: ${statistics.monthCompleted} days completed" else "This month: ${statistics.monthCompleted}/${statistics.monthGoal}")
                    Text("Lifetime: ${statistics.lifetimePercent?.let { "$it%" } ?: "—"}")
                } } }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ vm.month(month.minusMonths(1)) }) { Icon(Icons.Default.ChevronLeft, "Previous month") }
                        Text(month.toString(), Modifier.weight(1f))
                        IconButton({ vm.month(month.plusMonths(1)) }) { Icon(Icons.Default.ChevronRight, "Next month") }
                    }
                    TextButton({ vm.month(YearMonth.from(today)); vm.select(today) }) { Text("This month") }
                    Text("✓ Completed · ○ Eligible · — Not scheduled")
                    MonthGrid(month, selected, today,
                        description = { date -> if (date in data.entries) "Completed" else if (data.error == null && HabitStatisticsCalculator.isEligible(data.habit.startDate, data.schedules, date)) "Eligible" else "Not scheduled" },
                        indicator = { date -> Text(if (date in data.entries) "✓" else if (data.error == null && HabitStatisticsCalculator.isEligible(data.habit.startDate, data.schedules, date)) "○" else "—") },
                        onSelect = vm::select)
                }
                item {
                    val eligible = selected <= today && data.error == null && HabitStatisticsCalculator.isEligible(data.habit.startDate, data.schedules, selected)
                    Text(dateLabel(selected))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(selected in data.entries, { vm.toggle(data, selected) }, enabled = eligible, modifier = Modifier.semantics { contentDescription = "Completion for ${dateLabel(selected)}" })
                        Text(if (selected > today) "Future date" else if (!eligible) "Not scheduled" else if (selected in data.entries) "Completed — tap to correct history" else "Mark completed")
                    }
                }
            }
        }
    }
    if (delete) ConfirmDelete("Delete habit", "Remove this habit and all its history?", { delete = false }) { delete = false; vm.action { container.habits.delete(habitId); onBack() } }
}
