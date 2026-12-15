package app.timeeconomy.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.EventDao
import app.timeeconomy.data.EventLog
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CoinText
import app.timeeconomy.ui.common.PageHeader
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.spend
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class StatsScreenState(val data: Resource<Data> = Resource.loading()) {
    data class Data(
        /** The last 14 days, oldest first. */
        val days: List<DayStats>,
        /** Time on each reward since Monday, most first. */
        val rewardsThisWeek: List<Pair<String, Long>>,
    ) {
        /** The last 7 of [days]. */
        val week: List<DayStats> get() = days.takeLast(7)
    }

    data class DayStats(
        val date: LocalDate,
        /** Milli-points. */
        val earned: Long = 0,
        val spent: Long = 0,
        val workMillis: Long = 0,
        val productiveMillis: Long = 0,
        val blocks: Int = 0,
    )
}

sealed class StatsEvent

sealed class StatsNavIntent

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatsViewModel @Inject constructor(
    economyRepository: EconomyRepository,
    eventDao: EventDao,
) : ViewModel() {

    private val live = economyRepository.live.filterNotNull()
        // Only finished sessions count here, so skip the every-second ticks.
        .distinctUntilChanged { a, b -> a.snapshot.settlements == b.snapshot.settlements && a.snapshot.today == b.snapshot.today }

    val state: StateFlow<StatsScreenState> = live.map { it.snapshot.today to it.economy.zone }.distinctUntilChanged()
        .flatMapLatest { (today, zone) ->
            val from = today.minusDays(13)
            combine(live, eventDao.since(from.atStartOfDay(zone).toInstant().toEpochMilli())) { l, events ->
                val config = l.economy.config
                val blocks = events.filter { it.type == EventLog.Type.BLOCKED }
                    .groupingBy { java.time.Instant.ofEpochMilli(it.atMillis).atZone(zone).toLocalDate() }.eachCount()
                val byDay = l.snapshot.settlements.filter { !it.day.isBefore(from) }.groupBy { it.day }
                val days = (0L..13L).map { from.plusDays(it) }.map { d ->
                    val list = byDay[d].orEmpty()
                    val activities = list.filter { it.session.kind == SessionKind.ACTIVITY || it.session.kind == SessionKind.LOGGED_WORK }
                    StatsScreenState.DayStats(
                        date = d,
                        earned = list.sumOf { it.earnedPoints },
                        spent = list.sumOf { it.spentPoints },
                        workMillis = activities.filter { config.activity(it.session.targetId)?.work == true }.sumOf { it.durationMillis },
                        productiveMillis = activities.filter {
                            config.activity(it.session.targetId)?.let { a -> a.productive && !a.work } == true
                        }.sumOf { it.durationMillis },
                        blocks = blocks[d] ?: 0,
                    )
                }
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val rewards = l.snapshot.settlements
                    .filter { it.session.kind == SessionKind.REWARD && !it.day.isBefore(monday) }
                    .groupBy { config.reward(it.session.targetId)?.name ?: "Deleted" }
                    .mapValues { (_, v) -> v.sumOf { it.durationMillis } }
                    .filter { it.value >= 60_000 }
                    .toList().sortedByDescending { it.second }
                StatsScreenState(Resource.success(StatsScreenState.Data(days, rewards)))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsScreenState())
}

@Composable
fun StatsScreen(viewModel: StatsViewModel = hiltViewModel(), onNavigate: (StatsNavIntent) -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    StatsScreenContent(state, onNavigate)
}

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

@Composable
fun StatsScreenContent(state: StatsScreenState, onNavigate: (StatsNavIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    ScreenResourceNotNull(state.data) { data ->
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { PageHeader("Stats") }
            item {
                SectionTitle("Points, last 14 days")
                val earned = data.days.sumOf { it.earned }
                val spent = data.days.sumOf { it.spent }
                ChartCard(
                    headline = "+${formatPoints(earned)}  ·  -${formatPoints(spent)}",
                    days = data.days,
                    series = listOf(
                        Series("Earned", colors.earn) { it.earned.toFloat() },
                        Series("Spent", colors.spend) { it.spent.toFloat() },
                    ),
                    describe = { d -> "+${formatPoints(d.earned)} earned · -${formatPoints(d.spent)} spent" },
                )
            }
            item {
                SectionTitle("Work and productive time, last 7 days")
                val week = data.week
                ChartCard(
                    headline = "${formatMinutes(week.sumOf { it.workMillis })} work  ·  ${formatMinutes(week.sumOf { it.productiveMillis })} productive",
                    days = week,
                    series = listOf(
                        Series("Work", colors.earn) { it.workMillis.toFloat() },
                        Series("Productive", colors.night) { it.productiveMillis.toFloat() },
                    ),
                    describe = { d -> "${formatMinutes(d.workMillis)} work · ${formatMinutes(d.productiveMillis)} productive" },
                )
            }
            item {
                SectionTitle("Time on rewards since Monday")
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (data.rewardsThisWeek.isEmpty()) {
                            Text("None yet", color = colors.onSurfaceVariant)
                        }
                        val most = data.rewardsThisWeek.maxOfOrNull { it.second } ?: 1L
                        data.rewardsThisWeek.forEach { (name, millis) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row {
                                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Text(formatMinutes(millis), style = MaterialTheme.typography.bodyMedium)
                                }
                                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.surfaceContainerHighest)) {
                                    Box(Modifier.fillMaxWidth(millis.toFloat() / most).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(colors.spend))
                                }
                            }
                        }
                    }
                }
            }
            item {
                SectionTitle("Blocks, last 14 days")
                ChartCard(
                    headline = data.days.sumOf { it.blocks }.let { n -> if (n == 1) "Blocked once" else "Blocked $n times" },
                    days = data.days,
                    series = listOf(Series("Blocks", colors.onSurfaceVariant) { it.blocks.toFloat() }),
                    describe = { d -> "${d.blocks} blocked" },
                )
            }
        }
    }
}

private class Series(val label: String, val color: Color, val value: (StatsScreenState.DayStats) -> Float)

/**
 * Bars per day from a shared zero baseline, thin with rounded tops; tap a day to read its numbers.
 * Text stays in text colours; the legend (for two series) names what each colour is.
 */
@Composable
private fun ChartCard(
    headline: String,
    days: List<StatsScreenState.DayStats>,
    series: List<Series>,
    describe: (StatsScreenState.DayStats) -> String,
) {
    val colors = MaterialTheme.colorScheme
    var selected by remember(days.size) { mutableStateOf<LocalDate?>(null) }
    val max = days.maxOf { d -> series.maxOf { it.value(d) } }.coerceAtLeast(1f)
    AppCard(ScreenPadding) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val picked = days.firstOrNull { it.date == selected }
            CoinText(
                picked?.let { "${it.date.format(DAY)}: ${describe(it)}" } ?: headline,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            if (series.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    series.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(s.color))
                            Text(s.label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(120.dp), verticalAlignment = Alignment.Bottom) {
                days.forEach { d ->
                    val dim = selected != null && selected != d.date
                    Row(
                        Modifier.weight(1f).fillMaxHeight()
                            .clickable { selected = if (selected == d.date) null else d.date }
                            .semantics { contentDescription = "${d.date.format(DAY)}: ${describe(d)}" },
                        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        series.forEach { s ->
                            val v = s.value(d)
                            Box(
                                Modifier.width(if (series.size > 1) 5.dp else 8.dp)
                                    .fillMaxHeight((v / max).coerceAtLeast(if (v > 0) 0.02f else 0f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(s.color.copy(alpha = if (dim) 0.35f else 1f)),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth()) {
                days.forEachIndexed { i, d ->
                    // Every day for a week; every other day (and today) for two weeks.
                    val show = days.size <= 7 || i % 2 == (days.size - 1) % 2
                    Text(
                        if (!show) "" else if (days.size <= 7) d.date.dayOfWeek.name.take(1) else d.date.dayOfMonth.toString(),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(0.dp))
        }
    }
}
