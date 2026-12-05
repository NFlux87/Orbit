package com.orbit.productivity.ui.habits

import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.CreationExtras
import com.orbit.productivity.data.repository.HabitRepository
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.HabitStatisticsCalculator
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

internal class HabitViewModel(val repository: HabitRepository, val clock: Clock, val saved: SavedStateHandle) : ViewModel() {
    val error = MutableStateFlow<String?>(null)
    val habits = repository.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun action(block: suspend () -> Unit) { viewModelScope.launch { try { block(); error.value = null } catch (e: Exception) { error.value = e.message ?: "Unable to update habit" } } }
    fun toggle(bundle: HabitBundle, date: LocalDate) = action { repository.setCompleted(bundle.habit.id, date, date !in bundle.entries) }
    fun detail(id: Long) = repository.observeHabit(id)
    val month = saved.getStateFlow("historyMonth", YearMonth.from(LocalDate.now(clock)).toString())
    fun month(value: YearMonth) { saved["historyMonth"] = value.toString() }
    val selected = saved.getStateFlow("historySelected", LocalDate.now(clock).toString())
    fun select(value: LocalDate) { saved["historySelected"] = value.toString() }
}

internal data class HabitFormState(val draft: HabitDraft, val loaded: Boolean = false, val busy: Boolean = false, val error: String? = null)
internal class HabitFormViewModel(private val repository: HabitRepository, private val clock: Clock, private val saved: SavedStateHandle, private val id: Long?) : ViewModel() {
    private fun restored(): HabitDraft = HabitDraft(saved["name"] ?: "", saved["description"] ?: "", saved["icon"] ?: "fitness",
        LocalDate.parse(saved["start"] ?: LocalDate.now(clock).toString()), saved["reminder"],
        saved.get<String>("frequency")?.let { OrbitJson.decodeFromString<HabitFrequency>(it) } ?: HabitFrequency.Scheduled(CalendarRule.Days()))
    private val mutable = MutableStateFlow(HabitFormState(restored(), id == null || saved.get<Boolean>("initialized") == true))
    val state: StateFlow<HabitFormState> = mutable.asStateFlow()
    init { if (!mutable.value.loaded) viewModelScope.launch {
        try { val draft = repository.getDraft(id!!) ?: error("Habit no longer exists"); update(draft); mutable.value = mutable.value.copy(loaded = true) }
        catch (e: Exception) { mutable.value = mutable.value.copy(error = e.message) }
    } }
    fun update(draft: HabitDraft) {
        saved["initialized"] = true; saved["name"] = draft.name; saved["description"] = draft.description
        saved["icon"] = draft.iconKey; saved["start"] = draft.startDate.toString(); saved["reminder"] = draft.reminderMinuteOfDay
        saved["frequency"] = OrbitJson.encodeToString(draft.frequency)
        mutable.value = mutable.value.copy(draft = draft, error = null)
    }
    fun save(onSaved: () -> Unit, onReminder: () -> Unit) { if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.value = mutable.value.copy(busy = true, error = null)
            try { val draft = mutable.value.draft; repository.save(draft, id); if (draft.reminderMinuteOfDay != null) onReminder(); onSaved() }
            catch (e: Exception) { mutable.value = mutable.value.copy(error = e.message ?: "Unable to save habit") }
            finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }
}

internal fun habitFactory(repository: HabitRepository, clock: Clock, id: Long? = null, form: Boolean = false): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
        (if (form) HabitFormViewModel(repository, clock, extras.createSavedStateHandle(), id) else HabitViewModel(repository, clock, extras.createSavedStateHandle())) as T
}

internal fun frequencyLabel(frequency: HabitFrequency): String = when (frequency) {
    is HabitFrequency.WeeklyTarget -> "${frequency.target} times per week"
    is HabitFrequency.Scheduled -> when (val rule = frequency.rule) {
        CalendarRule.None -> "Once"
        is CalendarRule.Days -> if (rule.interval == 1) "Every day" else "Every ${rule.interval} days"
        is CalendarRule.Weeks -> "Every ${rule.interval} week${if (rule.interval == 1) "" else "s"}: " + rule.weekdays.sorted().joinToString { java.time.DayOfWeek.of(it).name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
        is CalendarRule.Months -> "Every ${rule.interval} months"
    }
}
