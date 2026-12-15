package app.timeeconomy.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.timeeconomy.core.WorkLog
import app.timeeconomy.formatMinutes
import app.timeeconomy.ui.common.Pill
import app.timeeconomy.ui.common.TimeField
import java.time.LocalTime

/** The "add work you forgot to time" dialog (rule 23): what the Today page knows about it. */
data class LogWorkUi(
    /** The earliest start allowed: today's workday start, or midnight when none is set. */
    val earliest: LocalTime,
    /** Suggested start: where the timer gap begins (after the last session today), never before [earliest]. */
    val suggestedFrom: LocalTime,
    /** Now, to the minute: the latest end allowed. */
    val latest: LocalTime,
    val problem: WorkLog.Problem? = null,
    val wrongPassword: Boolean = false,
)

fun WorkLog.Problem.text(earliest: LocalTime): String = when (this) {
    WorkLog.Problem.TOO_SHORT -> "Pick at least a minute"
    WorkLog.Problem.TOO_EARLY -> "Not before ${earliest.format(TIME_FORMAT)}"
    WorkLog.Problem.IN_FUTURE -> "Not later than now"
    WorkLog.Problem.OVERLAPS -> "Overlaps time already in the log"
    WorkLog.Problem.NO_WORK -> "No Work activity"
}

private val TIME_FORMAT = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

/**
 * Adds today's Work that ran without the timer. Behind the emergency password, today only, from
 * the workday's start until now, and it earns no points: it only counts toward work hours.
 */
@Composable
fun LogWorkDialog(
    ui: LogWorkUi,
    needsPassword: Boolean,
    onAdd: (from: LocalTime, to: LocalTime, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var from by rememberSaveable { mutableStateOf(ui.suggestedFrom.toMinute()) }
    var to by rememberSaveable { mutableStateOf(ui.latest.toMinute()) }
    var password by rememberSaveable { mutableStateOf("") }
    val minutes = to - from
    // Checked here as the user picks; the full check (overlaps too) runs when adding.
    val local = when {
        from < ui.earliest.toMinute() -> WorkLog.Problem.TOO_EARLY
        to > ui.latest.toMinute() -> WorkLog.Problem.IN_FUTURE
        minutes < 1 -> WorkLog.Problem.TOO_SHORT
        else -> null
    }
    // The times the last Add was checked with: its problem (e.g. an overlap) only shows while they're
    // still picked, so changing a time clears it.
    var addedFrom by rememberSaveable { mutableStateOf(-1) }
    var addedTo by rememberSaveable { mutableStateOf(-1) }
    val problem = local ?: ui.problem?.takeIf { from == addedFrom && to == addedTo }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.History, contentDescription = null) },
        title = { Text("Add forgotten work") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TimeField(
                        text = formatClock(from), minutes = from, onPick = { from = it },
                        label = "From", isError = problem == WorkLog.Problem.TOO_EARLY || problem == WorkLog.Problem.OVERLAPS,
                        modifier = Modifier.weight(1f),
                    )
                    TimeField(
                        text = formatClock(to), minutes = to, onPick = { to = it },
                        label = "To", isError = problem == WorkLog.Problem.IN_FUTURE || problem == WorkLog.Problem.OVERLAPS,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tint = MaterialTheme.colorScheme.primary
                    if (minutes > 0) Pill(formatMinutes(minutes * 60_000L), tint, Icons.Default.Work)
                    Pill("+0 pts", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (problem != null) {
                    Text(problem.text(ui.earliest), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (needsPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        isError = ui.wrongPassword,
                        supportingText = { if (ui.wrongPassword) Text("Wrong password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = local == null && (!needsPassword || password.isNotEmpty()),
                onClick = {
                    addedFrom = from
                    addedTo = to
                    onAdd(LocalTime.of(from / 60, from % 60), LocalTime.of(to / 60, to % 60), password)
                },
            ) { Text("Add work") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun LocalTime.toMinute(): Int = hour * 60 + minute

private fun formatClock(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)
