package com.orbit.productivity.ui.habits

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbit.productivity.AppContainer
import com.orbit.productivity.data.repository.HabitRepository
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.ui.components.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@Composable
fun HabitFormScreen(container: AppContainer, habitId: Long?, onBack: () -> Unit, onSaved: () -> Unit, onReminderEnabled: () -> Unit) {
    val vm: HabitFormViewModel = viewModel(factory = habitFactory(container.habits, container.clock, habitId, true))
    val state by vm.state.collectAsStateWithLifecycle()
    val draft = state.draft
    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader(if (habitId == null) "New Habit" else "Edit Habit", onBack)
        if (!state.loaded) { ErrorMessage(state.error); CircularProgressIndicator(); return@Column }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(draft.name, { vm.update(draft.copy(name = it)) }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(draft.description, { vm.update(draft.copy(description = it)) }, label = { Text("Description (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Text("Icon")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HabitRepository.icons.forEach { key -> FilterChip(selected = draft.iconKey == key, onClick = { vm.update(draft.copy(iconKey = key)) }, label = { Text(key.replaceFirstChar(Char::uppercase)) }, leadingIcon = { Icon(habitIcon(key), null) }) }
            }
            if (habitId == null) DateControl("Start date", draft.startDate, { it?.let { date -> vm.update(draft.copy(startDate = date)) } }, allowClear = false)
            else Text("Started ${dateLabel(draft.startDate)}. The start date is the permanent history boundary.")
            FrequencyControl(draft.frequency) { vm.update(draft.copy(frequency = it)) }
            if (habitId != null) {
                val today = LocalDate.now(container.clock)
                val effective = if (today < draft.startDate) draft.startDate else today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
                Text("Frequency changes take effect ${dateLabel(effective)}. Past history and this week's schedule are preserved.")
            }
            TimeControl("Reminder (optional)", draft.reminderMinuteOfDay, { vm.update(draft.copy(reminderMinuteOfDay = it)) })
            if (draft.reminderMinuteOfDay != null) Text("Reminders use your local time and require Android notification permission. Weekly-goal reminders pause when the goal is met.")
            ErrorMessage(state.error)
        }
        Button(onClick = { vm.save(onSaved, onReminderEnabled) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp)) {
            Icon(Icons.Default.Save, null); Spacer(Modifier.width(8.dp)); Text(if (state.busy) "Saving…" else "Save Habit")
        }
    }
}

@Composable
private fun FrequencyControl(frequency: HabitFrequency, onChange: (HabitFrequency) -> Unit) {
    val initialMode = when (frequency) {
        is HabitFrequency.WeeklyTarget -> "X times per week"
        is HabitFrequency.Scheduled -> when (val rule = frequency.rule) {
            is CalendarRule.Days -> if (rule.interval == 1) "Every day" else "Custom schedule"
            is CalendarRule.Weeks -> if (rule.interval == 1) "Selected weekdays" else "Custom schedule"
            else -> "Custom schedule"
        }
    }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var customWeeks by rememberSaveable { mutableStateOf((frequency as? HabitFrequency.Scheduled)?.rule is CalendarRule.Weeks) }
    val rule = (frequency as? HabitFrequency.Scheduled)?.rule
    var intervalText by rememberSaveable { mutableStateOf(when (rule) { is CalendarRule.Days -> rule.interval.toString(); is CalendarRule.Weeks -> rule.interval.toString(); else -> "1" }) }
    Text("Frequency")
    Column {
        listOf("Every day", "Selected weekdays", "X times per week", "Custom schedule").forEach { label ->
            Row { RadioButton(mode == label, onClick = {
                mode = label
                when (label) {
                    "Every day" -> onChange(HabitFrequency.Scheduled(CalendarRule.Days()))
                    "Selected weekdays" -> onChange(HabitFrequency.Scheduled(CalendarRule.Weeks(1, setOf(1,2,3,4,5))))
                    "X times per week" -> onChange(HabitFrequency.WeeklyTarget(3))
                    else -> onChange(HabitFrequency.Scheduled(if (customWeeks) CalendarRule.Weeks(intervalText.toIntOrNull() ?: 0, setOf(1)) else CalendarRule.Days(intervalText.toIntOrNull() ?: 0)))
                }
            }); TextButton(onClick = {
                mode = label
                when (label) {
                    "Every day" -> onChange(HabitFrequency.Scheduled(CalendarRule.Days()))
                    "Selected weekdays" -> onChange(HabitFrequency.Scheduled(CalendarRule.Weeks(1, setOf(1,2,3,4,5))))
                    "X times per week" -> onChange(HabitFrequency.WeeklyTarget(3))
                    else -> onChange(HabitFrequency.Scheduled(if (customWeeks) CalendarRule.Weeks(intervalText.toIntOrNull() ?: 0, setOf(1)) else CalendarRule.Days(intervalText.toIntOrNull() ?: 0)))
                }
            }) { Text(label) } }
        }
    }
    if (mode == "X times per week") {
        Text("Weekly goal (one completion per day)")
        Row(Modifier.horizontalScroll(rememberScrollState())) { (1..7).forEach { goal -> FilterChip((frequency as? HabitFrequency.WeeklyTarget)?.target == goal, { onChange(HabitFrequency.WeeklyTarget(goal)) }, { Text(goal.toString()) }, modifier = Modifier.padding(end = 8.dp)) } }
    }
    if (mode == "Custom schedule") {
        Row {
            FilterChip(!customWeeks, { customWeeks = false; onChange(HabitFrequency.Scheduled(CalendarRule.Days(intervalText.toIntOrNull() ?: 0))) }, { Text("Every N days") })
            Spacer(Modifier.width(8.dp))
            FilterChip(customWeeks, { customWeeks = true; onChange(HabitFrequency.Scheduled(CalendarRule.Weeks(intervalText.toIntOrNull() ?: 0, setOf(1)))) }, { Text("Every N weeks") })
        }
        OutlinedTextField(intervalText, { value ->
            intervalText = value
            val interval = value.toIntOrNull() ?: 0
            onChange(HabitFrequency.Scheduled(if (customWeeks) CalendarRule.Weeks(interval, (rule as? CalendarRule.Weeks)?.weekdays ?: setOf(1)) else CalendarRule.Days(interval)))
        }, label = { Text("Positive interval") }, isError = (intervalText.toIntOrNull() ?: 0) <= 0, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
    }
    if (mode == "Selected weekdays" || (mode == "Custom schedule" && customWeeks)) {
        val weekdays = (rule as? CalendarRule.Weeks)?.weekdays ?: emptySet()
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            (1..7).forEach { day -> FilterChip(day in weekdays, {
                val selected = if (day in weekdays) weekdays - day else weekdays + day
                onChange(HabitFrequency.Scheduled(CalendarRule.Weeks(if (mode == "Selected weekdays") 1 else intervalText.toIntOrNull() ?: 0, selected)))
            }, { Text(DayOfWeek.of(day).name.take(3)) }, modifier = Modifier.padding(end = 8.dp)) }
        }
        if (weekdays.isEmpty()) Text("Choose at least one weekday", color = MaterialTheme.colorScheme.error)
    }
}
