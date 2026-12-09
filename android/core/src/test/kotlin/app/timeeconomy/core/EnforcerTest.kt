package app.timeeconomy.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class EnforcerTest {
    private val zone = ZoneId.of("Europe/Copenhagen")
    private val yt = Reward("yt", "YouTube", setOf("com.google.android.youtube"), setOf("youtube.com"))
    private val reading = Reward("read", "Reading", setOf("com.kobo"), hardBlock = false)
    private val coding = Activity("c", "Coding", PointRate(1000))
    private val economy = Economy(
        Config(
            activities = listOf(coding),
            rewards = listOf(yt, reading),
            blackouts = listOf(BlackoutWindow("b", TimeWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)))),
        ),
        zone,
    )
    private val noon = Instant.parse("2026-12-07T11:00:00Z")
    private val night = Instant.parse("2026-12-07T23:00:00Z")

    private fun snap(now: Instant, sessions: List<Session> = emptyList()) = economy.snapshot(sessions, now)

    @Test
    fun `locks a reward app with no balance`() {
        val block = Enforcer.decide(economy, snap(noon), Foreground("com.google.android.youtube"), Protection())
        assertEquals(Block.LockedReward(yt, Gate.ZeroBalance), block)
    }

    @Test
    fun `locks a reward website in a browser`() {
        val block = Enforcer.decide(economy, snap(noon), Foreground("com.android.chrome", "m.youtube.com/watch"), Protection())
        assertIs<Block.LockedReward>(block)
    }

    @Test
    fun `allows the reward while its session runs`() {
        val sessions = listOf(
            Session("a", SessionKind.ACTIVITY, "c", noon.minusSeconds(3600), noon.minusSeconds(1800)),
            Session("r", SessionKind.REWARD, "yt", noon.minusSeconds(60)),
        )
        assertNull(Enforcer.decide(economy, snap(noon, sessions), Foreground("com.google.android.youtube"), Protection()))
    }

    @Test
    fun `shows bedtime during a blackout`() {
        val block = Enforcer.decide(economy, snap(night), Foreground("com.google.android.youtube"), Protection())
        assertIs<Gate.Blackout>((block as Block.LockedReward).gate)
    }

    @Test
    fun `ignores unrelated apps and rewards that aren't hard blocked`() {
        assertNull(Enforcer.decide(economy, snap(noon), Foreground("com.whatsapp"), Protection()))
        assertNull(Enforcer.decide(economy, snap(noon), Foreground("com.kobo"), Protection()))
    }

    @Test
    fun `guards settings only in strict mode, and emergency unlock lifts everything`() {
        val settings = Foreground("com.android.settings", tamperScreen = true)
        assertNull(Enforcer.decide(economy, snap(noon), settings, Protection(strict = false)))
        assertEquals(Block.Tamper, Enforcer.decide(economy, snap(noon), settings, Protection(strict = true)))
        assertNull(Enforcer.decide(economy, snap(noon), settings, Protection(strict = true, emergencyUnlocked = true)))
        assertNull(
            Enforcer.decide(economy, snap(noon), Foreground("com.google.android.youtube"), Protection(emergencyUnlocked = true)),
        )
    }
}
