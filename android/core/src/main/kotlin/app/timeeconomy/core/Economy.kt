package app.timeeconomy.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Why a session ended before (or instead of) the time it was asked to stop. */
enum class StopReason { BALANCE_EXHAUSTED, FOCUS_CAP_REACHED, BLACKOUT }

data class GrantKey(val grantId: String, val day: LocalDate)
data class FocusKey(val focusId: String, val occurrenceStart: Instant)

/** Running totals produced by replaying sessions in order. */
data class LedgerState(
    val poolMillis: Long = 0,
    val grantUsed: Map<GrantKey, Long> = emptyMap(),
    val focusUsed: Map<FocusKey, Long> = emptyMap(),
)

/** What one session actually earned or spent once every rule was applied. */
data class Settlement(
    val session: Session,
    /** Calendar day the session counts toward (the day it started). */
    val day: LocalDate,
    val effectiveEnd: Instant,
    /** Set when the session was cut short by a rule; null when it ran to its requested end. */
    val stopReason: StopReason?,
    val earnedMillis: Long = 0,
    val grantSpend: Map<String, Long> = emptyMap(),
    val poolSpend: Long = 0,
) {
    val durationMillis: Long get() = Duration.between(session.start, effectiveEnd).toMillis()
    val spentMillis: Long get() = grantSpend.values.sum() + poolSpend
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

data class Snapshot(
    val now: Instant,
    val today: LocalDate,
    val state: LedgerState,
    val settlements: List<Settlement>,
    val active: ActiveStatus?,
    val blackout: Interval?,
    val focus: List<FocusStatus>,
) {
    val poolMillis: Long get() = state.poolMillis
}

/** Why a reward's apps and sites are, or aren't, reachable right now. */
sealed interface Gate {
    data object Open : Gate
    data class Blackout(val endsAt: Instant) : Gate
    data class FocusCapReached(val windowEndsAt: Instant) : Gate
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

        val focus = config.focusWindows.mapNotNull { f ->
            Windows.containing(f.window, now, zone)?.let { occ ->
                FocusStatus(f, occ, focusRemaining(f, occ, state))
            }
        }
        return Snapshot(now, dayOf(now), state, settlements, active, blackoutAt(now), focus)
    }

    /** Daily grant minutes left today for [grantId]. */
    fun grantRemaining(grantId: String, snapshot: Snapshot): Long {
        val g = config.grants.firstOrNull { it.id == grantId } ?: return 0
        return grantRemaining(g, snapshot.today, snapshot.state)
    }

    /** Millis the given reward could spend if a session started at [Snapshot.now]. */
    fun spendable(rewardId: String, snapshot: Snapshot): Long {
        if (snapshot.blackout != null) return 0
        val grants = eligibleGrants(rewardId).sumOf { grantRemaining(it, snapshot.today, snapshot.state) }
        val balance = grants + snapshot.state.poolMillis
        val cap = snapshot.focus.minOfOrNull { it.remainingMillis } ?: Long.MAX_VALUE
        return minOf(balance, cap).coerceAtLeast(0)
    }

    fun canStartReward(rewardId: String, snapshot: Snapshot): Boolean = spendable(rewardId, snapshot) > 0

    /** Whether [rewardId]'s apps and domains may be used right now. */
    fun gate(rewardId: String, snapshot: Snapshot): Gate {
        val reward = config.reward(rewardId)
        if (reward != null && !reward.hardBlock) return Gate.Open
        val active = snapshot.active
        if (active != null && active.session.kind == SessionKind.REWARD &&
            active.session.targetId == rewardId && !active.expired(snapshot.now)
        ) return Gate.Open
        snapshot.blackout?.let { return Gate.Blackout(it.end) }
        val spendable = spendable(rewardId, snapshot)
        if (spendable > 0) return Gate.NoSession(spendable)
        val exhaustedFocus = snapshot.focus.filter { it.remainingMillis <= 0 }.maxByOrNull { it.occurrence.end }
        return if (exhaustedFocus != null) Gate.FocusCapReached(exhaustedFocus.occurrence.end) else Gate.ZeroBalance
    }

    // ---- settlement -------------------------------------------------------------------------

    /** Applies the rules to [session] from its start to [requestedEnd]. */
    fun settle(session: Session, requestedEnd: Instant, state: LedgerState): Pair<Settlement, LedgerState> {
        val end = maxOf(requestedEnd, session.start)
        val day = dayOf(session.start)
        return when (session.kind) {
            SessionKind.ACTIVITY -> {
                val rate = config.activity(session.targetId)?.rate
                val earned = rate?.earnedMillis(Duration.between(session.start, end).toMillis()) ?: 0
                Settlement(session, day, end, null, earnedMillis = earned) to
                    state.copy(poolMillis = state.poolMillis + earned)
            }
            SessionKind.REWARD -> settleReward(session, end, day, state)
        }
    }

    private fun settleReward(
        session: Session,
        requestedEnd: Instant,
        day: LocalDate,
        state: LedgerState,
    ): Pair<Settlement, LedgerState> {
        val grants = eligibleGrants(session.targetId)
        var balance = grants.sumOf { grantRemaining(it, day, state) } + state.poolMillis
        val focusUsed = state.focusUsed.toMutableMap()
        var t = session.start
        var reason: StopReason? = null

        while (t.isBefore(requestedEnd)) {
            if (blackoutAt(t) != null) { reason = StopReason.BLACKOUT; break }
            if (balance <= 0) { reason = StopReason.BALANCE_EXHAUSTED; break }

            val inFocus = config.focusWindows.mapNotNull { f ->
                Windows.containing(f.window, t, zone)?.let { f to it }
            }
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

        // Charge the time used: eligible grants first (narrowest first), then the pool.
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
        val poolSpend = toCharge
        val settlement = Settlement(session, day, t, reason, grantSpend = grantSpend, poolSpend = poolSpend)
        return settlement to LedgerState(state.poolMillis - poolSpend, grantUsed, focusUsed)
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

    /** Next instant after [t] (and no later than [limit]) where a blackout or focus window starts or ends. */
    private fun nextBoundary(t: Instant, limit: Instant): Instant {
        var next = limit
        val windows = config.blackouts.map { it.window } + config.focusWindows.map { it.window }
        for (w in windows) {
            for (occ in Windows.occurrences(w, t, limit, zone)) {
                if (occ.start.isAfter(t) && occ.start.isBefore(next)) next = occ.start
                if (occ.end.isAfter(t) && occ.end.isBefore(next)) next = occ.end
            }
        }
        return next
    }

    companion object {
        const val MINUTE = 60_000L
        /** How far ahead to project a running reward session to find when it must stop. */
        val HORIZON: Duration = Duration.ofHours(48)
    }
}
