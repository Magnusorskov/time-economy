package app.timeeconomy.ui.history

import app.timeeconomy.ui.common.CoinText
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import app.timeeconomy.data.SessionRepository
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Coffee
import app.timeeconomy.ui.common.night
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.PageHeader
import app.timeeconomy.ui.common.Pill
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.iconForName
import app.timeeconomy.ui.common.spend
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.SessionKind
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import app.timeeconomy.core.StopReason
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class HistoryScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Session whose "delete?" popup is open. */
    val confirmDelete: Entry? = null,
    val filter: HistoryFilter = HistoryFilter.ALL,
    /** Deleted a moment ago: hidden, and really deleted once its Undo snackbar closes. */
    val undoDelete: Entry? = null,
) {
    data class Data(val days: List<Day>)

    /** Days with only the rows the filter keeps, and their totals worked out from those rows. */
    val shownDays: List<Day>
        get() = data.data?.days.orEmpty().mapNotNull { day ->
            val kept = day.entries.filter { filter.keeps(it) && it.id != undoDelete?.id }
            if (kept.isEmpty()) return@mapNotNull null
            day.copy(
                earnedPoints = kept.filter { it.isEarning }.sumOf { it.amountPoints },
                spentPoints = kept.filter { !it.isEarning }.sumOf { it.amountPoints },
                entries = kept,
            )
        }

    data class Day(val date: LocalDate, val earnedPoints: Long, val spentPoints: Long, val entries: List<Entry>)

    data class Entry(
        val id: String,
        val name: String,
        val kind: SessionKind,
        val start: LocalTime,
        val end: LocalTime,
        val durationMillis: Long,
        /** Milli-points earned (activity) or spent (reward, purchase). */
        val amountPoints: Long,
        val note: String?,
        /** Time bought, for purchases. */
        val purchasedMillis: Long = 0,
    ) {
        val isRefund: Boolean get() = kind == SessionKind.PURCHASE && purchasedMillis < 0
        /** Points came in: earning, or unused bought time refunded at sleep. */
        val isEarning: Boolean get() = kind == SessionKind.ACTIVITY || kind == SessionKind.LOGGED_WORK || kind == SessionKind.BONUS || isRefund
    }
}

enum class HistoryFilter(val label: String) {
    ALL("All"), EARNED("Earned"), BOUGHT("Bought"), USED("Used");

    fun keeps(e: HistoryScreenState.Entry): Boolean = when (this) {
        ALL -> true
        EARNED -> e.isEarning
        BOUGHT -> e.kind == SessionKind.PURCHASE
        USED -> e.kind == SessionKind.REWARD
    }
}

sealed class HistoryNavIntent

sealed class HistoryEvent {
    data class AskDelete(val entry: HistoryScreenState.Entry) : HistoryEvent()
    data object ConfirmDelete : HistoryEvent()
    data object Dismiss : HistoryEvent()
    data class Filter(val filter: HistoryFilter) : HistoryEvent()
    data object Undo : HistoryEvent()
    /** The Undo snackbar closed without Undo: delete for real. */
    data object UndoExpired : HistoryEvent()
}

@HiltViewModel
class HistoryViewModel @Inject constructor(
    economyRepository: EconomyRepository,
    private val sessions: SessionRepository,
    private val appScope: kotlinx.coroutines.CoroutineScope,
) : ViewModel() {
    private val confirmDelete = MutableStateFlow<HistoryScreenState.Entry?>(null)
    private val undoDelete = MutableStateFlow<HistoryScreenState.Entry?>(null)

    /** Deletes the session waiting on Undo; runs in the app's scope so leaving History still deletes it. */
    private fun commitDelete() {
        val entry = undoDelete.value ?: return
        undoDelete.value = null
        appScope.launch { sessions.delete(entry.id) }
    }

    override fun onCleared() = commitDelete()
    // Kept while the app runs, so coming back to History shows the same filter.
    private val filter get() = rememberedFilter

    private companion object {
        val rememberedFilter = MutableStateFlow(HistoryFilter.ALL)
    }

    fun onEvent(event: HistoryEvent) {
        when (event) {
            is HistoryEvent.AskDelete -> confirmDelete.value = event.entry
            is HistoryEvent.Filter -> filter.value = event.filter
            HistoryEvent.Dismiss -> confirmDelete.value = null
            HistoryEvent.ConfirmDelete -> {
                val entry = confirmDelete.value ?: return
                confirmDelete.value = null
                commitDelete()
                undoDelete.value = entry
            }
            HistoryEvent.Undo -> undoDelete.value = null
            HistoryEvent.UndoExpired -> commitDelete()
        }
    }

    private val days = economyRepository.live.filterNotNull()
        // Recompute only when a session finishes, not on every tick.
        .distinctUntilChanged { a, b -> a.snapshot.settlements == b.snapshot.settlements && a.snapshot.breaks == b.snapshot.breaks && a.economy.config == b.economy.config }
        .map { live ->
            val e = live.economy
            val zone = e.zone
            val settlements = live.snapshot.settlements
                // A purchase that got 0 minutes (its points were taken away, e.g. by deleting the
                // session that earned them) never happened as far as the user is concerned.
                .filterNot { it.session.kind == SessionKind.PURCHASE && it.purchasedMillis == 0L }
                // A glance at a reward app (under a minute, no points) is noise.
                .filterNot { it.session.kind == SessionKind.REWARD && it.durationMillis < 60_000 && it.spentPoints == 0L }
                .groupBy { it.day }
            val breaks = live.snapshot.breaks.filter { !it.start.isAfter(live.snapshot.now) }.groupBy { it.start.atZone(zone).toLocalDate() }
            val days = (settlements.keys + breaks.keys).toSortedSet(reverseOrder())
                .map { day ->
                    val list = settlements[day].orEmpty()
                    val breakEntries = breaks[day].orEmpty().map { b ->
                        HistoryScreenState.Entry(
                            id = "break-${b.start}",
                            name = "Break",
                            kind = SessionKind.BREAK,
                            start = b.start.atZone(zone).toLocalTime(),
                            end = b.end.atZone(zone).toLocalTime(),
                            durationMillis = java.time.Duration.between(b.start, b.end).toMillis(),
                            amountPoints = 0,
                            note = null,
                        )
                    }
                    HistoryScreenState.Day(
                        date = day,
                        earnedPoints = list.sumOf { it.earnedPoints },
                        spentPoints = list.sumOf { it.spentPoints },
                        entries = (breakEntries + list.map { s ->
                            val isActivity = s.session.kind == SessionKind.ACTIVITY || s.session.kind == SessionKind.LOGGED_WORK
                            val isBonus = s.session.kind == SessionKind.BONUS
                            HistoryScreenState.Entry(
                                id = s.session.id,
                                name = (if (isBonus) "Test points" else if (isActivity) e.config.activity(s.session.targetId)?.name else e.config.reward(s.session.targetId)?.name)
                                    ?: "Deleted",
                                kind = s.session.kind,
                                start = s.session.start.atZone(zone).toLocalTime(),
                                end = s.effectiveEnd.atZone(zone).toLocalTime(),
                                durationMillis = s.durationMillis,
                                amountPoints = if (isActivity || isBonus || s.purchasedMillis < 0) s.earnedPoints else s.spentPoints,
                                purchasedMillis = s.purchasedMillis,
                                note = if (s.session.kind == SessionKind.LOGGED_WORK) "added afterwards" else when (s.stopReason) {
                                    StopReason.BALANCE_EXHAUSTED -> "stopped: out of time"
                                    StopReason.FOCUS_CAP_REACHED -> "stopped: focus cap"
                                    StopReason.BLACKOUT -> "stopped: sleep"
                                    StopReason.LOCKED -> "stopped: work break ended"
                                    null -> null
                                },
                            )
                        }).sortedByDescending { it.start },
                    )
                }
            HistoryScreenState.Data(days)
        }

    val state: StateFlow<HistoryScreenState> = combine(days, confirmDelete, filter, undoDelete) { d, c, f, u ->
        HistoryScreenState(Resource.success(d), c, f, u)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryScreenState())
}

@Composable
fun HistoryScreen(viewModel: HistoryViewModel = hiltViewModel(), onNavigate: (HistoryNavIntent) -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HistoryScreenContent(state, viewModel::onEvent, onNavigate)
}

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.ENGLISH)
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun HistoryScreenContent(state: HistoryScreenState, onEvent: (HistoryEvent) -> Unit, onNavigate: (HistoryNavIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box {
        ScreenResourceNotNull(state.data) { data ->
            LazyColumn(
                Modifier.fillMaxSize().statusBarsPadding(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { PageHeader("History") }
                item {
                    Row(ScreenPadding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HistoryFilter.entries.forEach { f ->
                            FilterChip(
                                selected = state.filter == f,
                                onClick = { onEvent(HistoryEvent.Filter(f)) },
                                label = { Text(f.label) },
                                // Earning filters in the earn colour, spending ones in the spend colour.
                                colors = (if (f == HistoryFilter.ALL || f == HistoryFilter.EARNED) colors.earn else colors.spend).let { c ->
                                    FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = c.copy(alpha = 0.16f),
                                        selectedLabelColor = c,
                                    )
                                },
                            )
                        }
                    }
                }
                if (state.shownDays.isEmpty()) {
                    item {
                        AppCard(ScreenPadding) {
                            CardRow("No sessions yet", null, Icons.Default.History, colors.onSurfaceVariant)
                        }
                    }
                }
                state.shownDays.forEach { day ->
                    item(key = day.date.toString()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(day.date.format(DAY), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (day.earnedPoints > 0) Pill("+${formatPoints(day.earnedPoints)}", colors.earn)
                            if (day.spentPoints > 0) Pill("-${formatPoints(day.spentPoints)}", colors.spend)
                        }
                    }
                    item(key = day.date.toString() + "-list") {
                        AppCard(ScreenPadding) {
                            day.entries.forEachIndexed { i, entry ->
                                if (i > 0) RowDivider()
                                val isActivity = entry.kind == SessionKind.ACTIVITY || entry.kind == SessionKind.LOGGED_WORK
                                val isPurchase = entry.kind == SessionKind.PURCHASE
                                // Unused bought time handed back when sleep started.
                                val isRefund = isPurchase && entry.purchasedMillis < 0
                                val isBonus = entry.kind == SessionKind.BONUS
                                val isBreak = entry.kind == SessionKind.BREAK
                                val tint = if (isBreak) colors.night else if (isActivity || isRefund || isBonus) colors.earn else colors.spend
                                CardRow(
                                    title = when {
                                        isRefund -> "Refund ${entry.name}"
                                        isPurchase -> "Bought ${entry.name}"
                                        else -> entry.name
                                    },
                                    subtitle = if (isRefund) {
                                        "${entry.start.format(TIME)} · ${formatMinutes(-entry.purchasedMillis)} unused at sleep"
                                    } else if (isBonus) {
                                        "${entry.start.format(TIME)} · developer tool"
                                    } else if (isPurchase) {
                                        "${entry.start.format(TIME)} · ${formatMinutes(entry.purchasedMillis)}"
                                    } else {
                                        listOfNotNull(
                                            "${entry.start.format(TIME)}–${entry.end.format(TIME)} · ${formatMinutes(entry.durationMillis)}",
                                            entry.note,
                                        ).joinToString(" · ")
                                    },
                                    icon = if (isBreak) Icons.Default.Coffee else if (isPurchase) Icons.Default.ShoppingBag else iconForName(entry.name, isReward = !isActivity),
                                    tint = tint,
                                    // Only earning (activities and test points) can be deleted: deleting spending would hand the points back.
                                    onClick = if (isActivity || isBonus) ({ onEvent(HistoryEvent.AskDelete(entry)) }) else null,
                                ) {
                                    // Using bought time costs no points, so show the time used instead.
                                    val amount = when {
                                        isBreak -> formatMinutes(entry.durationMillis)
                                        entry.amountPoints == 0L && !isPurchase && !isActivity -> formatMinutes(entry.durationMillis)
                                        entry.amountPoints == 0L -> "0"
                                        isActivity || isRefund || isBonus -> "+" + formatPoints(entry.amountPoints)
                                        else -> "-" + formatPoints(entry.amountPoints)
                                    }
                                    CoinText(amount, style = MaterialTheme.typography.titleMedium, color = tint)
                                }
                            }
                        }
                    }
                }
            }
        }
        app.timeeconomy.ui.common.CoinSnackbar(
            state.undoDelete?.let { "Deleted ${it.name}" },
            onShown = {},
            modifier = Modifier.align(Alignment.BottomCenter),
            actionLabel = "Undo",
            onAction = { onEvent(HistoryEvent.Undo) },
            onDismissed = { onEvent(HistoryEvent.UndoExpired) },
            key = state.undoDelete?.id,
        )
    }
    state.confirmDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { onEvent(HistoryEvent.Dismiss) },
            title = { Text("Delete this session?") },
            text = { Text("${entry.name} · ${entry.start.format(TIME)}") },
            confirmButton = { TextButton(onClick = { onEvent(HistoryEvent.ConfirmDelete) }) { Text("Delete", color = colors.error) } },
            dismissButton = { TextButton(onClick = { onEvent(HistoryEvent.Dismiss) }) { Text("Cancel") } },
        )
    }
}
