package app.timeeconomy.data

import app.timeeconomy.core.Activity
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.core.Style
import app.timeeconomy.core.sitesMovedToBrowsing
import app.timeeconomy.core.BlackoutWindow
import app.timeeconomy.core.Config
import app.timeeconomy.core.ConfigTimeline
import app.timeeconomy.core.DailyGrant
import app.timeeconomy.core.Economy
import app.timeeconomy.core.FocusWindow
import app.timeeconomy.core.PointRate
import app.timeeconomy.core.Reward
import app.timeeconomy.core.Rules
import app.timeeconomy.core.Session
import app.timeeconomy.core.SessionKind
import app.timeeconomy.core.Snapshot
import app.timeeconomy.core.TimeWindow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

interface Clock {
    fun now(): Instant
    fun zone(): ZoneId
}

class SystemClock @Inject constructor() : Clock {
    override fun now(): Instant = Instant.now()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

// ---- mapping ------------------------------------------------------------------------------

fun ActivityEntity.toDomain() = Activity(id, name, PointRate(earnMilli), work, archived, countsProductive, Style(position, icon, color))
fun Activity.toEntity() = ActivityEntity(
    id, name, earn.milliPerMinute, work, archived, countsProductive, style.position, style.icon, style.color,
)

fun RewardEntity.toDomain() = Reward(id, name, packages, domains, hardBlock, archived, PointRate(costMilli), Style(position, icon, color))
fun Reward.toEntity() = RewardEntity(
    id, name, packages, domains, hardBlock, archived, cost.milliPerMinute, style.position, style.icon, style.color,
)

/** "m,m,m,m,m,m,m" (Mon..Sun) -> minutes per weekday; null when blank or malformed. */
fun parseWeek(text: String): Map<DayOfWeek, Int>? {
    val parts = text.split(",").map { it.trim().toIntOrNull() ?: return null }
    if (parts.size != 7) return null
    return DayOfWeek.entries.zip(parts).filter { it.second > 0 }.toMap()
}

fun Map<DayOfWeek, Int>.toWeekText(): String = DayOfWeek.entries.joinToString(",") { (this[it] ?: 0).toString() }

fun RulesEntity?.toDomain(): Rules = if (this == null) Rules(prepaid = true) else Rules(
    workMinutes = parseWeek(workMinutes) ?: if (workMinutesPerDay > 0) {
        Rules.sameEveryDay(workMinutesPerDay, workDays.mapNotNull { it.toIntOrNull()?.let(DayOfWeek::of) }.toSet())
    } else emptyMap(),
    weekAMonday = weekAMonday?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    workMinutesB = parseWeek(workMinutesB) ?: emptyMap(),
    productiveMinutesPerDay = productiveMinutesPerDay,
    weeklyReset = weeklyReset,
    breakMinutes = breakMinutes,
    // Reward time is always bought upfront in the app and metered while the reward is in front.
    prepaid = true,
)

fun Rules.toEntity() = RulesEntity(
    workMinutes = workMinutes.toWeekText(),
    workMinutesB = workMinutesB.toWeekText(),
    weekAMonday = weekAMonday?.toString(),
    productiveMinutesPerDay = productiveMinutesPerDay,
    weeklyReset = weeklyReset,
    breakMinutes = breakMinutes,
)

fun GrantEntity.toDomain() = DailyGrant(id, name, minutesPerDay, rewardIds)
fun DailyGrant.toEntity() = GrantEntity(id, name, minutesPerDay, rewardIds)

fun WindowEntity.toTimeWindow() = TimeWindow(
    LocalTime.ofSecondOfDay(startMinute * 60L),
    LocalTime.ofSecondOfDay(endMinute * 60L),
    days.mapNotNull { it.toIntOrNull()?.let(DayOfWeek::of) }.toSet(),
)

fun SessionEntity.toDomain() = Session(
    id, SessionKind.valueOf(kind), targetId,
    Instant.ofEpochMilli(startMillis), endMillis?.let(Instant::ofEpochMilli), minutes, deleted,
    pausedMillis, pausedAt?.let(Instant::ofEpochMilli),
)

private fun Session.toEntity() =
    SessionEntity(
        id, kind.name, targetId, start.toEpochMilli(), end?.toEpochMilli(), minutes = minutes, deleted = deleted,
        pausedMillis = pausedMillis, pausedAt = pausedAt?.toEpochMilli(),
    )

// ---- repositories -------------------------------------------------------------------------

@Singleton
class ConfigRepository @Inject constructor(private val dao: ConfigDao, private val events: EventLog) {

    val windows: Flow<List<WindowEntity>> = dao.windows()

    val rules: Flow<Rules> = dao.rules().map { it.toDomain() }

    val config: Flow<Config> = combine(dao.activities(), dao.rewards(), dao.grants(), dao.windows(), rules) { a, r, g, w, rules ->
        Config(
            rules = rules,
            activities = a.map { it.toDomain() },
            rewards = r.map { it.toDomain() },
            grants = g.map { it.toDomain() },
            blackouts = w.filter { it.type == WindowType.BLACKOUT }.map { BlackoutWindow(it.id, it.toTimeWindow()) },
            focusWindows = w.filter { it.type == WindowType.FOCUS }
                .map { FocusWindow(it.id, it.toTimeWindow(), it.capMinutes) },
        )
    }

    suspend fun save(activity: Activity) = dao.upsert(activity.toEntity())
    suspend fun save(reward: Reward) = dao.upsert(reward.toEntity())

    /** Saves [activities] in this order (long-press drag). */
    suspend fun reorderActivities(activities: List<Activity>) =
        activities.forEachIndexed { i, a -> if (a.style.position != i) save(a.copy(style = a.style.copy(position = i))) }

    suspend fun reorderRewards(rewards: List<Reward>) =
        rewards.forEachIndexed { i, r -> if (r.style.position != i) save(r.copy(style = r.style.copy(position = i))) }

    /** Saves the order of a long-press drag; ids not given keep their place after these. */
    suspend fun reorderActivityIds(ids: List<String>) {
        val all = config.first().activities.filter { !it.archived }
        reorderActivities(ids.mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { it.id !in ids })
    }

    suspend fun reorderRewardIds(ids: List<String>) {
        val all = config.first().rewards.filter { !it.archived }
        reorderRewards(ids.mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { it.id !in ids })
    }

    /** Websites belong only to Browsing; moves any left on other rewards (older setups or synced in). */
    suspend fun moveSitesToBrowsing() = config.first().sitesMovedToBrowsing().forEach { save(it) }
    suspend fun save(grant: DailyGrant) = dao.upsert(grant.toEntity())
    suspend fun save(rules: Rules) {
        dao.upsert(rules.toEntity())
        events.log(
            EventLog.Type.RULES_CHANGED,
            detail = mapOf(
                "workMinutes" to rules.workMinutes.toWeekText(),
                "workMinutesB" to rules.workMinutesB.toWeekText(),
                "weekAMonday" to rules.weekAMonday?.toString(),
                "productiveMinutesPerDay" to rules.productiveMinutesPerDay,
                "weeklyReset" to rules.weeklyReset,
            ),
        )
    }
    suspend fun save(window: WindowEntity) = dao.upsert(window.copy(dirty = true, updatedAt = System.currentTimeMillis()))
    suspend fun deleteGrant(id: String) = dao.deleteGrant(id, System.currentTimeMillis())
    suspend fun deleteWindow(id: String) = dao.deleteWindow(id, System.currentTimeMillis())

    /** First-run examples so the dashboard isn't empty. */
    suspend fun seedIfEmpty() {
        seedRulesIfMissing()
        if (dao.activityCount() > 1) return
        // Fixed ids, so the examples created on each device merge into one set when synced.
        save(Activity(seedId("coding"), "Coding", PointRate(1000)))
        save(Activity(seedId("studying"), "Studying", PointRate(2000)))
        val yt = Reward(seedId("youtube"), "YouTube", setOf("com.google.android.youtube"), cost = PointRate(3000))
        val reddit = Reward(seedId("reddit"), "Reddit", setOf("com.reddit.frontpage"), cost = PointRate(3000))
        val reading = Reward(seedId("reading"), "Reading", hardBlock = false, cost = PointRate(1000))
        listOf(yt, reddit, reading).forEach { save(it) }
        save(DailyGrant(seedId("reading-grant"), "Reading time", 30, setOf(reading.id)))
    }

    /**
     * Magnus's rules (7.5 h work a weekday unless 37 h are done this week, then 30 productive
     * minutes; points expire each Monday), plus a Work activity to log work with.
     */
    private suspend fun seedRulesIfMissing() {
        // Browsing: one session unlocks every blocked website, on the phone and the Mac.
        if (dao.rewardDirty(BROWSING_REWARD_ID) == null) {
            save(Reward(BROWSING_REWARD_ID, "Browsing", domains = setOf("youtube.com", "youtu.be", "reddit.com"), cost = PointRate(3000)))
        }
        if (dao.rulesNow() != null) return
        save(Rules(workMinutes = Rules.sameEveryDay(450), productiveMinutesPerDay = 30, weeklyReset = true, breakMinutes = 30))
        save(Activity(seedId("work"), "Work", PointRate(0), work = true))
    }
}

@Singleton
class SessionRepository @Inject constructor(
    private val dao: SessionDao,
    private val clock: Clock,
) {
    val sessions: Flow<List<Session>> = dao.all().map { list -> list.map { it.toDomain() } }

    /** Starts a session; any running session (activity or reward) is stopped first. */
    suspend fun start(kind: SessionKind, targetId: String): Session {
        val session = Session(newId(), kind, targetId, clock.now())
        dao.startExclusive(session.toEntity())
        dao.dropShortActivities()
        return session
    }

    /**
     * Starts a session that another device (the watch) already started, keeping its id and start
     * time. Returns false if that id is known already, so a resent event is only counted once.
     */
    suspend fun startRemote(id: String, kind: SessionKind, targetId: String, at: Instant): Boolean {
        if (dao.byId(id) != null) return false
        val now = clock.now()
        // Never start in the future, and never before a session that is already running.
        val runningStart = dao.running()?.startMillis?.let(Instant::ofEpochMilli)
        val start = listOfNotNull(minOf(at, now), runningStart).max()
        dao.startExclusive(Session(id, kind, targetId, start).toEntity())
        dao.dropShortActivities()
        return true
    }

    /** Stops the running session at [at], but never before it started or after now. */
    suspend fun stopRunningAt(at: Instant) {
        val running = dao.running() ?: return
        dao.unlinkBreaks(running.id)
        val end = maxOf(minOf(at, clock.now()), Instant.ofEpochMilli(running.startMillis))
        dao.stopRunning(end.toEpochMilli())
        dao.dropShortActivities()
    }

    /** Stops whatever runs because the user said so (a break won't start it again). */
    suspend fun stopRunning(at: Instant = clock.now()) {
        dao.running()?.let { dao.unlinkBreaks(it.id) }
        dao.stopRunning(at.toEpochMilli())
        dao.dropShortActivities()
    }

    /** Deletes a session (rule 18). It syncs, so other devices drop it too. */
    suspend fun delete(id: String) = dao.delete(id)

    /** Records buying [minutes] of a reward. Doesn't touch the running session. */
    suspend fun buy(rewardId: String, minutes: Int, id: String = newId(), at: Instant = clock.now()): Boolean {
        if (dao.byId(id) != null) return false
        val now = minOf(at, clock.now())
        dao.insert(Session(id, SessionKind.PURCHASE, rewardId, now, now, minutes).toEntity())
        return true
    }

    /** Developer tool (debug builds): [points] whole test points now. Stays on this device. */
    suspend fun addTestPoints(points: Int) {
        val now = clock.now()
        dao.insert(Session(newId(), SessionKind.BONUS, "test", now, now, points).toEntity().copy(syncedAt = now.toEpochMilli()))
    }

    /**
     * Starts a work break now for [minutes] (rule 20). A running activity is paused for it and
     * carries on when it ends (see [app.timeeconomy.core.BreakResume]). Returns the break's id.
     */
    suspend fun startBreak(minutes: Int): String {
        val now = clock.now()
        val running = dao.running()?.takeIf { it.kind == SessionKind.ACTIVITY.name && it.pausedAt == null }
        if (running != null) dao.pause(maxOf(now.toEpochMilli(), running.startMillis))
        val id = newId()
        val target = running?.id ?: app.timeeconomy.core.BreakResume.NO_TARGET
        dao.insert(Session(id, SessionKind.BREAK, target, now, now.plusSeconds(minutes * 60L)).toEntity())
        return id
    }

    /** Resumes [sessionId] at [at] when it's still the paused running session (a break ended). */
    suspend fun resumeAfterBreak(sessionId: String, at: Instant) {
        val running = dao.running() ?: return
        if (running.id != sessionId) return
        dao.resume(maxOf(at.toEpochMilli(), running.pausedAt ?: return))
    }

    /** All sessions as they are now. */
    suspend fun all(): List<Session> = dao.all().first().map { it.toDomain() }

    suspend fun endBreak() = dao.endBreaks(clock.now().toEpochMilli())

    /**
     * Takes the days [from] to [through] off (rule 22): no work is needed on them. [why] is
     * [app.timeeconomy.core.DayOff.SICK] or HOLIDAY. Days already off are left as they are.
     */
    suspend fun takeDaysOff(from: LocalDate, through: LocalDate, why: String) {
        val zone = clock.zone()
        val start = from.atStartOfDay(zone).toInstant()
        val end = through.plusDays(1).atStartOfDay(zone).toInstant()
        if (end <= start) return
        dao.insert(Session(newId(), SessionKind.DAY_OFF, why, start, end).toEntity())
    }

    /**
     * Adds today's work from [start] to [end] that ran without the timer (rule 23): it counts as
     * work time and earns nothing. [startMinuteOfDay] is today's workday start (minutes since
     * midnight), or null when none is set. Returns what's wrong instead when it can't be added.
     */
    suspend fun logWork(config: app.timeeconomy.core.Config, start: Instant, end: Instant, startMinuteOfDay: Int?): app.timeeconomy.core.WorkLog.Problem? {
        val now = clock.now()
        val sessions = dao.all().first().map { it.toDomain() }
        app.timeeconomy.core.WorkLog.check(start, end, now, clock.zone(), startMinuteOfDay, config, sessions)?.let { return it }
        val session = app.timeeconomy.core.WorkLog.session(newId(), config, start, end) ?: return app.timeeconomy.core.WorkLog.Problem.NO_WORK
        dao.insert(session.toEntity())
        return null
    }

    /** Cancels every day off that covers [day] (a range is cancelled as a whole). */
    suspend fun cancelDayOff(day: LocalDate) {
        val zone = clock.zone()
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        dao.daysOffEndingAfter(dayStart).filter { it.startMillis <= dayStart }.forEach { dao.delete(it.id) }
    }

    suspend fun stop(id: String, at: Instant) {
        dao.stop(id, at.toEpochMilli())
        dao.dropShortActivities()
    }

    suspend fun running(): Session? = dao.running()?.toDomain()

    /** Pauses the running activity at [at] (never in the future): it stops earning until resumed. */
    suspend fun pause(at: Instant = clock.now()) {
        val running = dao.running() ?: return
        dao.pause(maxOf(minOf(at, clock.now()).toEpochMilli(), running.startMillis))
    }

    /** Resumes the paused activity at [at]: the timer carries on from where it was. */
    suspend fun resume(at: Instant = clock.now()) {
        val running = dao.running() ?: return
        dao.resume(maxOf(minOf(at, clock.now()).toEpochMilli(), running.pausedAt ?: return))
    }

    suspend fun hasRunning(): Boolean = dao.running() != null
}

/**
 * Live economy state: replays config + sessions through the core rules once a second.
 * App-wide singleton so the UI, the timer service and (M2) the blocker all see the same numbers.
 */
@Singleton
class EconomyRepository @Inject constructor(
    configRepository: ConfigRepository,
    sessionRepository: SessionRepository,
    private val clock: Clock,
    appScope: CoroutineScope,
    configHistory: ConfigHistory,
    sharedHistory: app.timeeconomy.data.sync.SharedHistory,
) {
    private val ticker: Flow<Instant> = flow {
        while (true) {
            emit(clock.now())
            delay(1_000)
        }
    }

    data class Live(val economy: Economy, val snapshot: Snapshot)

    /** The settings, recorded in [ConfigHistory] whenever they change. */
    private val config = configRepository.config.distinctUntilChanged().onEach { configHistory.record(it) }

    /**
     * The settings and their history: the history all devices share once it has been pulled
     * (so every device shows the same balance), else this device's own.
     */
    private val economy: Flow<Economy> = combine(config, configHistory.versions, sharedHistory.changes) { c, own, shared ->
        Economy(c, clock.zone(), ConfigTimeline.versions(shared, c).ifEmpty { own })
    }

    val live: StateFlow<Live?> = combine(economy, sessionRepository.sessions, ticker) { economy, s, now ->
        Live(economy, economy.snapshot(s, now))
    }.stateIn(appScope, SharingStarted.Eagerly, null)
}

fun newId(): String = UUID.randomUUID().toString()

private fun seedId(name: String): String = UUID.nameUUIDFromBytes("time-economy-seed:$name".toByteArray()).toString()
