package app.timeeconomy.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * A field showing [text] that opens a 24-hour time picker. [minutes] is the current value
 * (minutes since midnight, or a duration in minutes when [duration] is true: then the picker is
 * typed hours and minutes instead of a clock face).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(
    text: String,
    minutes: Int?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    dialogTitle: String = label ?: "Time",
    duration: Boolean = false,
    isError: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = text, onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), singleLine = true, isError = isError,
            label = label?.let { { Text(it) } },
            placeholder = placeholder?.let { { Text(it) } },
        )
        // A read-only text field doesn't take taps itself; cover it.
        Box(Modifier.matchParentSize().clickable(role = Role.Button, onClickLabel = dialogTitle) { open = true })
    }
    if (open) {
        val start = (minutes ?: 0).coerceIn(0, 23 * 60 + 59)
        val picker = rememberTimePickerState(initialHour = start / 60, initialMinute = start % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(dialogTitle) },
            text = { if (duration) TimeInput(picker) else TimePicker(picker) },
            confirmButton = {
                TextButton(onClick = { open = false; onPick(picker.hour * 60 + picker.minute) }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}
