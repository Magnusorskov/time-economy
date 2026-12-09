package app.timeeconomy.core

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmergencyUnlockTest {
    private val unlock = EmergencyUnlock()
    private val t0 = Instant.parse("2026-12-07T10:00:00Z")

    @Test
    fun `correct password unlocks for one hour`() {
        val state = unlock.setPassword(EmergencyUnlockState(), "wife-knows")
        assertNull(unlock.unlockWithPassword(state, "guess", t0))
        val open = assertNotNull(unlock.unlockWithPassword(state, "wife-knows", t0))
        assertTrue(unlock.isUnlocked(open, t0.plus(Duration.ofMinutes(59))))
        assertFalse(unlock.isUnlocked(open, t0.plus(Duration.ofMinutes(61))))
    }

    @Test
    fun `fallback unlocks only after 8 hours, for one hour`() {
        val state = unlock.requestFallback(EmergencyUnlockState(), t0)
        assertFalse(unlock.isUnlocked(state, t0.plus(Duration.ofHours(7))))
        assertTrue(unlock.isUnlocked(state, t0.plus(Duration.ofHours(8))))
        assertFalse(unlock.isUnlocked(state, t0.plus(Duration.ofHours(9))))
    }

    @Test
    fun `asking again does not restart the countdown`() {
        val first = unlock.requestFallback(EmergencyUnlockState(), t0)
        val again = unlock.requestFallback(first, t0.plus(Duration.ofHours(3)))
        assertEquals(first, again)
    }

    @Test
    fun `password hashes are salted and verifiable`() {
        val a = PasswordHasher.hash("secret")
        val b = PasswordHasher.hash("secret")
        assertTrue(a != b)
        assertTrue(PasswordHasher.verify("secret", a))
        assertFalse(PasswordHasher.verify("Secret", a))
    }
}
