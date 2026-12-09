package app.timeeconomy.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.Activity
import app.timeeconomy.core.Rate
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActivitiesForm(
    val id: String? = null,
    val name: String = "",
    val activityMinutes: String = "3",
    val rewardMinutes: String = "1",
    val archived: Boolean = false,
)

data class ActivitiesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Non-null while the edit dialog is open. */
    val form: ActivitiesForm? = null,
) {
    data class Data(val activities: List<Activity>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val rateError: String?
        get() = form?.let {
            val a = it.activityMinutes.toIntOrNull()
            val r = it.rewardMinutes.toIntOrNull()
            if (a == null || r == null || a <= 0 || r <= 0) "Both numbers must be whole and above 0" else null
        }
    val isFormValid: Boolean get() = form != null && nameError == null && rateError == null
}

sealed class ActivitiesEvent {
    data object Add : ActivitiesEvent()
    data class Edit(val activity: Activity) : ActivitiesEvent()
    data class FormChanged(val form: ActivitiesForm) : ActivitiesEvent()
    data object Save : ActivitiesEvent()
    data object Dismiss : ActivitiesEvent()
}

sealed class ActivitiesNavIntent {
    data object GoBack : ActivitiesNavIntent()
}

@HiltViewModel
class ActivitiesViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<ActivitiesForm?>(null)

    val state: StateFlow<ActivitiesScreenState> = combine(repo.config, form) { config, f ->
        ActivitiesScreenState(
            data = Resource.success(ActivitiesScreenState.Data(config.activities.sortedBy { it.archived })),
            form = f,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivitiesScreenState())

    fun onEvent(event: ActivitiesEvent) {
        when (event) {
            ActivitiesEvent.Add -> form.value = ActivitiesForm()
            is ActivitiesEvent.Edit -> form.value = event.activity.let {
                ActivitiesForm(it.id, it.name, it.rate.activityMinutes.toString(), it.rate.rewardMinutes.toString(), it.archived)
            }
            is ActivitiesEvent.FormChanged -> form.update { event.form }
            ActivitiesEvent.Dismiss -> form.value = null
            ActivitiesEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(
                        Activity(
                            id = f.id ?: newId(),
                            name = f.name.trim(),
                            rate = Rate(f.activityMinutes.toInt(), f.rewardMinutes.toInt()),
                            archived = f.archived,
                        ),
                    )
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun ActivitiesScreen(
    viewModel: ActivitiesViewModel = hiltViewModel(),
    onNavigate: (ActivitiesNavIntent) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ActivitiesScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun ActivitiesScreenContent(
    state: ActivitiesScreenState,
    onEvent: (ActivitiesEvent) -> Unit,
    onNavigate: (ActivitiesNavIntent) -> Unit,
) {
    Scaffold(
        topBar = { BackTopBar("Activities") { onNavigate(ActivitiesNavIntent.GoBack) } },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEvent(ActivitiesEvent.Add) }) { Icon(Icons.Default.Add, "Add activity") }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(data.activities, key = { it.id }) { a ->
                    ListItem(
                        modifier = Modifier.clickable { onEvent(ActivitiesEvent.Edit(a)) },
                        headlineContent = { Text(if (a.archived) "${a.name} (archived)" else a.name) },
                        supportingContent = { Text("${a.rate.activityMinutes} min earns ${a.rate.rewardMinutes} min") },
                    )
                }
            }
        }
    }
    state.form?.let { form -> ActivityDialog(state, form, onEvent) }
}

@Composable
private fun ActivityDialog(state: ActivitiesScreenState, form: ActivitiesForm, onEvent: (ActivitiesEvent) -> Unit) {
    val change = { f: ActivitiesForm -> onEvent(ActivitiesEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(ActivitiesEvent.Dismiss) },
        title = { Text(if (form.id == null) "New activity" else "Edit activity") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                Text("Earn rate")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = form.activityMinutes, onValueChange = { change(form.copy(activityMinutes = it)) },
                        label = { Text("Activity min") }, modifier = Modifier.weight(1f), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text("earns")
                    OutlinedTextField(
                        value = form.rewardMinutes, onValueChange = { change(form.copy(rewardMinutes = it)) },
                        label = { Text("Reward min") }, modifier = Modifier.weight(1f), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                state.rateError?.let { Text(it) }
                if (form.id != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Archived", Modifier.weight(1f))
                        Switch(checked = form.archived, onCheckedChange = { change(form.copy(archived = it)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(ActivitiesEvent.Save) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onEvent(ActivitiesEvent.Dismiss) }) { Text("Cancel") } },
    )
}
