package app.timeeconomy.blocker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.spend
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.timeeconomy.ui.common.TimeEconomyTheme
import app.timeeconomy.ui.common.Appearance

/** Everything the lock screen shows. Built by the blocker from a [app.timeeconomy.core.Block]. */
data class LockOverlayState(
    val kind: Kind,
    val title: String,
    val message: String,
    /** e.g. "Start a Coding session to earn time". */
    val earnLabel: String? = null,
    /** e.g. "Start YouTube (25m available)". */
    val spendLabel: String? = null,
    /** Prepaid: amounts of time that can be bought right here. */
    val buyOptions: List<BuyOption> = emptyList(),
) {
    enum class Kind { ZERO_BALANCE, NO_SESSION, FOCUS_CAP, BEDTIME, TAMPER, LOCKED, BUY }

    data class BuyOption(val minutes: Int, val label: String)
}

sealed class LockOverlayAction {
    data object StartEarning : LockOverlayAction()
    data object StartReward : LockOverlayAction()
    data object Close : LockOverlayAction()
    data class Buy(val minutes: Int) : LockOverlayAction()
}

@Composable
fun LockOverlay(state: LockOverlayState, appearance: Appearance, onAction: (LockOverlayAction) -> Unit) {
    TimeEconomyTheme(appearance) {
        val colors = MaterialTheme.colorScheme
        val accent = when (state.kind) {
            LockOverlayState.Kind.BEDTIME, LockOverlayState.Kind.FOCUS_CAP, LockOverlayState.Kind.TAMPER -> colors.night
            else -> colors.spend
        }
        Column(
            Modifier.fillMaxSize().background(colors.background).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(96.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(iconFor(state.kind), contentDescription = null, tint = accent, modifier = Modifier.size(44.dp)) }
            Spacer(Modifier.height(24.dp))
            Text(state.title, style = MaterialTheme.typography.headlineMedium, color = colors.onBackground, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            if (state.message.isNotBlank()) {
                Text(state.message, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(32.dp))
            state.buyOptions.forEach { option ->
                Button(
                    onClick = { onAction(LockOverlayAction.Buy(option.minutes)) },
                    Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.spend, contentColor = colors.onSecondary),
                ) { Text("Buy ${option.label}") }
                Spacer(Modifier.height(8.dp))
            }
            state.spendLabel?.let {
                Button(
                    onClick = { onAction(LockOverlayAction.StartReward) },
                    Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.spend, contentColor = colors.onSecondary),
                ) { Text(it) }
                Spacer(Modifier.height(8.dp))
            }
            state.earnLabel?.let {
                Button(
                    onClick = { onAction(LockOverlayAction.StartEarning) },
                    Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.earn, contentColor = colors.onPrimary),
                ) { Text(it) }
                Spacer(Modifier.height(8.dp))
            }
            OutlinedButton(onClick = { onAction(LockOverlayAction.Close) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Close") }
        }
    }
}

private fun iconFor(kind: LockOverlayState.Kind): ImageVector = when (kind) {
    LockOverlayState.Kind.BEDTIME -> Icons.Default.Bedtime
    LockOverlayState.Kind.FOCUS_CAP -> Icons.Default.WorkOutline
    LockOverlayState.Kind.TAMPER -> Icons.Default.Shield
    else -> Icons.Default.Lock
}
