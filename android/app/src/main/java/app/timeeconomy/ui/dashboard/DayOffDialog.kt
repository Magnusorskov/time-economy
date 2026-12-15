package app.timeeconomy.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Sick
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import app.timeeconomy.core.DayOff
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A day off as the Today page shows it: [from] to [through] and why ([DayOff]). */
data class DayOffRange(val from: LocalDate, val through: LocalDate, val why: String)

fun dayOffTitle(why: String?): String = if (why == DayOff.HOLIDAY) "Holiday" else "Sick day"

fun dayOffIcon(why: String?): ImageVector = if (why == DayOff.HOLIDAY) Icons.Default.BeachAccess else Icons.Default.Sick

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

fun formatRange(from: LocalDate, through: LocalDate): String =
    if (from == through) from.format(DAY) else "${from.format(DAY)} – ${through.format(DAY)}"

/** Groups single days into runs of days in a row with the same reason. */
fun rangesOf(days: Map<LocalDate, String>): List<DayOffRange> {
    val out = mutableListOf<DayOffRange>()
    for ((d, why) in days.toSortedMap()) {
        val last = out.lastOrNull()
        if (last != null && last.why == why && last.through.plusDays(1) == d) out[out.lastIndex] = last.copy(through = d)
        else out += DayOffRange(d, d, why)
    }
    return out
}

private enum class Span { TODAY, YESTERDAY_TOO, PICK }

/**
 * Takes days off (rule 22) behind the emergency password, and lists today's and planned ones so
 * they can be cancelled. Days from this week's Monday on can be picked: only this week's work
 * adds up, so earlier days don't matter.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DayOffDialog(
    today: LocalDate,
    planned: List<DayOffRange>,
    needsPassword: Boolean,
    wrongPassword: Boolean,
    onTake: (from: LocalDate, through: LocalDate, why: String, password: String) -> Unit,
    onCancel: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    var why by rememberSaveable { mutableStateOf(DayOff.SICK) }
    var span by rememberSaveable { mutableStateOf(Span.TODAY) }
    var picked by remember { mutableStateOf<Pair<LocalDate, LocalDate>?>(null) }
    var picking by remember { mutableStateOf(false) }
    var password by rememberSaveable { mutableStateOf("") }
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())

    val range: Pair<LocalDate, LocalDate>? = when (span) {
        Span.TODAY -> today to today
        Span.YESTERDAY_TOO -> today.minusDays(1) to today
        Span.PICK -> picked
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(dayOffIcon(why), contentDescription = null) },
        title = { Text("Day off") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (w in listOf(DayOff.SICK, DayOff.HOLIDAY)) {
                        FilterChip(
                            selected = why == w,
                            onClick = { why = w },
                            label = { Text(if (w == DayOff.SICK) "Sick" else "Holiday") },
                            leadingIcon = { Icon(dayOffIcon(w), contentDescription = null, Modifier.size(18.dp)) },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = span == Span.TODAY, onClick = { span = Span.TODAY }, label = { Text("Today") })
                    if (today.minusDays(1) >= monday) {
                        FilterChip(selected = span == Span.YESTERDAY_TOO, onClick = { span = Span.YESTERDAY_TOO }, label = { Text("Yesterday too") })
                    }
                    FilterChip(
                        selected = span == Span.PICK,
                        onClick = { span = Span.PICK; picking = true },
                        label = { Text(picked?.takeIf { span == Span.PICK }?.let { formatRange(it.first, it.second) } ?: "Pick dates") },
                        leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null, Modifier.size(18.dp)) },
                    )
                }
                if (needsPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        isError = wrongPassword,
                        supportingText = { if (wrongPassword) Text("Wrong password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                planned.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(dayOffIcon(p.why), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(formatRange(p.from, p.through), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onCancel(p.from) }) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = range != null && (!needsPassword || password.isNotEmpty()),
                onClick = { range?.let { onTake(it.first, it.second, why, password) } },
            ) { Text("Take day off") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (picking) {
        val mondayUtc = monday.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = (picked?.first ?: today).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            initialSelectedEndDateMillis = picked?.second?.atStartOfDay()?.toInstant(ZoneOffset.UTC)?.toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= mondayUtc
                override fun isSelectableYear(year: Int) = year >= monday.year
            },
        )
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        DatePickerDialog(
            onDismissRequest = { picking = false; if (picked == null) span = Span.TODAY },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        val start = day(state.selectedStartDateMillis!!)
                        picked = start to (state.selectedEndDateMillis?.let(::day) ?: start)
                        picking = false
                    },
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false; if (picked == null) span = Span.TODAY }) { Text("Cancel") } },
        ) {
            DateRangePicker(state = state, modifier = Modifier.height(500.dp), showModeToggle = false)
        }
    }
}
