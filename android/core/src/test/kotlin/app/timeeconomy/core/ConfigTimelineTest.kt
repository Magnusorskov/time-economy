package app.timeeconomy.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConfigTimelineTest {
    private val zone = ZoneId.of("Europe/Copenhagen")
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant()
    private val coding = Activity("coding", "Coding", PointRate(1000))
    private val studying = Activity("studying", "Studying", PointRate(1500))
    private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), cost = PointRate(3000))
    private val current = Config(Rules(prepaid = true), listOf(coding, studying.copy(earn = PointRate(2000))), listOf(youtube))

    private fun act(a: Activity, since: Instant) = ItemChange(ConfigTimeline.ACTIVITIES, a.id, since, ConfigItem.ActivityItem(a))
    private fun earn(id: String, target: String, from: String, to: String) = Session(id, SessionKind.ACTIVITY, target, at(from), at(to))

    @Test
    fun `an item is as its latest change says, and as its first before that`() {
        val changes = listOf(
            act(coding, Instant.EPOCH),
            act(studying, at("2026-12-09T19:00")),
            act(studying.copy(earn = PointRate(2000)), at("2026-12-10T10:00")),
        )
        val v = ConfigTimeline.versions(changes, current)
        assertEquals(listOf(Instant.EPOCH, at("2026-12-10T10:00")), v.map { it.since })
        // Studying was made at 19:00, but sessions before then still find it (first change).
        assertEquals(1500, v[0].config.activity("studying")!!.earn.milliPerMinute)
        assertEquals(2000, v[1].config.activity("studying")!!.earn.milliPerMinute)
        assertEquals(true, v[1].config.rules.prepaid)
    }

    @Test
    fun `a deleted grant is gone from then on`() {
        val g = DailyGrant("g", "Reading", 30, setOf("yt"))
        val changes = listOf(
            ItemChange(ConfigTimeline.GRANTS, "g", Instant.EPOCH, ConfigItem.GrantItem(g)),
            ItemChange(ConfigTimeline.GRANTS, "g", at("2026-12-10T12:00"), null),
        )
        val v = ConfigTimeline.versions(changes, current)
        assertEquals(listOf(g), v[0].config.grants)
        assertEquals(emptyList(), v[1].config.grants)
    }

    @Test
    fun `two devices with different local histories get the same balance from the shared one`() {
        // The phone made Studying at 19:00 and changed its rate at 10:00; the Mac only heard of
        // each an hour later, and recorded its versions then.
        val base = Config(Rules(prepaid = true), listOf(coding), listOf(youtube))
        val v1 = base.copy(activities = listOf(coding, studying))
        val v2 = base.copy(activities = listOf(coding, studying.copy(earn = PointRate(2000))))
        val phone = listOf(ConfigVersion(Instant.EPOCH, base), ConfigVersion(at("2026-12-09T19:00"), v1), ConfigVersion(at("2026-12-10T10:00"), v2))
        val mac = listOf(ConfigVersion(Instant.EPOCH, base), ConfigVersion(at("2026-12-09T20:00"), v1), ConfigVersion(at("2026-12-10T11:00"), v2))
        val shared = (ConfigTimeline.changesOf(phone, includeFirst = true) + ConfigTimeline.changesOf(mac, includeFirst = false))
            .distinctBy { Triple(it.kind, it.itemId, it.since) }
        val history = ConfigTimeline.versions(shared, v2)
        val sessions = listOf(earn("a", "studying", "2026-12-09T19:10", "2026-12-09T19:30"), earn("b", "studying", "2026-12-10T10:10", "2026-12-10T10:40"))
        // Shared: 19:10 at 1.5 and 10:10 at 2. The Mac's own history had no Studying at 19:10
        // (today's rate of 2 stands in) and the old rate at 10:10.
        val now = at("2026-12-10T12:00")
        val withShared = Economy(v2, zone, history).snapshot(sessions, now).points
        val macOwn = Economy(v2, zone, mac).snapshot(sessions, now).points
        assertEquals((20 * 1500 + 30 * 2000).toLong(), withShared)
        assertEquals((20 * 2000 + 30 * 1500).toLong(), macOwn)
    }

    @Test
    fun `uploading a history leaves out what didn't change`() {
        val base = Config(Rules(prepaid = true), listOf(coding), listOf(youtube))
        val later = base.copy(activities = listOf(coding.copy(earn = PointRate(2000))))
        val changes = ConfigTimeline.changesOf(listOf(ConfigVersion(Instant.EPOCH, base), ConfigVersion(at("2026-12-10T10:00"), later)), includeFirst = false)
        assertEquals(1, changes.size)
        assertEquals("coding", changes[0].itemId)
        assertEquals(at("2026-12-10T10:00"), changes[0].since)
        assertNull(ConfigTimeline.versions(emptyList(), base).firstOrNull())
    }
}
