package app.timeeconomy.ui.dashboard

import app.timeeconomy.ui.common.Coin
import app.timeeconomy.ui.common.CoinText
import app.timeeconomy.ui.common.Pill
import app.timeeconomy.ui.common.tintFor
import app.timeeconomy.ui.common.iconFor
import app.timeeconomy.ui.common.rememberAppIcon
import app.timeeconomy.ui.common.AppIcon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import app.timeeconomy.data.ConfigRepository
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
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
import app.timeeconomy.service.SessionController
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.Notice
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.iconForName
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.overline
import app.timeeconomy.ui.common.spend
import java.time.LocalDate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import app.timeeconomy.ui.common.BuyPicker
import app.timeeconomy.blocker.DeviceStatus
import androidx.compose.material.icons.filled.Shield
import app.timeeconomy.ui.common.IconBadge
import app.timeeconomy.ui.common.RateChip
import app.timeeconomy.ui.common.CoinSnackbar

// ---- state ----------------------------------------------------------------------------------

data class DashboardScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Transient message, e.g. why a reward couldn't start. */
    val message: String? = null,
    /** Reward whose buy dialog is open. */
    val buying: String? = null,
    /** Activity whose "start the timer?" popup is open. */
    val confirmStart: String? = null,
    /** A short note shown at the bottom once, e.g. "Coding stopped · +12 pts". */
    val snackbar: String? = null,
    /** The day-off dialog (rule 22): null when closed. */
    val dayOff: DayOffUi? = null,
    /** The "add forgotten work" dialog (rule 23): null when closed. */
    val logWork: LogWorkUi? = null,
) {
    data class DayOffUi(val wrongPassword: Boolean = false)

    data class Data(
        /** Balance in milli-points. */
        val points: Long,
        val weeklyReset: Boolean,
        val unlock: UnlockStatus,
        val active: ActiveSession?,
        val blackoutEndsAt: LocalTime?,
        val focus: List<FocusInfo>,
        /** End of the work break running now (rule 20). */
        val breakEndsAt: LocalTime? = null,
        /** Time left in that break, when the day is still locked (rewards close when it ends). */
        val breakLeftMillis: Long? = null,
        /** Break length when the "Start break" button applies (locked workday, not taken yet); else 0. */
        val breakOffer: Int = 0,
        val activities: List<Activity>,
        /** Time spent on each activity today (finished sessions plus the running one). */
        val todayMillis: Map<String, Long> = emptyMap(),
        val rewards: List<RewardItem>,
        /** The blocker is switched on but Android isn't running it (e.g. after an update). */
        val blockerStuck: Boolean = false,
        /** The blocker is switched off in Android's accessibility settings. */
        val blockerOff: Boolean = false,
        /** Switched off for a banking pause: apps are still blocked through Usage access. */
        val bankingPaused: Boolean = false,
        val today: LocalDate = LocalDate.now(),
        /** Work hours are set, so days off can be taken. */
        val workRule: Boolean = false,
        /** Today's and planned days off (rule 22). */
        val daysOff: List<DayOffRange> = emptyList(),
        /** Days off need the emergency password. */
        val dayOffNeedsPassword: Boolean = false,
    )

    data class ActiveSession(
        val name: String,
        val kind: SessionKind,
        val elapsedMillis: Long,
        /** Rewards: time until the session must stop. */
        val leftMillis: Long?,
        /** Milli-points earned so far (activities). */
        val earnedPoints: Long,
        /** An activity on pause: its clock is frozen until resumed. */
        val paused: Boolean = false,
    )

    data class RewardItem(
        val reward: Reward,
        val grantMillis: Long,
        val spendableMillis: Long,
        /** Bought time not used yet. */
        val creditMillis: Long,
        /** How much more can be bought right now. */
        val buyableMillis: Long,
        /** An app reward none of whose apps is on this phone. */
        val notInstalled: Boolean = false,
    ) {
        val canStart: Boolean get() = spendableMillis > 0
        val canBuy: Boolean get() = buyableMillis >= 60_000
    }

    data class FocusInfo(val endsAt: LocalTime, val remainingMillis: Long)
}

sealed class DashboardEvent {
    data class AskStart(val id: String) : DashboardEvent()
    data object DismissStart : DashboardEvent()
    data class StartActivity(val id: String) : DashboardEvent()
    data class StartReward(val id: String) : DashboardEvent()
    data object Stop : DashboardEvent()
    data object Pause : DashboardEvent()
    data object Resume : DashboardEvent()
    data object DismissMessage : DashboardEvent()
    data object SnackbarShown : DashboardEvent()
    data class OpenBuy(val rewardId: String) : DashboardEvent()
    data class Buy(val rewardId: String, val minutes: Int) : DashboardEvent()
    data object DismissBuy : DashboardEvent()
    data object StartBreak : DashboardEvent()
    data object EndBreak : DashboardEvent()
    data object OpenDayOff : DashboardEvent()
    data object DismissDayOff : DashboardEvent()
    data class TakeDayOff(val from: LocalDate, val through: LocalDate, val why: String, val password: String) : DashboardEvent()
    data class CancelDayOff(val day: LocalDate) : DashboardEvent()
    data object OpenLogWork : DashboardEvent()
    data object DismissLogWork : DashboardEvent()
    data class LogWork(val from: LocalTime, val to: LocalTime, val password: String) : DashboardEvent()
    /** New order after a long-press drag on the Today page (same order as in Settings). */
    data class ReorderActivities(val ids: List<String>) : DashboardEvent()
    data class ReorderRewards(val ids: List<String>) : DashboardEvent()
}

sealed class DashboardNavIntent {
    data object OpenManage : DashboardNavIntent()
    /** Android's accessibility settings for the blocker. */
    data object OpenBlockerSettings : DashboardNavIntent()
}

// ---- view model -----------------------------------------------------------------------------

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val economyRepository: EconomyRepository,
    private val controller: SessionController,
    private val configRepository: ConfigRepository,
    private val deviceStatus: DeviceStatus,
    private val protection: app.timeeconomy.data.ProtectionRepository,
    private val sessionRepository: app.timeeconomy.data.SessionRepository,
    private val workReminder: app.timeeconomy.data.WorkReminderRepository,
    installedApps: app.timeeconomy.data.InstalledApps,
) : ViewModel() {

    /** Launchable apps on this phone; null until loaded (then nothing shows as missing). */
    private val installed = MutableStateFlow<Set<String>?>(null)

    init {
        viewModelScope.launch { installed.value = installedApps.launchablePackages() }
    }

    private val message = MutableStateFlow<String?>(null)
    private val buying = MutableStateFlow<String?>(null)
    private val confirmStart = MutableStateFlow<String?>(null)
    private val snackbar = MutableStateFlow<String?>(null)
    private val dayOff = MutableStateFlow<DashboardScreenState.DayOffUi?>(null)
    private val logWork = MutableStateFlow<LogWorkUi?>(null)

    val state: StateFlow<DashboardScreenState> = combine(
        economyRepository.live.filterNotNull(),
        message,
        combine(buying, dayOff, logWork) { b, d, l -> Triple(b, d, l) },
        confirmStart,
        snackbar,
    ) { live, msg, (buyingId, dayOffUi, logWorkUi), startId, note ->
        val e = live.economy
        val snap = live.snapshot
        val zone = e.zone
        val (blockerOn, blockerRunning) = deviceStatus.blocker()
        val active = snap.active?.let { a ->
            val s = a.session
            val name = if (s.kind == SessionKind.ACTIVITY) e.config.activity(s.targetId)?.name else e.config.reward(s.targetId)?.name
            DashboardScreenState.ActiveSession(
                name = name ?: "Session",
                kind = s.kind,
                // Running time only: a pause freezes the clock.
                elapsedMillis = a.soFar.durationMillis,
                leftMillis = a.mustStopAt?.let { Duration.between(snap.now, it).toMillis().coerceAtLeast(0) },
                earnedPoints = a.soFar.earnedPoints,
                paused = s.paused,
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
                    // Sleep overrides a break, so "rewards are open" would be wrong then.
                    breakEndsAt = snap.onBreak?.takeIf { snap.blackout == null }?.end?.atZone(zone)?.toLocalTime(),
                    breakLeftMillis = snap.onBreak?.takeIf { snap.blackout == null && !snap.unlock.unlocked }
                        ?.let { Duration.between(snap.now, it.end).toMillis().coerceAtLeast(0) },
                    breakOffer = e.config.rules.breakMinutes.takeIf {
                        it > 0 && snap.onBreak == null && !snap.breakTakenToday && snap.blackout == null &&
                            snap.unlock.workDay && !snap.unlock.unlocked
                    } ?: 0,
                    // With no work hours set (the Work rule switched off), Work isn't shown.
                    activities = e.config.activities.filter {
                        !it.archived && !(it.work && e.config.rules.workMinutesInWeek(false) + e.config.rules.workMinutesInWeek(true) == 0)
                    },
                    todayMillis = (snap.settlements.filter { it.day == snap.today && (it.session.kind == SessionKind.ACTIVITY || it.session.kind == SessionKind.LOGGED_WORK) }
                        .map { it.session.targetId to it.durationMillis } +
                        listOfNotNull(snap.active?.takeIf { it.session.kind == SessionKind.ACTIVITY }
                            ?.let { it.session.targetId to it.soFar.durationMillis }))
                        .groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.sum() },
                    rewards = e.config.rewards.filter { !it.archived }.map { r ->
                        DashboardScreenState.RewardItem(
                            reward = r,
                            grantMillis = e.eligibleGrants(r.id).sumOf { e.grantRemaining(it.id, snap) },
                            spendableMillis = e.spendable(r.id, snap),
                            creditMillis = snap.credit(r.id),
                            buyableMillis = e.buyable(r.id, snap),
                            notInstalled = installed.value?.let { apps ->
                                r.id != BROWSING_REWARD_ID && r.domains.isEmpty() && r.packages.isNotEmpty() && r.packages.none { it in apps }
                            } == true,
                        )
                    },
                    blockerStuck = blockerOn && !blockerRunning,
                    blockerOff = !blockerOn,
                    bankingPaused = !blockerOn && deviceStatus.bankingPaused(),
                    today = snap.today,
                    workRule = e.config.rules.workMinutesInWeek(false) + e.config.rules.workMinutesInWeek(true) > 0,
                    daysOff = rangesOf(snap.daysOff.filterKeys { !it.isBefore(snap.today) }),
                    dayOffNeedsPassword = protection.hasPassword,
                ),
            ),
            message = msg,
            buying = buyingId,
            confirmStart = startId,
            snackbar = note,
            dayOff = dayOffUi,
            logWork = logWorkUi,
        )
    }
        // The per-reward maths runs every second; keep it off the main thread.
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardScreenState())

    /** Today's workday start (minutes since midnight) from Work hours, or null when none is set. */
    private fun todayStartMinute(): Int? = workReminder.settings.value.starts[LocalDate.now().dayOfWeek]

    /** Opens the dialog suggesting the gap after the last session today, from the workday start on. */
    private fun logWorkUi(): LogWorkUi {
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        val earliest = app.timeeconomy.core.WorkLog.earliest(now.toInstant(), zone, todayStartMinute())
        val snap = economyRepository.live.value?.snapshot
        val ends = snap?.settlements.orEmpty().filter { it.session.kind != app.timeeconomy.core.SessionKind.PURCHASE }.map { it.effectiveEnd } +
            snap?.breaks.orEmpty().map { it.end }
        val lastEnd = ends.filter { it.isAfter(earliest) && !it.isAfter(now.toInstant()) }.maxOrNull()
        fun local(t: java.time.Instant) = t.atZone(zone).toLocalTime().withSecond(0).withNano(0)
        val latest = now.toLocalTime().withSecond(0).withNano(0)
        // A session ending mid-minute: start from the next full minute so it doesn't overlap.
        val from = lastEnd?.let { local(it.plusSeconds(59)) } ?: local(earliest)
        return LogWorkUi(earliest = local(earliest), suggestedFrom = minOf(from, latest), latest = latest)
    }

    fun onEvent(event: DashboardEvent) {
        when (event) {
            is DashboardEvent.AskStart -> confirmStart.value = event.id
            DashboardEvent.DismissStart -> confirmStart.value = null
            is DashboardEvent.StartActivity -> {
                confirmStart.value = null
                viewModelScope.launch { controller.startActivity(event.id) }
            }
            is DashboardEvent.StartReward -> viewModelScope.launch {
                if (!controller.startReward(event.id)) message.value = "Can't start now"
            }
            DashboardEvent.Stop -> viewModelScope.launch { controller.stop() }
            DashboardEvent.Pause -> viewModelScope.launch { controller.pause() }
            DashboardEvent.Resume -> viewModelScope.launch { controller.resume() }
            DashboardEvent.DismissMessage -> message.value = null
            is DashboardEvent.OpenBuy -> buying.value = event.rewardId
            DashboardEvent.DismissBuy -> buying.value = null
            is DashboardEvent.Buy -> viewModelScope.launch {
                buying.value = null
                if (!controller.buy(event.rewardId, event.minutes)) message.value = "Couldn't buy"
            }
            DashboardEvent.StartBreak -> viewModelScope.launch {
                val started = controller.startBreak()
                when {
                    started == null -> message.value = "Can't start a break now"
                    started.stoppedName != null -> snackbar.value = started.stoppedName + " stopped" +
                        (started.earnedPoints?.let { " · +${formatPoints(it)}" } ?: "")
                }
            }
            DashboardEvent.SnackbarShown -> snackbar.value = null
            DashboardEvent.EndBreak -> viewModelScope.launch { controller.endBreak() }
            DashboardEvent.OpenDayOff -> dayOff.value = DashboardScreenState.DayOffUi()
            DashboardEvent.DismissDayOff -> dayOff.value = null
            is DashboardEvent.TakeDayOff -> viewModelScope.launch {
                if (!protection.checkPassword(event.password, "DAY_OFF")) {
                    dayOff.value = DashboardScreenState.DayOffUi(wrongPassword = true)
                    return@launch
                }
                sessionRepository.takeDaysOff(event.from, event.through, event.why)
                dayOff.value = null
                snackbar.value = dayOffTitle(event.why) + if (event.from == event.through) "" else " · ${formatRange(event.from, event.through)}"
            }
            is DashboardEvent.CancelDayOff -> viewModelScope.launch { sessionRepository.cancelDayOff(event.day) }
            DashboardEvent.OpenLogWork -> {
                confirmStart.value = null
                logWork.value = logWorkUi()
            }
            DashboardEvent.DismissLogWork -> logWork.value = null
            is DashboardEvent.LogWork -> viewModelScope.launch {
                val ui = logWork.value ?: return@launch
                if (!protection.checkPassword(event.password, "LOG_WORK")) {
                    logWork.value = ui.copy(wrongPassword = true, problem = null)
                    return@launch
                }
                val config = economyRepository.live.value?.economy?.config ?: return@launch
                val zone = java.time.ZoneId.systemDefault()
                val today = LocalDate.now(zone)
                val start = today.atTime(event.from).atZone(zone).toInstant()
                val end = today.atTime(event.to).atZone(zone).toInstant()
                val problem = sessionRepository.logWork(config, start, end, todayStartMinute())
                if (problem != null) {
                    logWork.value = ui.copy(problem = problem, wrongPassword = false)
                } else {
                    logWork.value = null
                    snackbar.value = "Work added · ${formatMinutes(Duration.between(start, end).toMillis())}"
                }
            }
            is DashboardEvent.ReorderActivities -> viewModelScope.launch { configRepository.reorderActivityIds(event.ids) }
            is DashboardEvent.ReorderRewards -> viewModelScope.launch { configRepository.reorderRewardIds(event.ids) }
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
        val colors = MaterialTheme.colorScheme
        val listState = rememberLazyGridState()
        val haptic = LocalHapticFeedback.current
        // Local order while dragging; reset whenever the saved order changes.
        val actIds = data.activities.map { it.id }
        val rewIds = data.rewards.map { it.reward.id }
        var actOrder by remember(actIds) { mutableStateOf(actIds) }
        var rewOrder by remember(rewIds) { mutableStateOf(rewIds) }
        // The running activity is in the card at the top, so its tile is hidden (it stays in actOrder,
        // so a drag while it runs keeps its place).
        val activities = actOrder.mapNotNull { id -> data.activities.firstOrNull { it.id == id } }
            .filterNot { data.active?.kind == SessionKind.ACTIVITY && data.active.name == it.name }
        val rewards = rewOrder.mapNotNull { id -> data.rewards.firstOrNull { it.reward.id == id } }
        val reorder = rememberReorderableLazyGridState(listState) { from, to ->
            val a = from.key as? String ?: return@rememberReorderableLazyGridState
            val b = to.key as? String ?: return@rememberReorderableLazyGridState
            // Tiles only move within their own section.
            when {
                a.startsWith(ACT) && b.startsWith(ACT) -> actOrder = actOrder.moved(a.removePrefix(ACT), b.removePrefix(ACT))
                a.startsWith(REW) && b.startsWith(REW) -> rewOrder = rewOrder.moved(a.removePrefix(REW), b.removePrefix(REW))
                else -> return@rememberReorderableLazyGridState
            }
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        // The hero's tint runs behind the status bar; once scrolled, a scrim keeps text from
        // sliding under the clock.
        val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
        Box {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            full { Hero(data, onEvent) }
            state.message?.let { msg ->
                full {
                    AppCard(ScreenPadding, color = colors.errorContainer) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(msg, Modifier.weight(1f), color = colors.onErrorContainer)
                            TextButton(onClick = { onEvent(DashboardEvent.DismissMessage) }) { Text("OK") }
                        }
                    }
                }
            }
            if (data.blockerStuck || data.blockerOff) {
                full {
                    Notice(
                        Icons.Default.Shield,
                        when {
                            data.blockerStuck -> "Android stopped the blocker. Tap, then switch Time Economy off and on."
                            data.bankingPaused -> "Paused for banking. Tap to switch blocking back on."
                            else -> "Blocking is off. Tap to turn it on."
                        },
                        colors.error,
                        ScreenPadding,
                        onClick = { onNavigate(DashboardNavIntent.OpenBlockerSettings) },
                    )
                }
            }
            full {
                UnlockCard(
                    data.unlock,
                    inFocus = data.focus.isNotEmpty(),
                    onDayOff = if (data.workRule && data.unlock.dayOff == null) ({ onEvent(DashboardEvent.OpenDayOff) }) else null,
                )
            }
            data.unlock.dayOff?.let { why ->
                full {
                    AppCard(ScreenPadding, color = colors.earn.copy(alpha = 0.12f)) {
                        CardRow(
                            title = dayOffTitle(why),
                            subtitle = data.daysOff.firstOrNull { it.from <= data.today }?.takeIf { it.through > it.from }
                                ?.let { formatRange(it.from, it.through) },
                            icon = dayOffIcon(why),
                            tint = colors.earn,
                            onClick = { onEvent(DashboardEvent.OpenDayOff) },
                        ) { TextButton(onClick = { onEvent(DashboardEvent.CancelDayOff(data.today)) }) { Text("Undo") } }
                    }
                }
            }
            data.blackoutEndsAt?.let { end ->
                full { Notice(Icons.Default.Bedtime, "Sleep until ${end.format(TIME)}", colors.night, ScreenPadding) }
            }
            data.breakEndsAt?.let { end ->
                full {
                    AppCard(ScreenPadding, color = colors.night.copy(alpha = 0.12f)) {
                        CardRow(
                            title = "On break until ${end.format(TIME)}",
                            subtitle = "Rewards are open until then",
                            icon = Icons.Default.Coffee,
                            tint = colors.night,
                        ) { TextButton(onClick = { onEvent(DashboardEvent.EndBreak) }) { Text("End") } }
                    }
                }
            }
            if (data.breakOffer > 0) {
                full {
                    AppCard(ScreenPadding) {
                        CardRow(
                            title = "Start ${data.breakOffer} min break",
                            subtitle = null,
                            icon = Icons.Default.Coffee,
                            tint = colors.night,
                            onClick = { onEvent(DashboardEvent.StartBreak) },
                        )
                    }
                }
            }
            items(data.focus, span = { GridItemSpan(maxLineSpan) }) { f ->
                Notice(
                    Icons.Default.WorkOutline,
                    "Break until ${f.endsAt.format(TIME)} · ${formatMinutes(f.remainingMillis)} left",
                    colors.night,
                    ScreenPadding,
                )
            }

            full { SectionHeader("Earn", null) }
            if (data.activities.isEmpty()) {
                full {
                    AppCard(ScreenPadding) {
                        CardRow("Add an activity", null, Icons.Default.Add, colors.earn, onClick = { onNavigate(DashboardNavIntent.OpenManage) })
                    }
                }
            }
            itemsIndexed(activities, key = { _, a -> ACT + a.id }) { i, a ->
                ReorderableItem(reorder, key = ACT + a.id) { dragging ->
                    val running = data.active?.kind == SessionKind.ACTIVITY && data.active.name == a.name
                    Tile(
                        name = a.name,
                        detail = when {
                            running -> "Running"
                            // The name already says Work: show what's left of today's hours instead.
                            a.work -> when {
                                data.unlock.dayOff != null -> dayOffTitle(data.unlock.dayOff)
                                !data.unlock.workDay -> "Day off"
                                data.unlock.workMet -> "Done today"
                                else -> "${formatMinutes(data.unlock.workLeftMillis)} left"
                            }
                            else -> data.todayMillis[a.id]?.takeIf { it >= 60_000 }?.let { "${formatMinutes(it)} today" } ?: ""
                        },
                        rate = a.earn.milliPerMinute,
                        earning = true,
                        icon = iconFor(a.style, a.name, isReward = false, work = a.work),
                        tint = tintFor(a.style, colors.earn),
                        enabled = !running,
                        onClick = { onEvent(DashboardEvent.AskStart(a.id)) },
                        lifted = dragging,
                        modifier = Modifier.tilePadding(i).longPressDraggableHandle(
                            onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragStopped = { onEvent(DashboardEvent.ReorderActivities(actOrder)) },
                        ),
                    )
                }
            }

            full {
                SectionHeader(
                    "Spend",
                    when {
                        !data.unlock.unlocked -> "Unlocks in ${formatMinutes(data.unlock.workLeftMillis + data.unlock.productiveLeftMillis)}"
                        else -> null
                    },
                )
            }
            itemsIndexed(rewards, key = { _, r -> REW + r.reward.id }) { i, r ->
                ReorderableItem(reorder, key = REW + r.reward.id) { dragging ->
                    Tile(
                        name = r.reward.name,
                        detail = rewardDetail(r, data),
                        rate = r.reward.cost.milliPerMinute,
                        earning = false,
                        icon = iconFor(r.reward.style, r.reward.name, isReward = true),
                        tint = tintFor(r.reward.style, colors.spend),
                        appPackage = r.reward.packages.sorted().firstOrNull()?.takeIf { r.reward.style.icon == null },
                        enabled = r.canStart || r.canBuy,
                        onClick = { onEvent(DashboardEvent.OpenBuy(r.reward.id)) },
                        badge = (r.creditMillis + r.grantMillis).takeIf { it > 0 }?.let { formatMinutes(it) },
                        lifted = dragging,
                        modifier = Modifier.tilePadding(i).longPressDraggableHandle(
                            onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragStopped = { onEvent(DashboardEvent.ReorderRewards(rewOrder)) },
                        ),
                    )
                }
            }
        }
        state.buying?.let { id -> data.rewards.firstOrNull { it.reward.id == id } }?.let { r ->
            BuyDialog(r, data, onEvent)
        }
        state.dayOff?.let { ui ->
            DayOffDialog(
                today = data.today,
                planned = data.daysOff,
                needsPassword = data.dayOffNeedsPassword,
                wrongPassword = ui.wrongPassword,
                onTake = { from, through, why, password -> onEvent(DashboardEvent.TakeDayOff(from, through, why, password)) },
                onCancel = { onEvent(DashboardEvent.CancelDayOff(it)) },
                onDismiss = { onEvent(DashboardEvent.DismissDayOff) },
            )
        }
        state.confirmStart?.let { id -> data.activities.firstOrNull { it.id == id } }?.let { a ->
            StartSheet(
                name = a.name,
                icon = iconFor(a.style, a.name, isReward = false, work = a.work),
                tint = tintFor(a.style, colors.earn),
                rate = a.earn.milliPerMinute,
                stops = data.active?.name,
                onStart = { onEvent(DashboardEvent.StartActivity(a.id)) },
                onDismiss = { onEvent(DashboardEvent.DismissStart) },
                onLogWork = if (a.work) ({ onEvent(DashboardEvent.OpenLogWork) }) else null,
            )
        }
        state.logWork?.let { ui ->
            LogWorkDialog(
                ui = ui,
                needsPassword = data.dayOffNeedsPassword,
                onAdd = { from, to, password -> onEvent(DashboardEvent.LogWork(from, to, password)) },
                onDismiss = { onEvent(DashboardEvent.DismissLogWork) },
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(if (scrolled) colors.background else Color.Transparent),
        )
        CoinSnackbar(state.snackbar, onShown = { onEvent(DashboardEvent.SnackbarShown) }, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

private fun rewardDetail(r: DashboardScreenState.RewardItem, data: DashboardScreenState.Data): String = when {
    // Why time that is there can't be used right now comes first.
    r.notInstalled -> "Not installed"
    data.blackoutEndsAt != null -> "Sleep until ${data.blackoutEndsAt.format(TIME)}"
    !r.canStart && !r.canBuy && data.focus.any { it.remainingMillis <= 0 } -> "Break limit reached"
    // A daily allowance that the unlock rules still hold back: the badge shows its minutes.
    r.grantMillis > 0 && !r.canStart && !data.unlock.unlocked && data.breakEndsAt == null -> "After unlock"
    !r.canStart && !r.canBuy && data.focus.isEmpty() && data.breakEndsAt == null && !data.unlock.unlocked -> "Locked"
    // The badge shows the minutes; keep this short so it fits the tile.
    r.creditMillis > 0 && r.grantMillis > 0 -> "Bought + daily"
    r.creditMillis > 0 -> "Bought"
    r.grantMillis > 0 -> "Daily allowance"
    r.canBuy -> "Tap to buy"
    else -> "Not enough points"
}

/** The small "start this activity?" card: the activity's own icon and colour, its rate chip. */
@Composable
private fun StartSheet(
    name: String,
    icon: ImageVector,
    tint: Color,
    rate: Int,
    stops: String?,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
    /** Work only: add work done earlier today without the timer (rule 23). */
    onLogWork: (() -> Unit)? = null,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(tint.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(32.dp)) }
                Text(name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
                if (rate > 0) RateChip(rate, earning = true, modifier = Modifier.padding(top = 8.dp))
                if (stops != null) {
                    Text(
                        "Stops $stops",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp).height(52.dp),
                ) { Text("Start timer", style = MaterialTheme.typography.titleMedium) }
                if (onLogWork != null) {
                    TextButton(onClick = onLogWork, modifier = Modifier.fillMaxWidth()) { Text("Forgot to start? Add earlier work") }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
            }
        }
    }
}

private const val ACT = "a:"
private const val REW = "r:"

/** Moves [from] to where [to] is. */
private fun List<String>.moved(from: String, to: String): List<String> {
    val i = indexOf(from); val j = indexOf(to)
    if (i < 0 || j < 0) return this
    return toMutableList().apply { add(j, removeAt(i)) }
}

/** Tiles sit in two columns; keep the screen margin on the outer side only. */
private fun Modifier.tilePadding(index: Int) =
    if (index % 2 == 0) padding(start = 16.dp) else padding(end = 16.dp)

/** A grid item that spans both columns. */
private fun LazyGridScope.full(content: @Composable LazyGridItemScope.() -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }, content = content)

@Composable
private fun SectionHeader(title: String, trailing: String?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title.uppercase(), style = MaterialTheme.typography.overline, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tile(
    name: String,
    detail: String,
    rate: Int,
    earning: Boolean,
    icon: ImageVector,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    /** Big time-left label, e.g. "25m", shown in place of the rate. */
    badge: String? = null,
    /** Show this installed app's own icon instead of [icon]. */
    appPackage: String? = null,
    /** Picked up by a long-press drag. */
    lifted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val appIcon = rememberAppIcon(appPackage)
    val lift by animateDpAsState(if (lifted) 10.dp else 0.dp, label = "lift")
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = lift,
        modifier = modifier.fillMaxWidth().scale(if (lifted) 1.04f else 1f).alpha(if (enabled || lifted) 1f else 0.5f),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                if (appIcon != null) AppIcon(appIcon) else IconBadge(icon, tint)
                Spacer(Modifier.weight(1f))
                // Time left takes the rate's place, so every tile keeps the same height.
                if (badge != null) {
                    Text(badge, style = MaterialTheme.typography.titleLarge, color = tint)
                } else {
                    RateChip(rate, earning)
                }
            }
            Column {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Hero(data: DashboardScreenState.Data, onEvent: (DashboardEvent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(colors.earn.copy(alpha = 0.12f))
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 20.dp),
    ) {
        Text(
            "Today".uppercase(),
            style = MaterialTheme.typography.overline,
            color = colors.earn,
        )
        // Coin centred on the digits, the same as on the Mac.
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatPoints(data.points).removeSuffix(" pts"),
                style = MaterialTheme.typography.displayLarge,
                color = colors.earn,
            )
            Coin(colors.earn, Modifier.padding(start = 10.dp).size(28.dp))
        }
        val sub = buildList {
            if (data.weeklyReset) add("Resets Monday")
            if (data.blackoutEndsAt != null) add("sleep until ${data.blackoutEndsAt.format(TIME)}")
        }.joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        data.active?.let { ActiveCard(it, onEvent) }
    }
}

@Composable
private fun ActiveCard(active: DashboardScreenState.ActiveSession, onEvent: (DashboardEvent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isReward = active.kind == SessionKind.REWARD
    val accent = if (isReward) colors.spend else colors.earn
    Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isReward) "${active.name} · spending" else "${active.name} · ",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (!isReward) CoinText("+${formatPoints(active.earnedPoints)}", style = MaterialTheme.typography.bodySmall, color = colors.earn)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (isReward && active.leftMillis != null) "${formatClock(active.leftMillis)} left" else formatClock(active.elapsedMillis),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (active.paused) {
                        Text(
                            "Paused",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                        )
                    }
                }
            }
            if (!isReward) {
                // Pause keeps the session: the clock freezes and carries on from there on Resume.
                FilledTonalIconButton(
                    onClick = { onEvent(if (active.paused) DashboardEvent.Resume else DashboardEvent.Pause) },
                    modifier = Modifier.padding(end = 8.dp).size(44.dp),
                ) {
                    Icon(
                        if (active.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (active.paused) "Resume" else "Pause",
                    )
                }
            }
            Button(
                onClick = { onEvent(DashboardEvent.Stop) },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = colors.surface),
                modifier = Modifier.height(44.dp),
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Stop", Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun UnlockCard(u: UnlockStatus, inFocus: Boolean, onDayOff: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val showWork = u.workDay
    val showProductive = u.productiveNeededMillis > 0
    if (!showWork && !showProductive) return
    AppCard(ScreenPadding) {
        Row(
            Modifier.padding(start = 16.dp, end = if (onDayOff != null) 4.dp else 16.dp, top = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showWork) {
                val done = u.workMet
                Ring(
                    label = "Work",
                    detail = when {
                        u.coveredByEarlierWork -> "Covered"
                        done -> "Done"
                        else -> "${formatMinutes(u.workLeftMillis)} left"
                    },
                    fraction = if (done) 1f else u.workMillis.toFloat() / u.workNeededMillis,
                    color = colors.earn,
                    modifier = Modifier.weight(1f),
                )
            }
            if (showProductive) {
                Ring(
                    label = "Productive",
                    detail = if (u.productiveMet) "Done" else "${formatMinutes(u.productiveLeftMillis)} left",
                    fraction = u.productiveMillis.toFloat() / u.productiveNeededMillis,
                    color = colors.earn,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onDayOff != null) {
                androidx.compose.material3.IconButton(onClick = onDayOff) {
                    Icon(dayOffIcon(null), contentDescription = "Day off", tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Ring(label: String, detail: String, fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val f = fraction.coerceIn(0f, 1f)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                val inset = stroke.width / 2
                val arcSize = Size(size.width - stroke.width, size.height - stroke.width)
                drawArc(track, 0f, 360f, false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
                if (f > 0f) drawArc(color, -90f, 360f * f, false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
            }
            if (f >= 1f) {
                Icon(Icons.Default.Check, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
            } else {
                Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
        }
        Column {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BuyDialog(r: DashboardScreenState.RewardItem, data: DashboardScreenState.Data, onEvent: (DashboardEvent) -> Unit) {
    val points = data.points
    val colors = MaterialTheme.colorScheme
    val max = (r.buyableMillis / 60_000).toInt()
    AlertDialog(
        onDismissRequest = { onEvent(DashboardEvent.DismissBuy) },
        icon = { IconBadge(iconForName(r.reward.name, isReward = true), colors.spend) },
        title = { Text("Buy ${r.reward.name} time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    Pill(formatPoints(points), colors.earn)
                    if (r.creditMillis + r.grantMillis > 0) Pill("${formatMinutes(r.creditMillis + r.grantMillis)} left", colors.spend)
                    if (data.breakLeftMillis != null && data.breakEndsAt != null) Pill("Break until ${data.breakEndsAt.format(TIME)}", colors.night)
                }
                if (max <= 0) Text("Can't buy now", style = MaterialTheme.typography.bodyMedium)
                // Nothing to watch for these (e.g. Reading), so they're started by hand.
                if (r.reward.isManual && r.canStart) {
                    OutlinedButton(
                        onClick = { onEvent(DashboardEvent.StartReward(r.reward.id)); onEvent(DashboardEvent.DismissBuy) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text("Start now · ${formatMinutes(r.spendableMillis)}") }
                }
                BuyPicker(
                    max, r.reward.cost.milliPerMinute, colors.spend, colors.onSecondary,
                    onBuy = { onEvent(DashboardEvent.Buy(r.reward.id, it)) },
                    usableMinutes = data.breakLeftMillis?.let { (it / 60_000).toInt() },
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { onEvent(DashboardEvent.DismissBuy) }) { Text("Cancel") } },
    )
}
