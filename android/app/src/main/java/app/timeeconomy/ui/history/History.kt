package app.timeeconomy.ui.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.SessionKind
import app.timeeconomy.core.StopReason
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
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

data class HistoryScreenState(val data: Resource<Data> = Resource.loading()) {
    data class Data(val days: List<Day>)

    data class Day(val date: LocalDate, val earnedPoints: Long, val spentPoints: Long, val entries: List<Entry>)

    data class Entry(
        val id: String,
        val name: String,
        val kind: SessionKind,
        val start: LocalTime,
        val end: LocalTime,
        val durationMillis: Long,
        /** Milli-points earned (activity) or spent (reward). */
        val amountPoints: Long,
        val note: String?,
    )
}

sealed class HistoryNavIntent

@HiltViewModel
class HistoryViewModel @Inject constructor(economyRepository: EconomyRepository) : ViewModel() {

    val state: StateFlow<HistoryScreenState> = economyRepository.live.filterNotNull()
        // Recompute only when a session finishes, not on every tick.
        .distinctUntilChanged { a, b -> a.snapshot.settlements == b.snapshot.settlements && a.economy.config == b.economy.config }
        .map { live ->
            val e = live.economy
            val zone = e.zone
            val days = live.snapshot.settlements
                .groupBy { it.day }
                .toSortedMap(reverseOrder())
                .map { (day, list) ->
                    HistoryScreenState.Day(
                        date = day,
                        earnedPoints = list.sumOf { it.earnedPoints },
                        spentPoints = list.sumOf { it.spentPoints },
                        entries = list.sortedByDescending { it.session.start }.map { s ->
                            val isActivity = s.session.kind == SessionKind.ACTIVITY
                            HistoryScreenState.Entry(
                                id = s.session.id,
                                name = (if (isActivity) e.config.activity(s.session.targetId)?.name else e.config.reward(s.session.targetId)?.name)
                                    ?: "Deleted",
                                kind = s.session.kind,
                                start = s.session.start.atZone(zone).toLocalTime(),
                                end = s.effectiveEnd.atZone(zone).toLocalTime(),
                                durationMillis = s.durationMillis,
                                amountPoints = if (isActivity) s.earnedPoints else s.spentPoints,
                                note = when (s.stopReason) {
                                    StopReason.BALANCE_EXHAUSTED -> "stopped: out of time"
                                    StopReason.FOCUS_CAP_REACHED -> "stopped: focus cap"
                                    StopReason.BLACKOUT -> "stopped: bedtime"
                                    StopReason.LOCKED -> "stopped: work break ended"
                                    null -> null
                                },
                            )
                        },
                    )
                }
            HistoryScreenState(Resource.success(HistoryScreenState.Data(days)))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryScreenState())
}

@Composable
fun HistoryScreen(viewModel: HistoryViewModel = hiltViewModel(), onNavigate: (HistoryNavIntent) -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HistoryScreenContent(state, onNavigate)
}

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreenContent(state: HistoryScreenState, onNavigate: (HistoryNavIntent) -> Unit) {
    Column {
        TopAppBar(title = { Text("History") })
        ScreenResourceNotNull(state.data) { data ->
            if (data.days.isEmpty()) {
                Text("No finished sessions yet.", Modifier.fillMaxSize())
                return@ScreenResourceNotNull
            }
            LazyColumn(Modifier.fillMaxSize()) {
                data.days.forEach { day ->
                    item(key = day.date.toString()) {
                        SectionTitle("${day.date.format(DAY)} · +${formatPoints(day.earnedPoints)} / -${formatPoints(day.spentPoints)}")
                    }
                    items(day.entries, key = { it.id }) { entry ->
                        val sign = if (entry.kind == SessionKind.ACTIVITY) "+" else "-"
                        ListItem(
                            headlineContent = { Text(entry.name) },
                            supportingContent = {
                                Text(
                                    listOfNotNull(
                                        "${entry.start.format(TIME)}–${entry.end.format(TIME)} (${formatMinutes(entry.durationMillis)})",
                                        entry.note,
                                    ).joinToString(" · "),
                                )
                            },
                            trailingContent = {
                                Text("$sign${formatPoints(entry.amountPoints)}", style = MaterialTheme.typography.titleMedium)
                            },
                        )
                    }
                }
            }
        }
    }
}
