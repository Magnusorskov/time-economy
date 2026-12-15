package app.timeeconomy.ui.protection

import androidx.compose.material3.AlertDialog
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.blocker.DeviceProtectionStatus
import app.timeeconomy.blocker.DeviceStatus
import app.timeeconomy.data.Clock
import app.timeeconomy.data.ProtectionRepository
import app.timeeconomy.formatClock
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Shield
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.IconBadge
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class ProtectionForm(
    val newPassword: String = "",
    val confirmPassword: String = "",
    val unlockPassword: String = "",
    /** The "how to turn on the blocker" steps are open. */
    val blockerHelp: Boolean = false,
)

data class ProtectionScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: ProtectionForm = ProtectionForm(),
    val message: String? = null,
) {
    data class Data(
        val device: DeviceProtectionStatus,
        val passwordSet: Boolean,
        val strict: Boolean,
        val unlockedForMillis: Long?,
        val fallbackReadyInMillis: Long?,
        val canChangeProtection: Boolean,
    ) {
        val unlocked: Boolean get() = unlockedForMillis != null
    }

    val passwordError: String?
        get() = when {
            form.newPassword.isEmpty() -> null
            form.newPassword.length < 6 -> "Use at least 6 characters"
            form.confirmPassword.isNotEmpty() && form.confirmPassword != form.newPassword -> "Passwords don't match"
            else -> null
        }
    val canSavePassword: Boolean
        get() = data.data?.canChangeProtection == true && form.newPassword.length >= 6 &&
            form.newPassword == form.confirmPassword
}

sealed class ProtectionEvent {
    data class FormChanged(val form: ProtectionForm) : ProtectionEvent()
    data object SavePassword : ProtectionEvent()
    data class SetStrict(val strict: Boolean) : ProtectionEvent()
    data object Unlock : ProtectionEvent()
    data object RequestFallback : ProtectionEvent()
    data object CancelFallback : ProtectionEvent()
    data object Relock : ProtectionEvent()
    data object DismissMessage : ProtectionEvent()
}

sealed class ProtectionNavIntent {
    data object GoBack : ProtectionNavIntent()
    data object OpenAccessibilitySettings : ProtectionNavIntent()
    data object EnableDeviceAdmin : ProtectionNavIntent()
    data object OpenBatterySettings : ProtectionNavIntent()
    data object OpenNotificationSettings : ProtectionNavIntent()
    /** Pause for banking, or switch back on when paused (see [app.timeeconomy.blocker.BankingPause]). */
    data object BankingPause : ProtectionNavIntent()
}

@HiltViewModel
class ProtectionViewModel @Inject constructor(
    private val repo: ProtectionRepository,
    private val deviceStatus: DeviceStatus,
    private val clock: Clock,
) : ViewModel() {

    private val form = MutableStateFlow(ProtectionForm())
    private val message = MutableStateFlow<String?>(null)

    /** The device side (blocker on, banking pause, ...) changes outside the app: read it again every second. */
    private val deviceTicks = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(Unit)
            kotlinx.coroutines.delay(1_000)
        }
    }

    val state: StateFlow<ProtectionScreenState> = combine(repo.settings, repo.protection, form, message, deviceTicks) { s, _, f, msg, _ ->
        val now = clock.now()
        val unlock = s.unlock
        val unlockedUntil = unlock.unlockedUntil
        val unlockedFor = when {
            unlockedUntil != null && now.isBefore(unlockedUntil) -> millis(now, unlockedUntil)
            repo.isUnlocked(now) -> repo.emergencyUnlock.fallbackReadyAt(unlock)
                ?.plus(repo.emergencyUnlock.unlockDuration)?.let { millis(now, it) }
            else -> null
        }
        val fallbackReadyIn = repo.emergencyUnlock.fallbackReadyAt(unlock)?.takeIf { now.isBefore(it) }?.let { millis(now, it) }
        ProtectionScreenState(
            data = Resource.success(
                ProtectionScreenState.Data(
                    device = deviceStatus.read(),
                    passwordSet = unlock.passwordHash != null,
                    strict = s.strict,
                    unlockedForMillis = unlockedFor,
                    fallbackReadyInMillis = fallbackReadyIn,
                    canChangeProtection = repo.canChangeProtection(now),
                ),
            ),
            form = f,
            message = msg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProtectionScreenState())

    private fun millis(from: Instant, to: Instant) = Duration.between(from, to).toMillis()

    fun onEvent(event: ProtectionEvent) {
        when (event) {
            is ProtectionEvent.FormChanged -> form.value = event.form
            ProtectionEvent.SavePassword -> {
                if (!state.value.canSavePassword) return
                message.value = if (repo.setPassword(form.value.newPassword)) "Password saved." else "Unlock first to change the password."
                form.update { it.copy(newPassword = "", confirmPassword = "") }
            }
            is ProtectionEvent.SetStrict -> {
                val ok = repo.setStrict(event.strict)
                if (!ok) {
                    message.value = if (event.strict) "Set the emergency password first." else "Unlock first to turn strict mode off."
                }
            }
            ProtectionEvent.Unlock -> {
                message.value = if (repo.unlockWithPassword(form.value.unlockPassword)) "Unlocked for 1 hour." else "Wrong password."
                form.update { it.copy(unlockPassword = "") }
            }
            ProtectionEvent.RequestFallback -> repo.requestFallback()
            ProtectionEvent.CancelFallback -> repo.cancelFallback()
            ProtectionEvent.Relock -> repo.relock()
            ProtectionEvent.DismissMessage -> message.value = null
        }
    }
}

@SuppressLint("BatteryLife")
@Composable
fun ProtectionScreen(viewModel: ProtectionViewModel = hiltViewModel(), onNavigate: (ProtectionNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    ProtectionScreenContent(state, viewModel::onEvent) { intent ->
        // System settings screens are opened here, in the UI layer.
        val pkg = context.packageName
        when (intent) {
            ProtectionNavIntent.GoBack -> onNavigate(intent)
            ProtectionNavIntent.OpenAccessibilitySettings ->
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            ProtectionNavIntent.EnableDeviceAdmin -> context.startActivity(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, DeviceStatus(context).adminComponent)
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Stops Time Economy from being uninstalled while your limits are active."),
            )
            ProtectionNavIntent.OpenBatterySettings -> context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")),
            )
            ProtectionNavIntent.OpenNotificationSettings -> context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
            )
            ProtectionNavIntent.BankingPause -> context.startActivity(
                Intent(context, app.timeeconomy.blocker.BankingPauseActivity::class.java),
            )
        }
    }
}

@Composable
fun ProtectionScreenContent(
    state: ProtectionScreenState,
    onEvent: (ProtectionEvent) -> Unit,
    onNavigate: (ProtectionNavIntent) -> Unit,
) {
    // Messages show as a snackbar at the bottom, where the controls that cause them are.
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(msg)
        onEvent(ProtectionEvent.DismissMessage)
    }
    Scaffold(
        topBar = { BackTopBar("Blocking & protection") { onNavigate(ProtectionNavIntent.GoBack) } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val colors = MaterialTheme.colorScheme
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                SectionTitle("Setup")
                val locked = data.strict && !data.unlocked
                AppCard(ScreenPadding) {
                    Step(
                        "Blocker",
                        when {
                            data.device.blockerStuck -> "Not running: switch it off and on again"
                            data.device.bankingPaused -> "Paused for banking"
                            else -> "Accessibility"
                        },
                        data.device.accessibilityOn,
                        enabled = !locked || data.device.blockerStuck,
                    ) {
                        onEvent(ProtectionEvent.FormChanged(state.form.copy(blockerHelp = true)))
                    }
                    RowDivider()
                    Step("Uninstall protection", "Device admin", data.device.adminOn) {
                        onNavigate(ProtectionNavIntent.EnableDeviceAdmin)
                    }
                    RowDivider()
                    Step("Notifications", null, data.device.notificationsOn) {
                        onNavigate(ProtectionNavIntent.OpenNotificationSettings)
                    }
                    RowDivider()
                    Step("Run in background", null, data.device.batteryUnrestricted) {
                        onNavigate(ProtectionNavIntent.OpenBatterySettings)
                    }
                }

                // Banking apps like Nordea refuse to run while an accessibility service is on.
                if (data.device.accessibilityOn || data.device.bankingPaused) {
                    SectionTitle("Banking")
                    AppCard(ScreenPadding) {
                        CardRow(
                            "Pause for banking",
                            if (data.device.bankingPaused) "Paused · apps stay blocked, browsers locked" else null,
                            Icons.Default.AccountBalance,
                            colors.night,
                        ) {
                            if (data.device.bankingPaused) {
                                Button(onClick = { onNavigate(ProtectionNavIntent.BankingPause) }) { Text("Resume") }
                            } else {
                                OutlinedButton(onClick = { onNavigate(ProtectionNavIntent.BankingPause) }) { Text("Pause") }
                            }
                        }
                    }
                }

                SectionTitle("Strict mode")
                AppCard(ScreenPadding) {
                    CardRow(
                        "Guard the blocker",
                        if (!data.passwordSet && !data.strict) "Set a password first" else null,
                        Icons.Default.Shield,
                        colors.night,
                    ) {
                        Switch(
                            checked = data.strict,
                            enabled = data.strict || data.passwordSet,
                            onCheckedChange = { onEvent(ProtectionEvent.SetStrict(it)) },
                        )
                    }
                }

                SectionTitle("Emergency password")
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Icons.Default.Key, colors.night)
                            Text(
                                if (data.passwordSet) "Password set" else "No password yet",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (data.canChangeProtection) {
                            OutlinedTextField(
                                state.form.newPassword, { onEvent(ProtectionEvent.FormChanged(state.form.copy(newPassword = it))) },
                                label = { Text(if (data.passwordSet) "New password" else "Password") },
                                visualTransformation = PasswordVisualTransformation(), singleLine = true,
                                isError = state.passwordError != null, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                state.form.confirmPassword, { onEvent(ProtectionEvent.FormChanged(state.form.copy(confirmPassword = it))) },
                                label = { Text("Repeat password") }, visualTransformation = PasswordVisualTransformation(),
                                singleLine = true, isError = state.passwordError != null, modifier = Modifier.fillMaxWidth(),
                                supportingText = { state.passwordError?.let { Text(it) } },
                            )
                            Button(enabled = state.canSavePassword, onClick = { onEvent(ProtectionEvent.SavePassword) }) { Text("Save password") }
                        }
                    }
                }

                // Only matters while strict mode guards the blocker (or an unlock is under way).
                if (data.strict || data.unlocked || data.fallbackReadyInMillis != null) {
                    SectionTitle("Emergency unlock")
                    AppCard(ScreenPadding) {
                        when {
                            data.unlocked -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Unlocked for ${formatClock(data.unlockedForMillis ?: 0)}", style = MaterialTheme.typography.titleMedium)
                                OutlinedButton(onClick = { onEvent(ProtectionEvent.Relock) }) { Text("Lock again now") }
                            }
                            else -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (data.passwordSet) {
                                    OutlinedTextField(
                                        state.form.unlockPassword, { onEvent(ProtectionEvent.FormChanged(state.form.copy(unlockPassword = it))) },
                                        label = { Text("Emergency password") }, visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                                    )
                                    Button(enabled = state.form.unlockPassword.isNotEmpty(), onClick = { onEvent(ProtectionEvent.Unlock) }) {
                                        Text("Unlock for 1 hour")
                                    }
                                }
                                val wait = data.fallbackReadyInMillis
                                if (wait != null) {
                                    Text("Unlocks in ${formatClock(wait)}", style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = { onEvent(ProtectionEvent.CancelFallback) }) { Text("Cancel request") }
                                } else {
                                    OutlinedButton(onClick = { onEvent(ProtectionEvent.RequestFallback) }) { Text("Unlock without password (8 h wait)") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (state.form.blockerHelp) {
        AlertDialog(
            onDismissRequest = { onEvent(ProtectionEvent.FormChanged(state.form.copy(blockerHelp = false))) },
            title = { Text("Turn on the blocker") },
            text = {
                Text(
                    "1. On the next screen, tap Installed apps (or Downloaded apps).\n" +
                        "2. Tap Time Economy and switch it on.\n" +
                        "3. Tap Allow.\n\n" +
                        "Switch greyed out? Go to Settings › Apps › Time Economy, tap ⋮ at the top and choose " +
                        "Allow restricted settings, then try again.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onEvent(ProtectionEvent.FormChanged(state.form.copy(blockerHelp = false)))
                    onNavigate(ProtectionNavIntent.OpenAccessibilitySettings)
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { onEvent(ProtectionEvent.FormChanged(state.form.copy(blockerHelp = false))) }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Step(title: String, subtitle: String?, done: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    CardRow(
        title = title,
        subtitle = subtitle,
        icon = if (done) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
        tint = if (done) colors.earn else colors.error,
    ) {
        if (!done) TextButton(enabled = enabled, onClick = onClick) { Text("Turn on") }
    }
}
