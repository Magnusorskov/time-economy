package app.timeeconomy.ui.manage

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.PointRate
import app.timeeconomy.core.Reward
import app.timeeconomy.formatRate
import app.timeeconomy.parseRate
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import app.timeeconomy.core.RewardMatcher
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.newId
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.foundation.layout.PaddingValues
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.ui.common.AddFab
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.RateChip
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.spend
import app.timeeconomy.ui.common.iconForName
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RewardsForm(
    val id: String? = null,
    val name: String = "",
    /** One package name per line or comma separated. */
    val packages: String = "",
    /** Browsing only: blocked websites, one per line or comma separated. Pasted links are fine. */
    val domains: String = "",
    val hardBlock: Boolean = true,
    val archived: Boolean = false,
    /** Points per minute, e.g. "3". */
    val cost: String = "1",
) {
    val isBrowsing: Boolean get() = id == BROWSING_REWARD_ID
}

private fun String.toEntries(): Set<String> =
    split(',', '\n', ' ').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

data class RewardsScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: RewardsForm? = null,
) {
    data class Data(val rewards: List<Reward>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val domainError: String?
        get() = form?.domains?.toEntries()?.firstOrNull { RewardMatcher.hostOf(it)?.contains('.') != true }
            ?.let { "\"$it\" isn't a website like youtube.com" }
    val costError: String? get() = form?.let { if (parseRate(it.cost) == null) "Enter a number, e.g. 3" else null }
    val isFormValid: Boolean get() = form != null && nameError == null && domainError == null && costError == null
}

sealed class RewardsEvent {
    data object Add : RewardsEvent()
    data class Edit(val reward: Reward) : RewardsEvent()
    data class FormChanged(val form: RewardsForm) : RewardsEvent()
    data object Save : RewardsEvent()
    data object Dismiss : RewardsEvent()
}

sealed class RewardsNavIntent {
    data object GoBack : RewardsNavIntent()
}

@HiltViewModel
class RewardsViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<RewardsForm?>(null)

    val state: StateFlow<RewardsScreenState> = combine(repo.config, form) { config, f ->
        RewardsScreenState(Resource.success(RewardsScreenState.Data(config.rewards.sortedBy { it.archived })), f)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RewardsScreenState())

    fun onEvent(event: RewardsEvent) {
        when (event) {
            RewardsEvent.Add -> form.value = RewardsForm()
            is RewardsEvent.Edit -> form.value = event.reward.let {
                RewardsForm(it.id, it.name, it.packages.joinToString("\n"), it.domains.joinToString("\n"), it.hardBlock, it.archived, formatRate(it.cost.milliPerMinute))
            }
            is RewardsEvent.FormChanged -> form.value = event.form
            RewardsEvent.Dismiss -> form.value = null
            RewardsEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(
                        Reward(
                            id = f.id ?: newId(),
                            name = f.name.trim(),
                            packages = f.packages.toEntries(),
                            domains = if (f.isBrowsing) f.domains.toEntries().mapNotNull { RewardMatcher.hostOf(it) }.toSet() else emptySet(),
                            // Browsing has no apps: "hard block" just means its sites are blocked.
                            hardBlock = f.hardBlock || f.isBrowsing,
                            archived = f.archived,
                            cost = PointRate(parseRate(f.cost)!!),
                        ),
                    )
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun RewardsScreen(viewModel: RewardsViewModel = hiltViewModel(), onNavigate: (RewardsNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RewardsScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun RewardsScreenContent(
    state: RewardsScreenState,
    onEvent: (RewardsEvent) -> Unit,
    onNavigate: (RewardsNavIntent) -> Unit,
) {
    Scaffold(
        topBar = { BackTopBar("Rewards") { onNavigate(RewardsNavIntent.GoBack) } },
        floatingActionButton = {
            AddFab("Add reward") { onEvent(RewardsEvent.Add) }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val colors = MaterialTheme.colorScheme
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                item {
                    AppCard(ScreenPadding) {
                        data.rewards.forEachIndexed { i, r ->
                            if (i > 0) RowDivider()
                            val detail = buildList {
                                if (r.id == BROWSING_REWARD_ID) {
                                    add(if (r.domains.isEmpty()) "No sites blocked yet" else r.domains.sorted().joinToString())
                                } else {
                                    if (r.packages.isNotEmpty()) add(if (r.packages.size == 1) "1 app" else "${r.packages.size} apps")
                                    if (!r.hardBlock) add("not blocked")
                                }
                            }.joinToString(" · ").ifEmpty { "nothing blocked yet" }.let { if (r.id == BROWSING_REWARD_ID) it else it.replaceFirstChar { c -> c.uppercase() } }
                            CardRow(
                                title = if (r.archived) "${r.name} (archived)" else r.name,
                                subtitle = detail,
                                icon = iconForName(r.name, isReward = true),
                                tint = colors.spend,
                                enabled = !r.archived,
                                onClick = { onEvent(RewardsEvent.Edit(r)) },
                            ) { RateChip(r.cost.milliPerMinute, earning = false) }
                        }
                    }
                }
            }
        }
    }
    state.form?.let { RewardDialog(state, it, onEvent) }
}

@Composable
private fun RewardDialog(state: RewardsScreenState, form: RewardsForm, onEvent: (RewardsEvent) -> Unit) {
    val change = { f: RewardsForm -> onEvent(RewardsEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(RewardsEvent.Dismiss) },
        title = { Text(if (form.id == null) "New reward" else "Edit reward") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.cost, onValueChange = { change(form.copy(cost = it)) },
                    label = { Text("Costs points per minute") }, isError = state.costError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { state.costError?.let { Text(it) } },
                )
                if (form.isBrowsing) {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = form.domains, onValueChange = { change(form.copy(domains = it)) },
                        label = { Text("Blocked websites") }, minLines = 3, isError = state.domainError != null,
                        placeholder = { Text("youtube.com") },
                        supportingText = { Text(state.domainError ?: "Browsing time unlocks all of them") },
                    )
                } else {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = form.packages, onValueChange = { change(form.copy(packages = it)) },
                        label = { Text("Apps") }, minLines = 2,
                        placeholder = { Text("com.google.android.youtube") },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hard block", Modifier.weight(1f))
                        Switch(checked = form.hardBlock, onCheckedChange = { change(form.copy(hardBlock = it)) })
                    }
                }
                if (form.id != null && !form.isBrowsing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Archived", Modifier.weight(1f))
                        Switch(checked = form.archived, onCheckedChange = { change(form.copy(archived = it)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(RewardsEvent.Save) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onEvent(RewardsEvent.Dismiss) }) { Text("Cancel") } },
    )
}
