package com.orbit.productivity.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun MonthGrid(month: YearMonth, selected: LocalDate?, today: LocalDate = LocalDate.now(),
    description: (LocalDate) -> String = { "" }, indicator: @Composable (LocalDate) -> Unit = {},
    enabled: (LocalDate) -> Boolean = { true }, onSelect: (LocalDate) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, 336.dp)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
            Row { listOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun").forEach { label ->
                Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.bodyMedium) }
            } }
            val first = month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())
            val weeks = (month.atDay(1).dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
            repeat(weeks) { week ->
                Row {
                    repeat(7) { column ->
                        val date = first.plusDays((week * 7 + column).toLong())
                        val currentMonth = YearMonth.from(date) == month
                        val chosen = selected == date
                        Surface(onClick = { onSelect(date) }, enabled = currentMonth && enabled(date),
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp).padding(1.dp).semantics {
                                contentDescription = "${dateLabel(date)}${if (date == today) " Today" else ""} ${description(date)}"
                                this.selected = chosen
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            contentColor = if (chosen) MaterialTheme.colorScheme.onPrimary else if (currentMonth) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            border = if (date == today) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(date.dayOfMonth.toString())
                                indicator(date)
                            }
                        }
                    }
                }
            }
        }
    }
}
