package app.timeeconomy.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.DailyGrant
import app.timeeconomy.core.Reward
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.newId
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.Today
import app.timeeconomy.ui.common.AddFab
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.Pill
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.spend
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

data class GrantsForm(
    val id: String? = null,
    val name: String = "",
    val minutes: String = "30",
    val rewardIds: Set<String> = emptySet(),
)

data class GrantsScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: GrantsForm? = null,
) {
    data class Data(val grants: List<DailyGrant>, val rewards: List<Reward>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val minutesError: String?
        get() = form?.let { val m = it.minutes.toIntOrNull(); if (m == null || m <= 0 || m > 1440) "Enter 1–1440 minutes" else null }
    val rewardsError: String? get() = form?.let { if (it.rewardIds.isEmpty()) "Pick at least one reward" else null }
    val isFormValid: Boolean get() = form != null && nameError == null && minutesError == null && rewardsError == null
}

sealed class GrantsEvent {
    data object Add : GrantsEvent()
    data class Edit(val grant: DailyGrant) : GrantsEvent()
    data class FormChanged(val form: GrantsForm) : GrantsEvent()
    data object Save : GrantsEvent()
    data object Delete : GrantsEvent()
    data object Dismiss : GrantsEvent()
}

sealed class GrantsNavIntent {
    data object GoBack : GrantsNavIntent()
}

@HiltViewModel
class GrantsViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<GrantsForm?>(null)

    val state: StateFlow<GrantsScreenState> = combine(repo.config, form) { config, f ->
        GrantsScreenState(
            Resource.success(GrantsScreenState.Data(config.grants, config.rewards.filter { !it.archived })),
            f,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GrantsScreenState())

    fun onEvent(event: GrantsEvent) {
        when (event) {
            GrantsEvent.Add -> form.value = GrantsForm()
            is GrantsEvent.Edit -> form.value = event.grant.let {
                GrantsForm(it.id, it.name, it.minutesPerDay.toString(), it.rewardIds)
            }
            is GrantsEvent.FormChanged -> form.value = event.form
            GrantsEvent.Dismiss -> form.value = null
            GrantsEvent.Delete -> {
                val id = form.value?.id ?: return
                viewModelScope.launch { repo.deleteGrant(id); form.value = null }
            }
            GrantsEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(DailyGrant(f.id ?: newId(), f.name.trim(), f.minutes.toInt(), f.rewardIds))
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun GrantsScreen(viewModel: GrantsViewModel = hiltViewModel(), onNavigate: (GrantsNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    GrantsScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun GrantsScreenContent(
    state: GrantsScreenState,
    onEvent: (GrantsEvent) -> Unit,
    onNavigate: (GrantsNavIntent) -> Unit,
) {
    Scaffold(
        topBar = { BackTopBar("Daily allowances") { onNavigate(GrantsNavIntent.GoBack) } },
        floatingActionButton = {
            AddFab("Add allowance") { onEvent(GrantsEvent.Add) }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val names = data.rewards.associate { it.id to it.name }
            val colors = MaterialTheme.colorScheme
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                if (data.grants.isNotEmpty()) item {
                    AppCard(ScreenPadding) {
                        data.grants.forEachIndexed { i, g ->
                            if (i > 0) RowDivider()
                            CardRow(
                                title = g.name,
                                subtitle = "For " + g.rewardIds.mapNotNull { names[it] }.joinToString(),
                                icon = Icons.Default.Today,
                                tint = colors.spend,
                                onClick = { onEvent(GrantsEvent.Edit(g)) },
                            ) { Pill("${g.minutesPerDay} min/day", colors.spend) }
                        }
                    }
                }
            }
            state.form?.let { GrantDialog(state, it, data.rewards, onEvent) }
        }
    }
}

@Composable
private fun GrantDialog(state: GrantsScreenState, form: GrantsForm, rewards: List<Reward>, onEvent: (GrantsEvent) -> Unit) {
    val change = { f: GrantsForm -> onEvent(GrantsEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(GrantsEvent.Dismiss) },
        title = { Text(if (form.id == null) "New daily allowance" else "Edit daily allowance") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.minutes, onValueChange = { change(form.copy(minutes = it)) },
                    label = { Text("Minutes per day") }, isError = state.minutesError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text("Rewards that can use it")
                rewards.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            change(form.copy(rewardIds = form.rewardIds.toggle(r.id)))
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = r.id in form.rewardIds, onCheckedChange = { change(form.copy(rewardIds = form.rewardIds.toggle(r.id))) })
                        Text(r.name)
                    }
                }
                state.rewardsError?.let { Text(it) }
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(GrantsEvent.Save) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (form.id != null) TextButton(onClick = { onEvent(GrantsEvent.Delete) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { onEvent(GrantsEvent.Dismiss) }) { Text("Cancel") }
            }
        },
    )
}

internal fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item
