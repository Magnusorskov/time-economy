package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Why a session ended before (or instead of) the time it was asked to stop. */
enum class StopReason { BALANCE_EXHAUSTED, FOCUS_CAP_REACHED, BLACKOUT, LOCKED }

data class GrantKey(val grantId: String, val day: LocalDate)
data class FocusKey(val focusId: String, val occurrenceStart: Instant)

/** Running totals produced by replaying sessions in order. */
data class LedgerState(
    /** Point balance, in milli-points. */
    val points: Long = 0,
    /** Monday of the week [points] belong to (for the weekly reset). */
    val pointsWeek: LocalDate? = null,
    val grantUsed: Map<GrantKey, Long> = emptyMap(),
    val focusUsed: Map<FocusKey, Long> = emptyMap(),
    /** Work time logged per day (by the day each session started). */
    val workByDay: Map<LocalDate, Long> = emptyMap(),
    /** Productive (non-work, point-earning) time logged per day. */
    val productiveByDay: Map<LocalDate, Long> = emptyMap(),
)

/** What one session actually earned or spent once every rule was applied. */
data class Settlement(
    val session: Session,
    /** Calendar day the session counts toward (the day it started). */
    val day: LocalDate,
    val effectiveEnd: Instant,
    /** Set when the session was cut short by a rule; null when it ran to its requested end. */
    val stopReason: StopReason?,
    /** Milli-points added to the balance. */
    val earnedPoints: Long = 0,
    /** Time paid for by each daily grant, in millis. */
    val grantSpend: Map<String, Long> = emptyMap(),
    /** Time paid for with points, in millis. */
    val pointsTimeMillis: Long = 0,
    /** Milli-points spent. */
    val spentPoints: Long = 0,
) {
    val durationMillis: Long get() = Duration.between(session.start, effectiveEnd).toMillis()
}

data class ActiveStatus(
    val session: Session,
    /** Settlement of the session up to now. */
    val soFar: Settlement,
    /** For rewards: when the session must stop, and why. Null for activities. */
    val mustStopAt: Instant?,
    val mustStopReason: StopReason?,
) {
    /** When the 5-minute warning should fire (rewards only). */
    val warnAt: Instant? get() = mustStopAt?.minus(WARNING_LEAD)

    /** True when a reward session has reached its limit and should be stopped now. */
    fun expired(now: Instant): Boolean = mustStopAt != null && !now.isBefore(mustStopAt)

    companion object {
        val WARNING_LEAD: Duration = Duration.ofMinutes(5)
    }
}

data class FocusStatus(val focus: FocusWindow, val occurrence: Interval, val remainingMillis: Long)

/** Progress toward today's unlock: work first (on work days), then productive time. */
data class UnlockStatus(
    val workMillis: Long,
    val workNeededMillis: Long,
    val weekWorkMillis: Long,
    val weekNeededMillis: Long,
    val workDay: Boolean,
    val productiveMillis: Long,
    val productiveNeededMillis: Long,
) {
    /** True when the week's work target is already met, so today needs no work. */
    val weekMet: Boolean get() = weekNeededMillis > 0 && weekWorkMillis >= weekNeededMillis
    val workMet: Boolean get() = !workDay || workMillis >= workNeededMillis || weekMet
    val productiveMet: Boolean get() = productiveMillis >= productiveNeededMillis
    val unlocked: Boolean get() = workMet && productiveMet
    val workLeftMillis: Long get() = if (workMet) 0 else workNeededMillis - workMillis
    val productiveLeftMillis: Long get() = (productiveNeededMillis - productiveMillis).coerceAtLeast(0)
}

data class Snapshot(
    val now: Instant,
    val today: LocalDate,
    val state: LedgerState,
    val settlements: List<Settlement>,
    val active: ActiveStatus?,
    val blackout: Interval?,
    val focus: List<FocusStatus>,
    val unlock: UnlockStatus,
) {
    /** Balance in milli-points. */
    val points: Long get() = state.points
}

/** Why a reward's apps and sites are, or aren't, reachable right now. */
sealed interface Gate {
    data object Open : Gate
    data class Blackout(val endsAt: Instant) : Gate
    data class FocusCapReached(val windowEndsAt: Instant) : Gate
    /** Today's work or productive time isn't done yet. */
    data class Locked(val unlock: UnlockStatus) : Gate
    data object ZeroBalance : Gate
    /** Time is available, but no session for this reward is running. */
    data class NoSession(val spendableMillis: Long) : Gate
}

/**
 * The economy rules. Pure and deterministic: the same config, sessions and clock always give
 * the same balances, so replaying a synced log on any device produces identical results.
 */
class Economy(val config: Config, val zone: ZoneId) {

    fun dayOf(t: Instant): LocalDate = t.atZone(zone).toLocalDate()

    /**
     * Cleans a merged log: one entry per session id (a stopped copy wins over a running one,
     * and the earliest stop wins), sorted by start, and with the single-active-session rule
     * applied so that a session ends no later than the next one starts.
     */
    fun normalize(sessions: Collection<Session>): List<Session> {
        val unique = sessions.groupBy { it.id }.values.map { copies ->
            copies.filter { it.end != null }.minByOrNull { it.end!! } ?: copies.first()
        }
        val sorted = unique.sortedWith(compareBy<Session> { it.start }.thenBy { it.id })
        return sorted.mapIndexed { i, s ->
            val next = sorted.getOrNull(i + 1) ?: return@mapIndexed s
            if (s.end == null || s.end.isAfter(next.start)) s.copy(end = next.start) else s
        }
    }

    /** Replays every session and describes the state at [now]. */
    fun snapshot(sessions: Collection<Session>, now: Instant): Snapshot {
        val normalized = normalize(sessions).filter { !it.start.isAfter(now) }
        var state = LedgerState()
        val settlements = mutableListOf<Settlement>()
        var active: ActiveStatus? = null

        for (s in normalized) {
            state = rollWeek(state, dayOf(s.start))
            if (s.end == null) {
                val (projected, _) = settle(s, now.plus(HORIZON), state)
                val (soFar, after) = settle(s, now, state)
                active = ActiveStatus(
                    session = s,
                    soFar = soFar,
                    mustStopAt = if (s.kind == SessionKind.REWARD) projected.effectiveEnd else null,
                    mustStopReason = if (s.kind == SessionKind.REWARD) projected.stopReason else null,
                )
                state = after
            } else {
                val (settlement, after) = settle(s, s.end, state)
                settlements += settlement
                state = after
            }
        }

        val today = dayOf(now)
        // A session running across Sunday midnight keeps spending last week's points (rule 7).
        if (active == null) state = rollWeek(state, today)
        val focus = config.focusWindows.mapNotNull { f ->
            Windows.containing(f.window, now, zone)?.let { occ ->
                FocusStatus(f, occ, focusRemaining(f, occ, state))
            }
        }
        return Snapshot(now, today, state, settlements, active, blackoutAt(now), focus, unlockStatus(today, state))
    }

    /** Daily grant minutes left today for [grantId]. */
    fun grantRemaining(grantId: String, snapshot: Snapshot): Long {
        val g = config.grants.firstOrNull { it.id == grantId } ?: return 0
        return grantRemaining(g, snapshot.today, snapshot.state)
    }

    /**
     * Millis the given reward could run if a session started at [Snapshot.now]: limited by its
     * grants and the balance at its price, the focus cap, the unlock rules and the next bedtime.
     */
    fun spendable(rewardId: String, snapshot: Snapshot): Long {
        if (snapshot.blackout != null) return 0
        val probe = Session(PROBE_ID, SessionKind.REWARD, rewardId, snapshot.now)
        return settle(probe, snapshot.now.plus(HORIZON), snapshot.state).first.durationMillis
    }

    fun canStartReward(rewardId: String, snapshot: Snapshot): Boolean = spendable(rewardId, snapshot) > 0

    /** Whether [rewardId]'s apps and domains may be used right now. */
    fun gate(rewardId: String, snapshot: Snapshot): Gate {
        val reward = config.reward(rewardId)
        if (reward != null && !reward.hardBlock) return Gate.Open
        return sessionGate(rewardId, snapshot)
    }

    /** Like [gate], but only asks whether a session for [rewardId] is running (ignores hardBlock). */
    fun sessionGate(rewardId: String, snapshot: Snapshot): Gate {
        val active = snapshot.active
        if (active != null && active.session.kind == SessionKind.REWARD &&
            active.session.targetId == rewardId && !active.expired(snapshot.now)
        ) return Gate.Open
        snapshot.blackout?.let { return Gate.Blackout(it.end) }
        val spendable = spendable(rewardId, snapshot)
        if (spendable > 0) return Gate.NoSession(spendable)
        if (snapshot.focus.isEmpty() && !snapshot.unlock.unlocked) return Gate.Locked(snapshot.unlock)
        val exhaustedFocus = snapshot.focus.filter { it.remainingMillis <= 0 }.maxByOrNull { it.occurrence.end }
        return if (exhaustedFocus != null) Gate.FocusCapReached(exhaustedFocus.occurrence.end) else Gate.ZeroBalance
    }

    /** Work and productive progress for [day] given the replayed [state]. */
    fun unlockStatus(day: LocalDate, state: LedgerState): UnlockStatus {
        val rules = config.rules
        val monday = mondayOf(day)
        val weekWork = state.workByDay.filterKeys { !it.isBefore(monday) && !it.isAfter(day) }.values.sum()
        return UnlockStatus(
            workMillis = state.workByDay[day] ?: 0,
            workNeededMillis = rules.workMinutesPerDay * MINUTE,
            weekWorkMillis = weekWork,
            weekNeededMillis = rules.workMinutesPerWeek * MINUTE,
            workDay = day.dayOfWeek in rules.workDays,
            productiveMillis = state.productiveByDay[day] ?: 0,
            productiveNeededMillis = rules.productiveMinutesPerDay * MINUTE,
        )
    }

    // ---- settlement -------------------------------------------------------------------------

    /** Applies the rules to [session] from its start to [requestedEnd]. */
    fun settle(session: Session, requestedEnd: Instant, state: LedgerState): Pair<Settlement, LedgerState> {
        val end = maxOf(requestedEnd, session.start)
        val day = dayOf(session.start)
        return when (session.kind) {
            SessionKind.ACTIVITY -> settleActivity(session, end, day, state)
            SessionKind.REWARD -> settleReward(session, end, day, state)
        }
    }

    private fun settleActivity(
        session: Session,
        end: Instant,
        day: LocalDate,
        state: LedgerState,
    ): Pair<Settlement, LedgerState> {
        val activity = config.activity(session.targetId)
        val duration = Duration.between(session.start, end).toMillis()
        val earned = activity?.earn?.pointsFor(duration) ?: 0

        var next = state.copy(points = state.points + earned)
        if (activity?.work == true) {
            next = next.copy(workByDay = next.workByDay.plus(day, duration))
        } else if (activity?.productive == true) {
            next = next.copy(productiveByDay = next.productiveByDay.plus(day, duration))
        }
        return Settlement(session, day, end, null, earnedPoints = earned) to next
    }

    private fun settleReward(
        session: Session,
        requestedEnd: Instant,
        day: LocalDate,
        state: LedgerState,
    ): Pair<Settlement, LedgerState> {
        val cost = config.reward(session.targetId)?.cost ?: PointRate.ONE
        val grants = eligibleGrants(session.targetId)
        // Time left to run: free grant minutes first, then what the balance buys at this reward's price.
        var balance = saturatingAdd(grants.sumOf { grantRemaining(it, day, state) }, cost.millisFor(state.points))
        val focusUsed = state.focusUsed.toMutableMap()
        var t = session.start
        var reason: StopReason? = null

        while (t.isBefore(requestedEnd)) {
            if (blackoutAt(t) != null) { reason = StopReason.BLACKOUT; break }
            if (balance <= 0) { reason = StopReason.BALANCE_EXHAUSTED; break }

            val inFocus = config.focusWindows.mapNotNull { f ->
                Windows.containing(f.window, t, zone)?.let { f to it }
            }
            // The focus-window break is the one time rewards are allowed before the day is unlocked.
            if (inFocus.isEmpty() && !unlockStatus(dayOf(t), state).unlocked) { reason = StopReason.LOCKED; break }
            val capLeft = inFocus.minOfOrNull { (f, occ) ->
                f.capMinutes * MINUTE - (focusUsed[FocusKey(f.id, occ.start)] ?: 0)
            } ?: Long.MAX_VALUE
            if (capLeft <= 0) { reason = StopReason.FOCUS_CAP_REACHED; break }

            val boundary = nextBoundary(t, requestedEnd)
            val segment = Duration.between(t, boundary).toMillis()
            val step = minOf(segment, balance, capLeft)

            balance -= step
            for ((f, occ) in inFocus) {
                val key = FocusKey(f.id, occ.start)
                focusUsed[key] = (focusUsed[key] ?: 0) + step
            }
            t = t.plusMillis(step)
            if (step < segment) {
                reason = if (balance <= 0) StopReason.BALANCE_EXHAUSTED else StopReason.FOCUS_CAP_REACHED
                break
            }
        }

        // Charge the time used: eligible grants first (narrowest first), then points.
        var toCharge = Duration.between(session.start, t).toMillis()
        val grantUsed = state.grantUsed.toMutableMap()
        val grantSpend = linkedMapOf<String, Long>()
        for (g in grants) {
            if (toCharge == 0L) break
            val take = minOf(toCharge, grantRemaining(g, day, state))
            if (take > 0) {
                grantSpend[g.id] = take
                val key = GrantKey(g.id, day)
                grantUsed[key] = (grantUsed[key] ?: 0) + take
                toCharge -= take
            }
        }
        val spent = cost.pointsFor(toCharge).coerceAtMost(state.points.coerceAtLeast(0))
        val settlement = Settlement(
            session, day, t, reason,
            grantSpend = grantSpend, pointsTimeMillis = toCharge, spentPoints = spent,
        )
        return settlement to state.copy(points = state.points - spent, grantUsed = grantUsed, focusUsed = focusUsed)
    }

    // ---- helpers ----------------------------------------------------------------------------

    /** Grants this reward may draw from, narrowest (fewest eligible rewards) first. */
    fun eligibleGrants(rewardId: String): List<DailyGrant> =
        config.grants.filter { rewardId in it.rewardIds }
            .sortedWith(compareBy<DailyGrant> { it.rewardIds.size }.thenBy { it.id })

    private fun grantRemaining(g: DailyGrant, day: LocalDate, state: LedgerState): Long =
        (g.minutesPerDay * MINUTE - (state.grantUsed[GrantKey(g.id, day)] ?: 0)).coerceAtLeast(0)

    private fun focusRemaining(f: FocusWindow, occ: Interval, state: LedgerState): Long =
        (f.capMinutes * MINUTE - (state.focusUsed[FocusKey(f.id, occ.start)] ?: 0)).coerceAtLeast(0)

    /** The blackout occurrence containing [t], if any (the one ending latest when they overlap). */
    fun blackoutAt(t: Instant): Interval? =
        config.blackouts.mapNotNull { Windows.containing(it.window, t, zone) }.maxByOrNull { it.end }

    /**
     * Next instant after [t] (and no later than [limit]) where a blackout or focus window starts
     * or ends, or a new day begins (the unlock rules are per day).
     */
    private fun nextBoundary(t: Instant, limit: Instant): Instant {
        var next = limit
        val midnight = dayOf(t).plusDays(1).atStartOfDay(zone).toInstant()
        if (midnight.isBefore(next)) next = midnight
        val windows = config.blackouts.map { it.window } + config.focusWindows.map { it.window }
        for (w in windows) {
            for (occ in Windows.occurrences(w, t, limit, zone)) {
                if (occ.start.isAfter(t) && occ.start.isBefore(next)) next = occ.start
                if (occ.end.isAfter(t) && occ.end.isBefore(next)) next = occ.end
            }
        }
        return next
    }

    fun mondayOf(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** With the weekly reset on, the balance starts from zero in each new week. */
    private fun rollWeek(state: LedgerState, day: LocalDate): LedgerState {
        if (!config.rules.weeklyReset) return state
        val week = mondayOf(day)
        return if (state.pointsWeek == week) state else state.copy(points = 0, pointsWeek = week)
    }

    private fun Map<LocalDate, Long>.plus(day: LocalDate, millis: Long) = this + (day to ((this[day] ?: 0) + millis))

    private fun saturatingAdd(a: Long, b: Long): Long = if (b > Long.MAX_VALUE - a) Long.MAX_VALUE else a + b

    companion object {
        const val MINUTE = 60_000L
        /** One point in ledger units. */
        const val POINT = 1_000L
        /** How far ahead to project a running reward session to find when it must stop. */
        val HORIZON: Duration = Duration.ofHours(48)
        private const val PROBE_ID = "~probe"
    }
}
