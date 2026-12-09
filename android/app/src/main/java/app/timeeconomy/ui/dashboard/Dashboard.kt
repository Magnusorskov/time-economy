package app.timeeconomy.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.Icon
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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.Notice
import app.timeeconomy.ui.common.PageHeader
import app.timeeconomy.ui.common.Pill
import app.timeeconomy.ui.common.ProgressLine
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.StartButton
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.iconForName
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.overline
import app.timeeconomy.ui.common.spend
import java.time.LocalDate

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
private val WEEKDAY = DateTimeFormatter.ofPattern("EEEE")

@Composable
fun DashboardScreenContent(
    state: DashboardScreenState,
    onEvent: (DashboardEvent) -> Unit,
    onNavigate: (DashboardNavIntent) -> Unit,
) {
    ScreenResourceNotNull(resource = state.data) { data ->
        val colors = MaterialTheme.colorScheme
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { PageHeader("Today", overline = LocalDate.now().format(WEEKDAY)) }
            item { BalanceCard(data) }
            state.message?.let { msg ->
                item {
                    AppCard(ScreenPadding, color = colors.errorContainer) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(msg, Modifier.weight(1f), color = colors.onErrorContainer)
                            TextButton(onClick = { onEvent(DashboardEvent.DismissMessage) }) { Text("OK") }
                        }
                    }
                }
            }
            data.active?.let { item { ActiveCard(it, onStop = { onEvent(DashboardEvent.Stop) }) } }
            if (!data.unlock.unlocked) item { UnlockCard(data.unlock, inFocus = data.focus.isNotEmpty()) }
            data.blackoutEndsAt?.let { end ->
                item { Notice(Icons.Default.Bedtime, "Bedtime: rewards are locked until ${end.format(TIME)}", colors.night, ScreenPadding) }
            }
            items(data.focus) { f ->
                Notice(
                    Icons.Default.WorkOutline,
                    "Focus window until ${f.endsAt.format(TIME)}: ${formatMinutes(f.remainingMillis)} of rewards left",
                    colors.night,
                    ScreenPadding,
                )
            }

            item { SectionTitle("Earn", Modifier.padding(top = 4.dp)) }
            item {
                AppCard(ScreenPadding) {
                    if (data.activities.isEmpty()) {
                        CardRow("No activities yet", "Add one to start earning", Icons.Default.Add, colors.earn, onClick = { onNavigate(DashboardNavIntent.OpenManage) })
                    }
                    data.activities.forEachIndexed { i, a ->
                        if (i > 0) RowDivider()
                        val running = data.active?.kind == SessionKind.ACTIVITY && data.active.name == a.name
                        CardRow(
                            title = a.name,
                            subtitle = if (a.work) "Work · ${formatRate(a.earn.milliPerMinute)} pt/min" else "${formatRate(a.earn.milliPerMinute)} pt/min",
                            icon = iconForName(a.name, isReward = false, work = a.work),
                            tint = colors.earn,
                        ) {
                            StartButton(colors.earn, enabled = !running, contentDescription = "Start ${a.name}") {
                                onEvent(DashboardEvent.StartActivity(a.id))
                            }
                        }
                    }
                }
            }

            item { SectionTitle("Spend", Modifier.padding(top = 4.dp)) }
            item {
                AppCard(ScreenPadding) {
                    data.rewards.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        CardRow(
                            title = r.reward.name,
                            subtitle = rewardSubtitle(r, data.unlock.unlocked),
                            icon = iconForName(r.reward.name, isReward = true),
                            tint = colors.spend,
                            enabled = r.canStart,
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                StartButton(colors.spend, enabled = r.canStart, contentDescription = "Start ${r.reward.name}") {
                                    onEvent(DashboardEvent.StartReward(r.reward.id))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun rewardSubtitle(r: DashboardScreenState.RewardItem, unlocked: Boolean): String = buildList {
    add("${formatRate(r.reward.cost.milliPerMinute)} pt/min")
    when {
        r.grantMillis > 0 -> add("${formatMinutes(r.grantMillis)} free today")
        r.canStart -> add("up to ${formatMinutes(r.spendableMillis)}")
        !unlocked && r.reward.hardBlock -> add("locked")
        else -> add("not enough points")
    }
    if (r.reward.id == BROWSING_REWARD_ID) add("all blocked sites")
}.joinToString(" · ")

@Composable
private fun BalanceCard(data: DashboardScreenState.Data) {
    val colors = MaterialTheme.colorScheme
    AppCard(ScreenPadding) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("POINTS", style = MaterialTheme.typography.overline, color = colors.onSurfaceVariant)
            Text(
                formatPoints(data.points).removeSuffix(" pts"),
                style = MaterialTheme.typography.displayMedium,
                color = colors.earn,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (data.weeklyReset) Pill("Expire Mon 00:00", colors.night, Icons.Default.EventRepeat)
                if (data.blackoutEndsAt != null) Pill("Bedtime", colors.night, Icons.Default.Bedtime)
            }
        }
    }
}

@Composable
private fun UnlockCard(u: UnlockStatus, inFocus: Boolean) {
    val colors = MaterialTheme.colorScheme
    AppCard(ScreenPadding) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = colors.spend, modifier = Modifier.size(18.dp))
                Text("Leisure unlocks after", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp).weight(1f))
            }
            if (u.workDay && !u.weekMet && u.workNeededMillis > 0) {
                ProgressLine(
                    "Work",
                    "${formatMinutes(u.workMillis)} / ${formatMinutes(u.workNeededMillis)}",
                    u.workMillis.toFloat() / u.workNeededMillis,
                    colors.earn,
                )
            }
            if (u.productiveNeededMillis > 0) {
                ProgressLine(
                    "Productive",
                    "${formatMinutes(u.productiveMillis)} / ${formatMinutes(u.productiveNeededMillis)}",
                    u.productiveMillis.toFloat() / u.productiveNeededMillis,
                    colors.earn,
                )
            }
            if (inFocus) {
                Text("The work break is open now.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActiveCard(active: DashboardScreenState.ActiveSession, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isReward = active.kind == SessionKind.REWARD
    val bg = if (isReward) colors.spend else colors.earn
    val fg = colors.surface
    AppCard(ScreenPadding, color = bg) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    (if (isReward) "Spending · " else "Earning · ") + active.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg.copy(alpha = 0.85f),
                )
                if (isReward && active.leftMillis != null) {
                    Text(formatClock(active.leftMillis), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"), color = fg)
                    Text("left", style = MaterialTheme.typography.bodyMedium, color = fg.copy(alpha = 0.85f))
                } else {
                    Text(formatClock(active.elapsedMillis), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"), color = fg)
                    Text("+${formatPoints(active.earnedPoints)}", style = MaterialTheme.typography.bodyMedium, color = fg.copy(alpha = 0.85f))
                }
            }
            FilledTonalButton(
                onClick = onStop,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = fg, contentColor = bg),
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Stop", Modifier.padding(start = 6.dp))
            }
        }
    }
}
