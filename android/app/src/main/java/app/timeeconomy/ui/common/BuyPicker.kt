package app.timeeconomy.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import kotlin.math.roundToInt

/** Quick picks shown above the slider, as far as they fit under [maxMinutes]. */
private val QUICK_MINUTES = listOf(5, 15, 30, 60)

/**
 * Choose how much reward time to buy, 1 minute up to [maxMinutes], and see what it costs.
 * Starts at 15 minutes (or the most allowed), never at "everything".
 */
@Composable
fun BuyPicker(
    maxMinutes: Int,
    milliPerMinute: Int,
    accent: Color,
    onAccent: Color,
    onBuy: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Minutes that can actually be used now, when less than [maxMinutes] (a break on a locked
     * day): the default and quick picks stop there, while more can still be bought.
     */
    usableMinutes: Int? = null,
) {
    if (maxMinutes <= 0) return
    val limit = usableMinutes?.coerceIn(1, maxMinutes) ?: maxMinutes
    // Not keyed on the maximum: it shrinks every minute towards sleep, which mustn't reset the pick.
    var picked by rememberSaveable { mutableIntStateOf(minOf(15, limit)) }
    val minutes = picked.coerceIn(1, maxMinutes)
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            formatMinutes(minutes * 60_000L),
            style = MaterialTheme.typography.headlineSmall,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        CoinText(
            formatPoints(minutes.toLong() * milliPerMinute),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (maxMinutes > 1) {
            Slider(
                value = minutes.toFloat(),
                onValueChange = { picked = it.roundToInt().coerceIn(1, maxMinutes) },
                valueRange = 1f..maxMinutes.toFloat(),
                steps = (maxMinutes - 2).coerceAtLeast(0),
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
            )
            val quick = (QUICK_MINUTES.filter { it < limit } + limit + maxMinutes).distinct()
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                quick.forEach { m ->
                    FilterChip(
                        selected = minutes == m,
                        onClick = { picked = m },
                        label = { Text(if (m == maxMinutes) "Max" else "$m m") },
                    )
                }
            }
        }
        Button(
            onClick = { onBuy(minutes) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
        ) { CoinText("Buy ${formatMinutes(minutes * 60_000L)} · ${formatPoints(minutes.toLong() * milliPerMinute)}", ring = accent) }
    }
}
