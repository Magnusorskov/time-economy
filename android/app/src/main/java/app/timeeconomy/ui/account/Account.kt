package app.timeeconomy.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.data.sync.Account
import app.timeeconomy.data.sync.SupabaseApi
import app.timeeconomy.data.sync.SyncManager
import app.timeeconomy.data.sync.SyncStatus
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Info
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.IconBadge
import app.timeeconomy.ui.common.Notice
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccountForm(val email: String = "", val password: String = "")

data class AccountScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: AccountForm = AccountForm(),
    val busy: Boolean = false,
    val message: String? = null,
) {
    data class Data(val account: Account?, val sync: SyncStatus, val pending: Int)

    val canSubmit: Boolean get() = !busy && form.email.contains('@') && form.password.length >= 6
}

sealed class AccountEvent {
    data class FormChanged(val form: AccountForm) : AccountEvent()
    data object SignIn : AccountEvent()
    data object SignUp : AccountEvent()
    data object SignOut : AccountEvent()
    data object SyncNow : AccountEvent()
}

sealed class AccountNavIntent {
    data object GoBack : AccountNavIntent()
}

@HiltViewModel
class AccountViewModel @Inject constructor(
    private val api: SupabaseApi,
    private val sync: SyncManager,
) : ViewModel() {
    private val form = MutableStateFlow(AccountForm())
    private val busy = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<AccountScreenState> = combine(
        combine(api.account, sync.status, sync.pendingCount) { a, s, p -> AccountScreenState.Data(a, s, p) },
        form, busy, message,
    ) { data, f, b, m -> AccountScreenState(Resource.success(data), f, b, m) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountScreenState())

    fun onEvent(event: AccountEvent) {
        when (event) {
            is AccountEvent.FormChanged -> form.value = event.form
            AccountEvent.SignIn -> authenticate { api.signIn(it.email.trim(), it.password) }
            AccountEvent.SignUp -> authenticate { api.signUp(it.email.trim(), it.password) }
            AccountEvent.SignOut -> {
                api.signOut()
                sync.resetCursors()
                message.value = "Signed out."
            }
            AccountEvent.SyncNow -> viewModelScope.launch { sync.syncNow() }
        }
    }

    private fun authenticate(call: suspend (AccountForm) -> Unit) {
        viewModelScope.launch {
            busy.value = true
            message.value = null
            try {
                call(form.value)
                sync.resetCursors()
                form.update { it.copy(password = "") }
                message.value = if (sync.syncNow()) "Signed in and synced." else "Signed in."
            } catch (e: Exception) {
                message.value = e.message ?: "Couldn't sign in."
            } finally {
                busy.value = false
            }
        }
    }
}

@Composable
fun AccountScreen(viewModel: AccountViewModel = hiltViewModel(), onNavigate: (AccountNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AccountScreenContent(state, viewModel::onEvent, onNavigate)
}

private val STAMP = DateTimeFormatter.ofPattern("d MMM HH:mm:ss", java.util.Locale.ENGLISH)

@Composable
fun AccountScreenContent(
    state: AccountScreenState,
    onEvent: (AccountEvent) -> Unit,
    onNavigate: (AccountNavIntent) -> Unit,
) {
    Scaffold(topBar = { BackTopBar("Account & sync") { onNavigate(AccountNavIntent.GoBack) } }) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val colors = MaterialTheme.colorScheme
            Column(Modifier.padding(padding).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.message?.let { Notice(Icons.Default.Info, it, colors.earn, ScreenPadding) }
                val account = data.account
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (account == null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconBadge(Icons.Default.CloudSync, colors.night)
                                Text(
                                    "Sign in to sync with your Mac.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            OutlinedTextField(
                                state.form.email, { onEvent(AccountEvent.FormChanged(state.form.copy(email = it))) },
                                label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                ),
                            )
                            var showPassword by rememberSaveable { mutableStateOf(false) }
                            OutlinedTextField(
                                state.form.password, { onEvent(AccountEvent.FormChanged(state.form.copy(password = it))) },
                                label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                ),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                        )
                                    }
                                },
                            )
                            Text(
                                "Forgot it? Set a new password in the Mac app under Account, then sign in here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                            Button(enabled = state.canSubmit, onClick = { onEvent(AccountEvent.SignIn) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Sign in")
                            }
                            TextButton(enabled = state.canSubmit, onClick = { onEvent(AccountEvent.SignUp) }, modifier = Modifier.fillMaxWidth()) { Text("Create account") }
                        } else {
                            val last = data.sync.lastSyncedAt?.atZone(ZoneId.systemDefault())?.format(STAMP) ?: "never"
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconBadge(if (data.sync.error == null) Icons.Default.CloudDone else Icons.Default.CloudOff, if (data.sync.error == null) colors.earn else colors.error)
                                Column(Modifier.weight(1f)) {
                                    Text(account.email, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        when {
                                            data.sync.error != null -> "Can't reach the server"
                                            data.pending == 0 -> "Everything is synced"
                                            else -> "${data.pending} change(s) waiting"
                                        } + " · last $last",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            data.sync.error?.let { Text("Last error: $it", color = colors.error, style = MaterialTheme.typography.bodySmall) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !data.sync.running, onClick = { onEvent(AccountEvent.SyncNow) }) { Text("Sync now") }
                                OutlinedButton(onClick = { onEvent(AccountEvent.SignOut) }) { Text("Sign out") }
                            }
                        }
                    }
                }
            }
        }
    }
}
