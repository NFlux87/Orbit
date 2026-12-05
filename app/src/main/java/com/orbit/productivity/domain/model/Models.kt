package com.orbit.productivity.domain.model

import com.orbit.productivity.data.entity.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

val OrbitJson = Json { classDiscriminator = "kind"; encodeDefaults = true }

@Serializable
sealed interface CalendarRule {
    @Serializable @SerialName("none") data object None : CalendarRule
    @Serializable @SerialName("days") data class Days(val interval: Int = 1) : CalendarRule
    @Serializable @SerialName("weeks") data class Weeks(val interval: Int = 1, val weekdays: Set<Int>) : CalendarRule
    @Serializable @SerialName("months") data class Months(val interval: Int = 1, val dayOfMonth: Int) : CalendarRule
}

@Serializable
sealed interface HabitFrequency {
    @Serializable @SerialName("scheduled") data class Scheduled(val rule: CalendarRule) : HabitFrequency
    @Serializable @SerialName("weekly_target") data class WeeklyTarget(val target: Int) : HabitFrequency
}

enum class Priority { NONE, LOW, MEDIUM, HIGH }
enum class NotesSort { MODIFIED, CREATED, ALPHABETICAL }
data class TaskDraft(
    val title: String = "", val description: String = "", val priority: Priority = Priority.NONE,
    val dueDate: LocalDate? = null, val dueMinuteOfDay: Int? = null,
    val rule: CalendarRule = CalendarRule.None, val reminders: Set<Int> = emptySet()
)
data class TaskOccurrence(val occurrence: TaskOccurrenceEntity, val task: TaskEntity) {
    val id get() = occurrence.id
    val date get() = occurrence.dueEpochDay?.let(LocalDate::ofEpochDay)
    val isCompleted get() = occurrence.completedAt != null
}
data class HabitDraft(
    val name: String = "", val description: String = "", val iconKey: String = "fitness",
    val startDate: LocalDate = LocalDate.now(), val reminderMinuteOfDay: Int? = null,
    val frequency: HabitFrequency = HabitFrequency.Scheduled(CalendarRule.Days())
)
data class Habit(val entity: HabitEntity) {
    val id get() = entity.id
    val startDate get() = LocalDate.ofEpochDay(entity.startEpochDay)
}
data class HabitSchedule(val effectiveDate: LocalDate, val anchor: LocalDate, val frequency: HabitFrequency)
data class HabitBundle(val habit: Habit, val schedules: List<HabitSchedule>, val entries: Set<LocalDate>, val error: String? = null)
data class HabitStatistics(
    val currentStreak: Int, val bestStreak: Int, val streakUnit: String,
    val weekCompleted: Int, val weekGoal: Int, val monthCompleted: Int, val monthGoal: Int?,
    val lifetimePercent: Int?, val todayEligible: Boolean
)

@Serializable
enum class BlockKind { PARAGRAPH, HEADING1, HEADING2, BULLET, NUMBERED, CHECKLIST, IMAGE }
@Serializable
data class InlineFormat(val start: Int, val endExclusive: Int, val bold: Boolean = false,
    val italic: Boolean = false, val underline: Boolean = false, val sizeSp: Int? = null)
@Serializable
data class NoteBlock(
    val id: String = UUID.randomUUID().toString(), val kind: BlockKind = BlockKind.PARAGRAPH,
    val text: String = "", val baseSizeSp: Int? = null, val formats: List<InlineFormat> = emptyList(),
    val checked: Boolean = false, val imageId: String? = null
)
@Serializable
data class NoteDocument(val schemaVersion: Int = 1, val blocks: List<NoteBlock> = listOf(NoteBlock())) {
    fun plainText(): String = blocks.filter { it.kind != BlockKind.IMAGE }.joinToString("\n") { it.text }
}
data class Note(val entity: NoteEntity, val document: NoteDocument?, val images: List<NoteImageEntity>, val error: String? = null)
data class NoteDraft(val title: String, val document: NoteDocument, val changedAt: Long)
data class TextSelection(val blockId: String, val start: Int = 0, val end: Int = start)
