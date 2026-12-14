package app.timeeconomy.blocker

import app.timeeconomy.ui.common.CoinText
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
import app.timeeconomy.ui.common.BuyPicker
import app.timeeconomy.ui.common.Pill
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row

/** Everything the lock screen shows. Built by the blocker from a [app.timeeconomy.core.Block]. */
data class LockOverlayState(
    val kind: Kind,
    val title: String,
    val message: String,
    /** e.g. "Start a Coding session to earn time". */
    val earnLabel: String? = null,
    /** e.g. "Start Coding": the last activity, started right from the lock. */
    val startLastLabel: String? = null,
    /** e.g. "Start YouTube (25m available)". */
    val spendLabel: String? = null,
    /** Prepaid: the most minutes that can be bought right here (0 = none). */
    val buyMaxMinutes: Int = 0,
    /** Price of the reward, milli-points per minute. */
    val buyMilliPerMinute: Int = 0,
    /** A break on a locked day: minutes left in it, and when it ends ("12:30"). */
    val breakLeftMinutes: Int? = null,
    val breakEndsAt: String? = null,
    /** Paused for banking: opens Android's accessibility settings to switch blocking back on. */
    val resumeLabel: String? = null,
) {
    enum class Kind { ZERO_BALANCE, NO_SESSION, FOCUS_CAP, BEDTIME, TAMPER, LOCKED, BUY, PAUSED }
}

sealed class LockOverlayAction {
    data object StartEarning : LockOverlayAction()
    data object StartLast : LockOverlayAction()
    data object StartReward : LockOverlayAction()
    data object Close : LockOverlayAction()
    data object ResumeBlocking : LockOverlayAction()
    data class Buy(val minutes: Int) : LockOverlayAction()
}

@Composable
fun LockOverlay(state: LockOverlayState, appearance: Appearance, onAction: (LockOverlayAction) -> Unit) {
    TimeEconomyTheme(appearance) {
        val colors = MaterialTheme.colorScheme
        val accent = when (state.kind) {
            LockOverlayState.Kind.BEDTIME, LockOverlayState.Kind.FOCUS_CAP, LockOverlayState.Kind.TAMPER,
            LockOverlayState.Kind.PAUSED -> colors.night
            else -> colors.spend
        }
        // On a wide (unfolded) screen the buttons would stretch edge to edge: keep a phone width.
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(32.dp),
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
                CoinText(state.message, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            state.breakEndsAt?.let {
                Spacer(Modifier.height(12.dp))
                Pill("Break until $it", colors.night)
            }
            Spacer(Modifier.height(32.dp))
            if (state.buyMaxMinutes > 0) {
                BuyPicker(
                    state.buyMaxMinutes, state.buyMilliPerMinute, colors.spend, colors.onSecondary,
                    onBuy = { onAction(LockOverlayAction.Buy(it)) },
                    usableMinutes = state.breakLeftMinutes,
                )
                Spacer(Modifier.height(8.dp))
            }
            state.resumeLabel?.let {
                Button(
                    onClick = { onAction(LockOverlayAction.ResumeBlocking) },
                    Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.night, contentColor = colors.onPrimary),
                ) { Text(it) }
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.startLastLabel?.let { last ->
                        Button(
                            onClick = { onAction(LockOverlayAction.StartLast) },
                            Modifier.weight(1f).height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.earn, contentColor = colors.onPrimary),
                        ) { Text(last, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    }
                    Button(
                        onClick = { onAction(LockOverlayAction.StartEarning) },
                        Modifier.weight(1f).height(52.dp),
                        colors = if (state.startLastLabel != null) {
                            ButtonDefaults.buttonColors(containerColor = colors.earn.copy(alpha = 0.14f), contentColor = colors.earn)
                        } else {
                            ButtonDefaults.buttonColors(containerColor = colors.earn, contentColor = colors.onPrimary)
                        },
                    ) { Text(it) }
                }
                Spacer(Modifier.height(8.dp))
            }
            OutlinedButton(onClick = { onAction(LockOverlayAction.Close) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Close") }
        }
        }
    }
}

private fun iconFor(kind: LockOverlayState.Kind): ImageVector = when (kind) {
    LockOverlayState.Kind.BEDTIME -> Icons.Default.Bedtime
    LockOverlayState.Kind.FOCUS_CAP -> Icons.Default.WorkOutline
    LockOverlayState.Kind.TAMPER, LockOverlayState.Kind.PAUSED -> Icons.Default.Shield
    else -> Icons.Default.Lock
}
