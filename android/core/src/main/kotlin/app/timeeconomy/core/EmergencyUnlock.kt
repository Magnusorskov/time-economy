package app.timeeconomy.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Emergency escape hatch for the blocker. A trusted person sets a password; entering it lifts
 * enforcement for [unlockDuration]. Without the password, the user can request a fallback
 * unlock that only takes effect after [fallbackDelay], so the device is never locked for good.
 */
data class EmergencyUnlockState(
    val passwordHash: String? = null,
    val unlockedUntil: Instant? = null,
    val fallbackRequestedAt: Instant? = null,
)

class EmergencyUnlock(
    val fallbackDelay: Duration = Duration.ofHours(8),
    val unlockDuration: Duration = Duration.ofHours(1),
) {
    fun isUnlocked(state: EmergencyUnlockState, now: Instant): Boolean {
        if (state.unlockedUntil != null && now.isBefore(state.unlockedUntil)) return true
        val ready = fallbackReadyAt(state) ?: return false
        return !now.isBefore(ready) && now.isBefore(ready.plus(unlockDuration))
    }

    fun fallbackReadyAt(state: EmergencyUnlockState): Instant? = state.fallbackRequestedAt?.plus(fallbackDelay)

    fun setPassword(state: EmergencyUnlockState, password: String): EmergencyUnlockState =
        state.copy(passwordHash = PasswordHasher.hash(password))

    /** Returns the unlocked state, or null if the password is wrong or none is set. */
    fun unlockWithPassword(state: EmergencyUnlockState, password: String, now: Instant): EmergencyUnlockState? {
        val hash = state.passwordHash ?: return null
        if (!PasswordHasher.verify(password, hash)) return null
        return state.copy(unlockedUntil = now.plus(unlockDuration), fallbackRequestedAt = null)
    }

    /** Starts the fallback countdown. Asking again does not restart a countdown already running. */
    fun requestFallback(state: EmergencyUnlockState, now: Instant): EmergencyUnlockState =
        if (state.fallbackRequestedAt != null && now.isBefore(fallbackReadyAt(state)!!.plus(unlockDuration))) state
        else state.copy(fallbackRequestedAt = now)

    fun cancelFallback(state: EmergencyUnlockState): EmergencyUnlockState = state.copy(fallbackRequestedAt = null)

    /** Ends any unlock early, e.g. when the user is done with the emergency. */
    fun relock(state: EmergencyUnlockState): EmergencyUnlockState =
        state.copy(unlockedUntil = null, fallbackRequestedAt = null)
}

/** PBKDF2-SHA256 with a random salt. Stored as "iterations:salt:hash" in Base64. */
object PasswordHasher {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun hash(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(password, salt, ITERATIONS)
        val b64 = Base64.getEncoder()
        return "$ITERATIONS:${b64.encodeToString(salt)}:${b64.encodeToString(hash)}"
    }

    fun verify(password: String, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 3) return false
        val iterations = parts[0].toIntOrNull() ?: return false
        val b64 = Base64.getDecoder()
        val salt = b64.decode(parts[1])
        val expected = b64.decode(parts[2])
        return MessageDigest.isEqual(derive(password, salt, iterations), expected)
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
}
