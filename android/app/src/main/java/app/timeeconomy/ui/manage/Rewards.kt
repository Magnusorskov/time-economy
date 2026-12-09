package app.timeeconomy.ui.manage

import kotlinx.coroutines.flow.update
import app.timeeconomy.ui.common.rememberAppIcon
import app.timeeconomy.ui.common.AppIcon
import app.timeeconomy.ui.common.tintFor
import app.timeeconomy.ui.common.iconFor
import app.timeeconomy.ui.common.StylePicker
import app.timeeconomy.data.InstalledApps
import app.timeeconomy.data.InstalledApp
import app.timeeconomy.parseWholeRate
import app.timeeconomy.core.Style
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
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
    /** Package names of the chosen apps. */
    val packages: Set<String> = emptySet(),
    /** Browsing only: blocked websites, one per line or comma separated. Pasted links are fine. */
    val domains: String = "",
    val hardBlock: Boolean = true,
    /** Whole points per minute, e.g. "3". */
    val cost: String = "3",
    val icon: String? = null,
    val color: Long? = null,
    val position: Int = 0,
) {
    val isBrowsing: Boolean get() = id == BROWSING_REWARD_ID
}

private fun String.toEntries(): Set<String> =
    split(',', '\n', ' ').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

data class RewardsScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: RewardsForm? = null,
    /** Reward whose long-press menu is open. */
    val menuFor: String? = null,
    val confirmDelete: Reward? = null,
    /** Installed apps, while the app picker is open (null = closed). */
    val picker: List<InstalledApp>? = null,
    val pickerQuery: String = "",
    /** Names of installed apps, for showing chosen packages. */
    val appNames: Map<String, String> = emptyMap(),
) {
    data class Data(val rewards: List<Reward>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val domainError: String?
        get() = form?.domains?.toEntries()?.firstOrNull { RewardMatcher.hostOf(it)?.contains('.') != true }
            ?.let { "\"$it\" isn't a website like youtube.com" }
    val costError: String? get() = form?.let { if (parseWholeRate(it.cost) == null) "A whole number from 1 to 100" else null }
    val isFormValid: Boolean get() = form != null && nameError == null && domainError == null && costError == null
    val pickerShown: List<InstalledApp>
        get() = picker.orEmpty().filter { pickerQuery.isBlank() || it.label.contains(pickerQuery.trim(), ignoreCase = true) }
}

sealed class RewardsEvent {
    data object Add : RewardsEvent()
    data class Edit(val reward: Reward) : RewardsEvent()
    data class FormChanged(val form: RewardsForm) : RewardsEvent()
    data object Save : RewardsEvent()
    data object Dismiss : RewardsEvent()
    data class OpenMenu(val id: String) : RewardsEvent()
    data class Move(val reward: Reward, val by: Int) : RewardsEvent()
    data class AskDelete(val reward: Reward) : RewardsEvent()
    data object ConfirmDelete : RewardsEvent()
    data object OpenPicker : RewardsEvent()
    data object ClosePicker : RewardsEvent()
    data class PickerQuery(val text: String) : RewardsEvent()
    data class ToggleApp(val packageName: String) : RewardsEvent()
}

sealed class RewardsNavIntent {
    data object GoBack : RewardsNavIntent()
}

@HiltViewModel
class RewardsViewModel @Inject constructor(
    private val repo: ConfigRepository,
    private val installedApps: InstalledApps,
) : ViewModel() {
    private val form = MutableStateFlow<RewardsForm?>(null)
    private val menuFor = MutableStateFlow<String?>(null)
    private val confirmDelete = MutableStateFlow<Reward?>(null)
    private val apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    private val pickerOpen = MutableStateFlow(false)
    private val pickerQuery = MutableStateFlow("")

    init {
        viewModelScope.launch { apps.value = installedApps.launchable() }
    }

    private val ui = combine(form, menuFor, confirmDelete, pickerOpen, pickerQuery) { f, m, d, open, q -> arrayOf(f, m, d, open, q) }

    val state: StateFlow<RewardsScreenState> = combine(repo.config, ui, apps) { config, u, installed ->
        RewardsScreenState(
            data = Resource.success(RewardsScreenState.Data(config.rewards.filter { !it.archived })),
            form = u[0] as RewardsForm?,
            menuFor = u[1] as String?,
            confirmDelete = u[2] as Reward?,
            picker = if (u[3] as Boolean) installed else null,
            pickerQuery = u[4] as String,
            appNames = installed.associate { it.packageName to it.label },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RewardsScreenState())

    fun onEvent(event: RewardsEvent) {
        when (event) {
            RewardsEvent.Add -> form.value = RewardsForm(position = state.value.data.data?.rewards?.size ?: 0)
            is RewardsEvent.Edit -> form.value = event.reward.let {
                RewardsForm(
                    it.id, it.name, it.packages, it.domains.sorted().joinToString("\n"), it.hardBlock,
                    (it.cost.milliPerMinute / 1000).coerceAtLeast(1).toString(), it.style.icon, it.style.color, it.style.position,
                )
            }
            is RewardsEvent.FormChanged -> form.value = event.form
            RewardsEvent.Dismiss -> {
                form.value = null
                menuFor.value = null
                confirmDelete.value = null
            }
            RewardsEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    val old = f.id?.let { id -> state.value.data.data?.rewards?.firstOrNull { it.id == id } }
                    repo.save(
                        Reward(
                            id = f.id ?: newId(),
                            name = f.name.trim(),
                            packages = if (f.isBrowsing) emptySet() else f.packages,
                            domains = if (f.isBrowsing) f.domains.toEntries().mapNotNull { RewardMatcher.hostOf(it) }.toSet() else emptySet(),
                            // Browsing has no apps: "hard block" just means its sites are blocked.
                            hardBlock = f.hardBlock || f.isBrowsing,
                            archived = old?.archived ?: false,
                            cost = PointRate(parseWholeRate(f.cost)!!),
                            style = Style(f.position, f.icon, f.color),
                        ),
                    )
                    form.value = null
                }
            }
            is RewardsEvent.OpenMenu -> menuFor.value = event.id
            is RewardsEvent.Move -> {
                menuFor.value = null
                val list = state.value.data.data?.rewards ?: return
                val i = list.indexOfFirst { it.id == event.reward.id }
                val j = i + event.by
                if (i < 0 || j !in list.indices) return
                val reordered = list.toMutableList().apply { add(j, removeAt(i)) }
                viewModelScope.launch { repo.reorderRewards(reordered) }
            }
            is RewardsEvent.AskDelete -> {
                menuFor.value = null
                if (event.reward.id != BROWSING_REWARD_ID) confirmDelete.value = event.reward
            }
            RewardsEvent.ConfirmDelete -> {
                val r = confirmDelete.value ?: return
                confirmDelete.value = null
                viewModelScope.launch { repo.save(r.copy(archived = true)) }
            }
            RewardsEvent.OpenPicker -> {
                pickerQuery.value = ""
                pickerOpen.value = true
            }
            RewardsEvent.ClosePicker -> pickerOpen.value = false
            is RewardsEvent.PickerQuery -> pickerQuery.value = event.text
            is RewardsEvent.ToggleApp -> form.update { f ->
                f?.copy(packages = if (event.packageName in f.packages) f.packages - event.packageName else f.packages + event.packageName)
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
                            val detail = if (r.id == BROWSING_REWARD_ID) {
                                if (r.domains.isEmpty()) "No sites blocked yet" else r.domains.sorted().joinToString()
                            } else {
                                val names = r.packages.map { state.appNames[it] ?: it }.sorted()
                                listOfNotNull(
                                    names.joinToString().ifEmpty { "No apps" },
                                    "not blocked".takeIf { !r.hardBlock },
                                ).joinToString(" · ")
                            }
                            Box {
                                CardRow(
                                    title = r.name,
                                    subtitle = detail,
                                    icon = iconFor(r.style, r.name, isReward = true),
                                    tint = tintFor(r.style, colors.spend),
                                    appPackage = r.packages.sorted().firstOrNull()?.takeIf { r.style.icon == null },
                                    onClick = { onEvent(RewardsEvent.Edit(r)) },
                                    onLongClick = { onEvent(RewardsEvent.OpenMenu(r.id)) },
                                ) { RateChip(r.cost.milliPerMinute, earning = false) }
                                DropdownMenu(expanded = state.menuFor == r.id, onDismissRequest = { onEvent(RewardsEvent.Dismiss) }) {
                                    if (i > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = { onEvent(RewardsEvent.Move(r, -1)) })
                                    if (i < data.rewards.lastIndex) {
                                        DropdownMenuItem(text = { Text("Move down") }, onClick = { onEvent(RewardsEvent.Move(r, 1)) })
                                    }
                                    if (r.id != BROWSING_REWARD_ID) {
                                        DropdownMenuItem(text = { Text("Delete") }, onClick = { onEvent(RewardsEvent.AskDelete(r)) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (state.picker != null) {
        AppPicker(state, onEvent)
    } else {
        state.form?.let { RewardDialog(state, it, onEvent) }
    }
    state.confirmDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { onEvent(RewardsEvent.Dismiss) },
            title = { Text("Delete ${r.name}?") },
            text = { Text("Its apps won't be blocked any more.") },
            confirmButton = { TextButton(onClick = { onEvent(RewardsEvent.ConfirmDelete) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { onEvent(RewardsEvent.Dismiss) }) { Text("Cancel") } },
        )
    }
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
                    label = { Text("Points per minute") }, isError = state.costError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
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
                    Text("Apps", style = MaterialTheme.typography.labelLarge)
                    form.packages.sorted().forEach { pkg ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rememberAppIcon(pkg)?.let { AppIcon(it, 28.dp) }
                            Text(state.appNames[pkg] ?: pkg, Modifier.weight(1f), maxLines = 1)
                            TextButton(onClick = { onEvent(RewardsEvent.ToggleApp(pkg)) }) { Text("Remove") }
                        }
                    }
                    OutlinedButton(onClick = { onEvent(RewardsEvent.OpenPicker) }, modifier = Modifier.fillMaxWidth()) { Text("Choose apps") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hard block", Modifier.weight(1f))
                        Switch(checked = form.hardBlock, onCheckedChange = { change(form.copy(hardBlock = it)) })
                    }
                }
                StylePicker(
                    icon = form.icon, color = form.color,
                    defaultIcon = iconForName(form.name, isReward = true),
                    defaultTint = MaterialTheme.colorScheme.spend,
                    onIcon = { change(form.copy(icon = it)) }, onColor = { change(form.copy(color = it)) },
                )
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(RewardsEvent.Save) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onEvent(RewardsEvent.Dismiss) }) { Text("Cancel") } },
    )
}

@Composable
private fun AppPicker(state: RewardsScreenState, onEvent: (RewardsEvent) -> Unit) {
    val chosen = state.form?.packages.orEmpty()
    AlertDialog(
        onDismissRequest = { onEvent(RewardsEvent.ClosePicker) },
        title = { Text("Choose apps") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = state.pickerQuery, onValueChange = { onEvent(RewardsEvent.PickerQuery(it)) },
                    placeholder = { Text("Search") }, singleLine = true,
                )
                LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                    items(state.pickerShown, key = { it.packageName }) { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onEvent(RewardsEvent.ToggleApp(app.packageName)) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rememberAppIcon(app.packageName)?.let { AppIcon(it, 32.dp) }
                            Text(app.label, Modifier.weight(1f), maxLines = 1)
                            Checkbox(checked = app.packageName in chosen, onCheckedChange = null)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onEvent(RewardsEvent.ClosePicker) }) { Text("Done") } },
    )
}
