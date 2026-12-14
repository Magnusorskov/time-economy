package app.timeeconomy.data

import android.content.Context
import androidx.core.content.edit
import app.timeeconomy.core.EmergencyUnlock
import app.timeeconomy.core.EmergencyUnlockState
import app.timeeconomy.core.PasswordHasher
import app.timeeconomy.core.Protection
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

data class ProtectionSettings(
    val strict: Boolean = false,
    val unlock: EmergencyUnlockState = EmergencyUnlockState(),
)

/**
 * Strict mode and the emergency unlock. Kept on the device only: the password hash never
 * syncs, so the person who knows it stays the only way in.
 */
@Singleton
class ProtectionRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val clock: Clock,
    appScope: CoroutineScope,
    private val events: EventLog,
) {
    private fun record(action: String) = events.log(EventLog.Type.PROTECTION, detail = mapOf("action" to action))

    private val prefs = context.getSharedPreferences("protection", Context.MODE_PRIVATE)
    val emergencyUnlock = EmergencyUnlock()

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<ProtectionSettings> = _settings.asStateFlow()

    private val ticker = flow {
        while (true) {
            emit(clock.now())
            delay(1_000)
        }
    }

    /** Current protection, re-evaluated every second so unlock windows open and close on time. */
    val protection: StateFlow<Protection> = combine(settings, ticker) { s, now ->
        Protection(strict = s.strict, emergencyUnlocked = emergencyUnlock.isUnlocked(s.unlock, now))
    }.stateIn(appScope, SharingStarted.Eagerly, Protection(strict = _settings.value.strict))

    fun isUnlocked(now: Instant = clock.now()): Boolean = emergencyUnlock.isUnlocked(_settings.value.unlock, now)

    /** Changing the password or turning strict mode off is only allowed when not protected. */
    fun canChangeProtection(now: Instant = clock.now()): Boolean = !_settings.value.strict || isUnlocked(now)

    fun setPassword(password: String): Boolean {
        if (!canChangeProtection()) return false
        update { it.copy(unlock = emergencyUnlock.setPassword(it.unlock, password)) }
        record("PASSWORD_SET")
        return true
    }

    fun setStrict(strict: Boolean): Boolean {
        if (!strict && !canChangeProtection()) return false
        if (strict && _settings.value.unlock.passwordHash == null) return false
        update { it.copy(strict = strict) }
        record(if (strict) "STRICT_ON" else "STRICT_OFF")
        return true
    }

    fun unlockWithPassword(password: String): Boolean {
        val next = emergencyUnlock.unlockWithPassword(_settings.value.unlock, password, clock.now())
        if (next == null) {
            record("UNLOCK_WRONG_PASSWORD")
            return false
        }
        update { it.copy(unlock = next) }
        record("UNLOCK_PASSWORD")
        return true
    }

    /** The emergency password's hash, shared with the Mac so it can check it too (rule 23). */
    val passwordHash: String? get() = _settings.value.unlock.passwordHash

    /** Whether a password is set (days off then need it). */
    val hasPassword: Boolean get() = _settings.value.unlock.passwordHash != null

    /**
     * Checks the password without unlocking anything, e.g. before taking a day off. True when it
     * matches, or when no password is set.
     */
    fun checkPassword(password: String, action: String): Boolean {
        val hash = _settings.value.unlock.passwordHash ?: return true.also { record(action) }
        val ok = PasswordHasher.verify(password, hash)
        record(if (ok) action else "${action}_WRONG_PASSWORD")
        return ok
    }

    fun requestFallback() {
        update { it.copy(unlock = emergencyUnlock.requestFallback(it.unlock, clock.now())) }
        record("FALLBACK_REQUESTED")
    }

    fun cancelFallback() {
        update { it.copy(unlock = emergencyUnlock.cancelFallback(it.unlock)) }
        record("FALLBACK_CANCELLED")
    }

    fun relock() {
        update { it.copy(unlock = emergencyUnlock.relock(it.unlock)) }
        record("RELOCKED")
    }

    private fun update(change: (ProtectionSettings) -> ProtectionSettings) {
        val next = change(_settings.value)
        _settings.value = next
        prefs.edit {
            putBoolean("strict", next.strict)
            putString("hash", next.unlock.passwordHash)
            putLong("unlockedUntil", next.unlock.unlockedUntil?.toEpochMilli() ?: -1)
            putLong("fallbackRequestedAt", next.unlock.fallbackRequestedAt?.toEpochMilli() ?: -1)
        }
    }

    private fun load() = ProtectionSettings(
        strict = prefs.getBoolean("strict", false),
        unlock = EmergencyUnlockState(
            passwordHash = prefs.getString("hash", null),
            unlockedUntil = prefs.getLong("unlockedUntil", -1).takeIf { it >= 0 }?.let(Instant::ofEpochMilli),
            fallbackRequestedAt = prefs.getLong("fallbackRequestedAt", -1).takeIf { it >= 0 }?.let(Instant::ofEpochMilli),
        ),
    )
}
