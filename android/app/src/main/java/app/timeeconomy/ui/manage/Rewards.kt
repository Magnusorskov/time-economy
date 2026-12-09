package app.timeeconomy.ui.manage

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
    /** One domain per line or comma separated. */
    val domains: String = "",
    val hardBlock: Boolean = true,
    val archived: Boolean = false,
    /** Points per minute, e.g. "3". */
    val cost: String = "1",
)

private fun String.toEntries(): Set<String> =
    split(',', '\n', ' ').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

data class RewardsScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: RewardsForm? = null,
) {
    data class Data(val rewards: List<Reward>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val domainError: String?
        get() = form?.domains?.toEntries()?.firstOrNull { RewardMatcher.hostOf(it) != it.removePrefix("www.") }
            ?.let { "\"$it\" isn't a plain domain like youtube.com" }
    val costError: String? get() = form?.let { if (parseRate(it.cost) == null) "Enter points per minute, e.g. 3" else null }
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
                            domains = f.domains.toEntries().map { it.removePrefix("www.") }.toSet(),
                            hardBlock = f.hardBlock,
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
            FloatingActionButton(onClick = { onEvent(RewardsEvent.Add) }) { Icon(Icons.Default.Add, "Add reward") }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(data.rewards, key = { it.id }) { r ->
                    val detail = buildList {
                        add("${formatRate(r.cost.milliPerMinute)} pt/min")
                        if (r.packages.isNotEmpty()) add("${r.packages.size} app(s)")
                        if (r.domains.isNotEmpty()) add(r.domains.joinToString())
                        add(if (r.hardBlock) "blocked when out of time" else "not blocked")
                    }.joinToString(" · ")
                    ListItem(
                        modifier = Modifier.clickable { onEvent(RewardsEvent.Edit(r)) },
                        headlineContent = { Text(if (r.archived) "${r.name} (archived)" else r.name) },
                        supportingContent = { Text(detail) },
                    )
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
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                OutlinedTextField(
                    value = form.cost, onValueChange = { change(form.copy(cost = it)) },
                    label = { Text("Costs points per minute") }, isError = state.costError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text(state.costError ?: "Daily grant minutes are used first, for free") },
                )
                OutlinedTextField(
                    value = form.packages, onValueChange = { change(form.copy(packages = it)) },
                    label = { Text("Android apps (package names)") }, minLines = 2,
                    supportingText = { Text("e.g. com.google.android.youtube") },
                )
                OutlinedTextField(
                    value = form.domains, onValueChange = { change(form.copy(domains = it)) },
                    label = { Text("Websites") }, minLines = 2, isError = state.domainError != null,
                    supportingText = { Text(state.domainError ?: "e.g. youtube.com (subdomains are included)") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Block when out of time or at bedtime", Modifier.weight(1f))
                    Switch(checked = form.hardBlock, onCheckedChange = { change(form.copy(hardBlock = it)) })
                }
                if (form.id != null) {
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
