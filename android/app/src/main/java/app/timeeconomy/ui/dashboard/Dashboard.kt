package app.timeeconomy.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.Activity
import app.timeeconomy.core.Reward
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatClock
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.formatRate
import app.timeeconomy.core.UnlockStatus
import androidx.compose.material.icons.filled.Lock
import app.timeeconomy.service.SessionController
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// ---- state ----------------------------------------------------------------------------------

data class DashboardScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Transient message, e.g. why a reward couldn't start. */
    val message: String? = null,
) {
    data class Data(
        /** Balance in milli-points. */
        val points: Long,
        val weeklyReset: Boolean,
        val unlock: UnlockStatus,
        val active: ActiveSession?,
        val blackoutEndsAt: LocalTime?,
        val focus: List<FocusInfo>,
        val activities: List<Activity>,
        val rewards: List<RewardItem>,
    )

    data class ActiveSession(
        val name: String,
        val kind: SessionKind,
        val elapsedMillis: Long,
        /** Rewards: time until the session must stop. */
        val leftMillis: Long?,
        /** Milli-points earned so far (activities). */
        val earnedPoints: Long,
    )

    data class RewardItem(val reward: Reward, val grantMillis: Long, val spendableMillis: Long) {
        val canStart: Boolean get() = spendableMillis > 0
    }

    data class FocusInfo(val endsAt: LocalTime, val remainingMillis: Long)
}

sealed class DashboardEvent {
    data class StartActivity(val id: String) : DashboardEvent()
    data class StartReward(val id: String) : DashboardEvent()
    data object Stop : DashboardEvent()
    data object DismissMessage : DashboardEvent()
}

sealed class DashboardNavIntent {
    data object OpenManage : DashboardNavIntent()
}

// ---- view model -----------------------------------------------------------------------------

@HiltViewModel
class DashboardViewModel @Inject constructor(
    economyRepository: EconomyRepository,
    private val controller: SessionController,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<DashboardScreenState> = combine(
        economyRepository.live.filterNotNull(),
        message,
    ) { live, msg ->
        val e = live.economy
        val snap = live.snapshot
        val zone = e.zone
        val active = snap.active?.let { a ->
            val s = a.session
            val name = if (s.kind == SessionKind.ACTIVITY) e.config.activity(s.targetId)?.name else e.config.reward(s.targetId)?.name
            DashboardScreenState.ActiveSession(
                name = name ?: "Session",
                kind = s.kind,
                elapsedMillis = Duration.between(s.start, snap.now).toMillis(),
                leftMillis = a.mustStopAt?.let { Duration.between(snap.now, it).toMillis().coerceAtLeast(0) },
                earnedPoints = a.soFar.earnedPoints,
            )
        }
        DashboardScreenState(
            data = Resource.success(
                DashboardScreenState.Data(
                    points = snap.points,
                    weeklyReset = e.config.rules.weeklyReset,
                    unlock = snap.unlock,
                    active = active,
                    blackoutEndsAt = snap.blackout?.end?.atZone(zone)?.toLocalTime(),
                    focus = snap.focus.map {
                        DashboardScreenState.FocusInfo(it.occurrence.end.atZone(zone).toLocalTime(), it.remainingMillis)
                    },
                    activities = e.config.activities.filter { !it.archived },
                    rewards = e.config.rewards.filter { !it.archived }.map { r ->
                        DashboardScreenState.RewardItem(
                            reward = r,
                            grantMillis = e.eligibleGrants(r.id).sumOf { e.grantRemaining(it.id, snap) },
                            spendableMillis = e.spendable(r.id, snap),
                        )
                    },
                ),
            ),
            message = msg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardScreenState())

    fun onEvent(event: DashboardEvent) {
        when (event) {
            is DashboardEvent.StartActivity -> viewModelScope.launch { controller.startActivity(event.id) }
            is DashboardEvent.StartReward -> viewModelScope.launch {
                if (!controller.startReward(event.id)) message.value = "This reward can't start right now."
            }
            DashboardEvent.Stop -> viewModelScope.launch { controller.stop() }
            DashboardEvent.DismissMessage -> message.value = null
        }
    }
}

// ---- UI -------------------------------------------------------------------------------------

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigate: (DashboardNavIntent) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DashboardScreenContent(state = state, onEvent = viewModel::onEvent, onNavigate = onNavigate)
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun DashboardScreenContent(
    state: DashboardScreenState,
    onEvent: (DashboardEvent) -> Unit,
    onNavigate: (DashboardNavIntent) -> Unit,
) {
    ScreenResourceNotNull(resource = state.data) { data ->
        LazyColumn(Modifier.fillMaxWidth()) {
            item { BalanceHeader(data.points, data.weeklyReset) }
            unlockText(data.unlock, inFocus = data.focus.isNotEmpty())?.let { text ->
                item { StatusRow(Icons.Default.Lock, text) }
            }
            data.blackoutEndsAt?.let { end ->
                item {
                    StatusRow(Icons.Default.Bedtime, "Bedtime: rewards are locked until ${end.format(TIME)}")
                }
            }
            items(data.focus) { f ->
                StatusRow(
                    Icons.Default.WorkOutline,
                    "Focus window until ${f.endsAt.format(TIME)}: ${formatMinutes(f.remainingMillis)} of rewards left",
                )
            }
            state.message?.let { msg ->
                item {
                    Card(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(msg, Modifier.weight(1f))
                            Button(onClick = { onEvent(DashboardEvent.DismissMessage) }) { Text("OK") }
                        }
                    }
                }
            }
            data.active?.let { item { ActiveCard(it, onStop = { onEvent(DashboardEvent.Stop) }) } }

            item { SectionTitle("Earn") }
            if (data.activities.isEmpty()) {
                item { EmptyHint("Add an activity to start earning.") { onNavigate(DashboardNavIntent.OpenManage) } }
            }
            items(data.activities, key = { "a-" + it.id }) { a ->
                ListItem(
                    headlineContent = { Text(a.name) },
                    supportingContent = {
                        Text("${formatRate(a.earn.milliPerMinute)} pt/min" + if (a.work) " · work" else "")
                    },
                    trailingContent = {
                        FilledTonalIconButton(onClick = { onEvent(DashboardEvent.StartActivity(a.id)) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Start ${a.name}")
                        }
                    },
                )
            }

            item { SectionTitle("Spend") }
            items(data.rewards, key = { "r-" + it.reward.id }) { r ->
                val details = buildList {
                    add("${formatRate(r.reward.cost.milliPerMinute)} pt/min")
                    if (r.grantMillis > 0) add("${formatMinutes(r.grantMillis)} free today")
                    add("${formatMinutes(r.spendableMillis)} available")
                    if (!r.reward.hardBlock) add("not blocked")
                }.joinToString(" · ")
                ListItem(
                    headlineContent = { Text(r.reward.name) },
                    supportingContent = { Text(details) },
                    trailingContent = {
                        FilledTonalIconButton(
                            enabled = r.canStart,
                            onClick = { onEvent(DashboardEvent.StartReward(r.reward.id)) },
                        ) { Icon(Icons.Default.PlayArrow, contentDescription = "Start ${r.reward.name}") }
                    },
                )
            }
            item { Spacer(Modifier.padding(24.dp)) }
        }
    }
}

@Composable
private fun BalanceHeader(points: Long, weeklyReset: Boolean) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Points", style = MaterialTheme.typography.labelLarge)
        Text(formatPoints(points), style = MaterialTheme.typography.displayMedium)
        if (weeklyReset) Text("Expire Monday 00:00", style = MaterialTheme.typography.bodySmall)
    }
}

/** What's left before rewards unlock today, or null when they're unlocked. */
private fun unlockText(u: UnlockStatus, inFocus: Boolean): String? {
    if (u.unlocked) return null
    val todo = buildList {
        if (!u.workMet) add("${formatMinutes(u.workLeftMillis)} more work")
        if (!u.productiveMet) add("${formatMinutes(u.productiveLeftMillis)} more productive time")
    }.joinToString(" and ")
    return "Rewards unlock after $todo" + if (inFocus) " (the work break is open now)" else ""
}

@Composable
private fun StatusRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
        Text(text, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ActiveCard(active: DashboardScreenState.ActiveSession, onStop: () -> Unit) {
    val isReward = active.kind == SessionKind.REWARD
    Card(
        Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isReward) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
        ),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (isReward) "Spending on" else "Earning with", style = MaterialTheme.typography.labelMedium)
                Text(active.name, style = MaterialTheme.typography.titleLarge)
                if (isReward && active.leftMillis != null) {
                    Text("${formatClock(active.leftMillis)} left", style = MaterialTheme.typography.headlineSmall)
                } else {
                    Text(formatClock(active.elapsedMillis), style = MaterialTheme.typography.headlineSmall)
                    Text("+${formatPoints(active.earnedPoints)} earned", style = MaterialTheme.typography.bodyMedium)
                }
            }
            FilledTonalIconButton(onClick = onStop) { Icon(Icons.Default.Stop, contentDescription = "Stop") }
        }
    }
}

@Composable
private fun EmptyHint(text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        Button(onClick = onClick) { Text("Set up") }
    }
}
