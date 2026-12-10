package app.timeeconomy.ui.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.PointRate
import app.timeeconomy.core.Reward
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.newId
import app.timeeconomy.formatMinutes
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import app.timeeconomy.data.SuggestionPrefsRepository
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.IconBadge
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.ProgressLine
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.spend
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.usage.AppUsage
import app.timeeconomy.usage.AppUsageEntry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SuggestionsScreenState(val data: Resource<Data> = Resource.loading()) {
    data class Data(
        val hasAccess: Boolean,
        /** Most-used apps (last 7 days) that no reward covers yet. */
        val suggestions: List<AppUsageEntry>,
        val rewards: List<Reward>,
        /** Apps you said never or later to, still among the most used. */
        val hidden: List<HiddenSuggestion>,
    )
}

data class HiddenSuggestion(val app: AppUsageEntry, val never: Boolean)

sealed class SuggestionsEvent {
    /** Re-read usage, e.g. after coming back from the permission screen. */
    data object Refresh : SuggestionsEvent()
    data class CreateReward(val app: AppUsageEntry) : SuggestionsEvent()
    data class AddToReward(val app: AppUsageEntry, val reward: Reward) : SuggestionsEvent()
    data class NeverSuggest(val app: AppUsageEntry) : SuggestionsEvent()
    data class AskLater(val app: AppUsageEntry) : SuggestionsEvent()
    data class ShowAgain(val app: AppUsageEntry) : SuggestionsEvent()
}

sealed class SuggestionsNavIntent {
    data object GoBack : SuggestionsNavIntent()
    data object OpenUsageAccess : SuggestionsNavIntent()
}

/** Usage read from the system: null until the first read finishes. */
private data class UsageRead(val hasAccess: Boolean, val apps: List<AppUsageEntry>)

@HiltViewModel
class SuggestionsViewModel @Inject constructor(
    private val usage: AppUsage,
    private val repo: ConfigRepository,
    private val hiding: SuggestionPrefsRepository,
) : ViewModel() {
    private val read = MutableStateFlow<UsageRead?>(null)

    val state: StateFlow<SuggestionsScreenState> = combine(read.filterNotNull(), repo.config, hiding.prefsFlow) { r, config, hidden ->
        val covered = config.rewards.flatMap { it.packages }.toSet()
        val now = System.currentTimeMillis()
        val candidates = r.apps.filter { it.packageName !in covered && it.foregroundMillis >= MIN_USE_MS }
        SuggestionsScreenState(
            Resource.success(
                SuggestionsScreenState.Data(
                    hasAccess = r.hasAccess,
                    suggestions = candidates.filter { !hidden.isHidden(it.packageName, now) }.take(15),
                    rewards = config.rewards.filter { !it.archived },
                    hidden = candidates.filter { hidden.isHidden(it.packageName, now) }
                        .map { HiddenSuggestion(it, it.packageName in hidden.never) },
                ),
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SuggestionsScreenState())

    fun onEvent(event: SuggestionsEvent) {
        when (event) {
            SuggestionsEvent.Refresh -> viewModelScope.launch {
                val access = usage.hasAccess()
                read.value = UsageRead(access, if (access) usage.topApps() else emptyList())
            }
            is SuggestionsEvent.CreateReward -> viewModelScope.launch {
                repo.save(Reward(newId(), event.app.label, packages = setOf(event.app.packageName), cost = PointRate(3000)))
            }
            is SuggestionsEvent.AddToReward -> viewModelScope.launch {
                repo.save(event.reward.copy(packages = event.reward.packages + event.app.packageName))
            }
            is SuggestionsEvent.NeverSuggest -> hiding.never(event.app.packageName)
            is SuggestionsEvent.AskLater -> hiding.snooze(event.app.packageName, System.currentTimeMillis() + SNOOZE_MS)
            is SuggestionsEvent.ShowAgain -> hiding.restore(event.app.packageName)
        }
    }

    private companion object {
        const val MIN_USE_MS = 5 * 60_000L
        const val SNOOZE_MS = 7 * 24 * 60 * 60_000L
    }
}

@Composable
fun SuggestionsScreen(viewModel: SuggestionsViewModel = hiltViewModel(), onNavigate: (SuggestionsNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onEvent(SuggestionsEvent.Refresh)
        onPauseOrDispose { }
    }
    SuggestionsScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun SuggestionsScreenContent(
    state: SuggestionsScreenState,
    onEvent: (SuggestionsEvent) -> Unit,
    onNavigate: (SuggestionsNavIntent) -> Unit,
) {
    Scaffold(topBar = { BackTopBar("Block suggestions") { onNavigate(SuggestionsNavIntent.GoBack) } }) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val colors = MaterialTheme.colorScheme
            if (!data.hasAccess) {
                Column(Modifier.padding(padding).padding(top = 8.dp)) {
                    AppCard(ScreenPadding) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Icons.Default.Insights, colors.night)
                            Text("Needs Usage access", style = MaterialTheme.typography.titleMedium)
                            Button(onClick = { onNavigate(SuggestionsNavIntent.OpenUsageAccess) }) { Text("Open Usage access") }
                        }
                    }
                }
                return@ScreenResourceNotNull
            }
            val max = data.suggestions.maxOfOrNull { it.foregroundMillis }?.coerceAtLeast(1) ?: 1
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (data.suggestions.isEmpty()) {
                    item {
                        AppCard(ScreenPadding) {
                            CardRow("Nothing to suggest", null, Icons.Default.Insights, colors.night)
                        }
                    }
                }
                items(data.suggestions, key = { it.packageName }) { app ->
                    AppCard(ScreenPadding) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ProgressLine(
                                app.label,
                                "${formatMinutes(app.foregroundMillis / 7)} a day",
                                app.foregroundMillis.toFloat() / max,
                                colors.spend,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onEvent(SuggestionsEvent.CreateReward(app)) }) { Text("Make reward") }
                                AddToRewardButton(data.rewards) { onEvent(SuggestionsEvent.AddToReward(app, it)) }
                                Spacer(Modifier.weight(1f))
                                NotNowButton(
                                    onLater = { onEvent(SuggestionsEvent.AskLater(app)) },
                                    onNever = { onEvent(SuggestionsEvent.NeverSuggest(app)) },
                                )
                            }
                        }
                    }
                }
                if (data.hidden.isNotEmpty()) {
                    item(key = "hidden") { HiddenCard(data.hidden) { onEvent(SuggestionsEvent.ShowAgain(it)) } }
                }
            }
        }
    }
}

/** "Not now" menu: ask again in a week, or never suggest this app. */
@Composable
private fun NotNowButton(onLater: () -> Unit, onNever: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Not now") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Ask again in a week") },
                leadingIcon = { Icon(Icons.Default.Snooze, null) },
                onClick = { open = false; onLater() },
            )
            DropdownMenuItem(
                text = { Text("Never suggest") },
                leadingIcon = { Icon(Icons.Default.Block, null) },
                onClick = { open = false; onNever() },
            )
        }
    }
}

/** Apps you hid, folded away; each can be shown again. */
@Composable
private fun HiddenCard(hidden: List<HiddenSuggestion>, onShowAgain: (AppUsageEntry) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    AppCard(ScreenPadding) {
        Column {
            CardRow(
                "Hidden (${hidden.size})",
                null,
                Icons.Default.VisibilityOff,
                colors.night,
                onClick = { expanded = !expanded },
            ) { Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) }
            if (expanded) {
                hidden.forEach { h ->
                    CardRow(
                        h.app.label,
                        if (h.never) "Never" else "Later",
                        appPackage = h.app.packageName,
                    ) { TextButton(onClick = { onShowAgain(h.app) }) { Text("Show again") } }
                }
            }
        }
    }
}

@Composable
private fun AddToRewardButton(rewards: List<Reward>, onPick: (Reward) -> Unit) {
    if (rewards.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("Add to…") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            rewards.forEach { r ->
                DropdownMenuItem(text = { Text(r.name) }, onClick = { open = false; onPick(r) })
            }
        }
    }
}
