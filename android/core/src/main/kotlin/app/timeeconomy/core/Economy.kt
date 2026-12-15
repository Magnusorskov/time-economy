package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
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
    /** Prepaid reward time bought and not used yet, per reward id, in millis. */
    val credit: Map<String, Long> = emptyMap(),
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
    /** Prepaid time added by a purchase, in millis. */
    val purchasedMillis: Long = 0,
) {
    /** Time the session ran, pauses left out. */
    val durationMillis: Long get() = session.activeMillis(effectiveEnd)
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
    /** Work logged today. */
    val workMillis: Long,
    /** Work still needed today: today's hours minus extra work from earlier days this week. */
    val workNeededMillis: Long,
    /** Today's hours as set in the rules. */
    val dayTargetMillis: Long,
    val productiveMillis: Long,
    val productiveNeededMillis: Long,
    /** Why today is a day off ([DayOff]), or null on a normal day (rule 22). */
    val dayOff: String? = null,
) {
    val workDay: Boolean get() = dayTargetMillis > 0
    /** Today's work is already covered by extra work earlier in the week. */
    val coveredByEarlierWork: Boolean get() = workDay && workNeededMillis <= 0
    val workMet: Boolean get() = workMillis >= workNeededMillis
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
    /** The work break running now, if any (rule 20). */
    val onBreak: Interval? = null,
    /** Whether a work break was already taken today. */
    val breakTakenToday: Boolean = false,
    /** Every work break in the log, so questions about this snapshot see them. */
    val breaks: List<Interval> = emptyList(),
    /** Every day off in the log and why ([DayOff]), past and planned (rule 22). */
    val daysOff: Map<LocalDate, String> = emptyMap(),
) {
    /** Balance in milli-points. */
    val points: Long get() = state.points

    /** Prepaid time left for [rewardId], in millis. */
    fun credit(rewardId: String): Long = state.credit[rewardId] ?: 0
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
    /** Prepaid mode: no bought time left, but up to [buyableMillis] can be bought now. */
    data class NeedsPurchase(val buyableMillis: Long) : Gate
}

/** The settings as they were from [since] until the next version (rule 16). */
data class ConfigVersion(val since: Instant, val config: Config)

/**
 * The economy rules. Pure and deterministic: the same config, sessions and clock always give
 * the same balances, so replaying a synced log on any device produces identical results.
 *
 * @param history earlier settings, oldest first. Finished sessions and purchases are settled with
 *   the settings in force when they started, so a later edit never rewrites the past (rule 16).
 *   Empty = [config] has always applied.
 */
class Economy(
    val config: Config,
    val zone: ZoneId,
    val history: List<ConfigVersion> = emptyList(),
    /** Work breaks taken (rule 20), from the session log; filled in by [snapshot]. */
    val breaks: List<Interval> = emptyList(),
    /** Days off (rule 22) and why ([DayOff]), from the session log; filled in by [snapshot]. */
    val daysOff: Map<LocalDate, String> = emptyMap(),
) {

    private val past = HashMap<Config, Economy>()

    /** The economy with the settings in force at [t]. */
    private fun at(t: Instant): Economy {
        val version = history.lastOrNull { !it.since.isAfter(t) } ?: return this
        if (version.config == config) return this
        return past.getOrPut(version.config) { Economy(version.config.withItemsFrom(config), zone, breaks = breaks, daysOff = daysOff) }
    }

    fun dayOf(t: Instant): LocalDate = t.atZone(zone).toLocalDate()

    /**
     * Cleans a merged log: one entry per session id (a stopped copy wins over a running one,
     * and the earliest stop wins), sorted by start, and with the single-active-session rule
     * applied so that a session ends no later than the next one starts.
     */
    fun normalize(sessions: Collection<Session>): List<Session> {
        // A deleted copy wins, so a deletion synced from any device removes the session. Only
        // earning (activities and test points) can be deleted (rule 18): spending stays, so a
        // deletion never refunds points.
        val unique = sessions.groupBy { it.id }.values
            .filter { copies -> copies.none { it.deleted && (it.kind == SessionKind.ACTIVITY || it.kind == SessionKind.BONUS || it.kind == SessionKind.DAY_OFF || it.kind == SessionKind.LOGGED_WORK) } }.map { copies ->
            val chosen = copies.filter { it.end != null }.minByOrNull { it.end!! } ?: copies.first()
            copies.fold(chosen) { merged, c -> merged.withPauseOf(c) }
        }
        val order = compareBy<Session> { it.start }.thenBy { it.id }
        // Purchases are instant, and breaks and logged work run alongside sessions (logged work
        // is checked for overlaps when it's added): none of them takes part in the
        // single-active-session rule.
        val purchases = unique.filter { it.kind == SessionKind.PURCHASE || it.kind == SessionKind.BONUS }.map { it.copy(end = it.start) }
        val breaks = unique.filter { (it.kind == SessionKind.BREAK || it.kind == SessionKind.DAY_OFF || it.kind == SessionKind.LOGGED_WORK) && it.end != null }
        val timed = unique.filter { it.kind == SessionKind.ACTIVITY || it.kind == SessionKind.REWARD }.sortedWith(order)
        val trimmed = timed.mapIndexed { i, s ->
            val next = timed.getOrNull(i + 1) ?: return@mapIndexed s
            if (s.end == null || s.end.isAfter(next.start)) s.copy(end = next.start) else s
        }
        return (trimmed + purchases + breaks).sortedWith(order)
    }

    /** Replays every session and describes the state at [now]. */
    fun snapshot(sessions: Collection<Session>, nowPrecise: Instant): Snapshot {
        // Everything is counted in whole milliseconds; a clock with finer precision would leave
        // sub-millisecond gaps that the settlement loop can never step over.
        val now = nowPrecise.truncatedTo(ChronoUnit.MILLIS)
        val taken = normalize(sessions).filter { it.kind == SessionKind.BREAK && !it.start.isAfter(now) }
            .map { Interval(it.start, it.end!!) }
        val off = daysOffIn(sessions)
        if (taken != breaks || off != daysOff) return Economy(config, zone, history, taken, off).snapshot(sessions, nowPrecise)
        // A running reward is settled last, so time bought while it runs counts for it. A running
        // activity is settled before purchases made while it runs, so its points can pay for them.
        val all = normalize(sessions).filter { !it.start.isAfter(now) && it.kind != SessionKind.DAY_OFF }
        val running = all.firstOrNull { it.end == null }
        val normalized = if (running?.kind == SessionKind.ACTIVITY) {
            all.filter { it.end != null && it.start.isBefore(running.start) } + running +
                all.filter { it.end != null && !it.start.isBefore(running.start) }
        } else {
            all.sortedBy { if (it.end == null) 1 else 0 }
        }
        var state = LedgerState()
        val settlements = mutableListOf<Settlement>()
        var active: ActiveStatus? = null
        var last: Instant? = null

        for (s in normalized) {
            // Finished sessions use the settings of their time; the running one uses today's.
            val e = if (s.end == null) this else at(s.start)
            last?.let { from -> state = e.refundAtSleep(from, s.start, state, settlements) }
            last = s.start
            state = e.rollWeek(state, dayOf(s.start))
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
                val (settlement, after) = e.settle(s, s.end, state)
                settlements += settlement
                state = after
            }
        }

        last?.let { from -> state = refundAtSleep(from, now, state, settlements) }
        val today = dayOf(now)
        // A session running across Sunday midnight keeps spending last week's points (rule 7).
        if (active == null) state = rollWeek(state, today)
        val focus = config.focusWindows.mapNotNull { f ->
            Windows.containing(f.window, now, zone)?.let { occ ->
                FocusStatus(f, occ, focusRemaining(f, occ, state))
            }
        }
        val settled = settlements.filter { it.session.kind != SessionKind.BREAK && it.session.kind != SessionKind.DAY_OFF }
        return Snapshot(
            now, today, state, settled, active, blackoutAt(now), focus, unlockStatus(today, state),
            onBreak = breakAt(now), breakTakenToday = breaks.any { dayOf(it.start) == today }, breaks = breaks,
            daysOff = daysOff,
        )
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
    /** Every day covered by a day off in [sessions] (rule 22), past and planned, and why. */
    fun daysOffIn(sessions: Collection<Session>): Map<LocalDate, String> =
        normalize(sessions).filter { it.kind == SessionKind.DAY_OFF }.flatMap { s ->
            val first = dayOf(s.start)
            val last = dayOf(s.end!!).minusDays(1)
            generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.take(366).map { it to s.targetId }.toList()
        }.toMap()

    /** Work needed on [day]: none on a day off (rule 22). */
    fun workTarget(day: LocalDate): Long = if (day in daysOff) 0L else config.rules.workMinutesOn(day) * MINUTE

    /** This economy with [snapshot]'s work breaks, for questions about that snapshot. */
    private fun with(snapshot: Snapshot): Economy =
        if (snapshot.breaks == breaks && snapshot.daysOff == daysOff) this else Economy(config, zone, history, snapshot.breaks, snapshot.daysOff)

    fun spendable(rewardId: String, snapshot: Snapshot): Long {
        if (snapshot.breaks != breaks || snapshot.daysOff != daysOff) return with(snapshot).spendable(rewardId, snapshot)
        if (snapshot.blackout != null) return 0
        val probe = Session(PROBE_ID, SessionKind.REWARD, rewardId, snapshot.now)
        return settle(probe, snapshot.now.plus(HORIZON), snapshot.state).first.durationMillis
    }

    /**
     * Prepaid mode: how much time of [rewardId] can be bought right now, in whole minutes (as
     * millis). Limited by the balance at the reward's price, and so that bought time plus free
     * grant time never runs past the next bedtime or the current focus window's cap.
     */
    fun buyable(rewardId: String, snapshot: Snapshot): Long = with(snapshot).maxPurchase(rewardId, snapshot.now, snapshot.state)

    fun canStartReward(rewardId: String, snapshot: Snapshot): Boolean = spendable(rewardId, snapshot) > 0

    /** Whether [rewardId]'s apps and domains may be used right now. */
    fun gate(rewardId: String, snapshot: Snapshot): Gate {
        val reward = config.reward(rewardId)
        if (reward != null && !reward.hardBlock) return Gate.Open
        return sessionGate(rewardId, snapshot)
    }

    /** Like [gate], but only asks whether a session for [rewardId] is running (ignores hardBlock). */
    fun sessionGate(rewardId: String, snapshot: Snapshot): Gate {
        if (snapshot.breaks != breaks || snapshot.daysOff != daysOff) return with(snapshot).sessionGate(rewardId, snapshot)
        val active = snapshot.active
        if (active != null && active.session.kind == SessionKind.REWARD &&
            active.session.targetId == rewardId && !active.expired(snapshot.now)
        ) return Gate.Open
        snapshot.blackout?.let { return Gate.Blackout(it.end) }
        val spendable = spendable(rewardId, snapshot)
        if (spendable > 0) return Gate.NoSession(spendable)
        if (snapshot.focus.isEmpty() && snapshot.onBreak == null && !snapshot.unlock.unlocked) return Gate.Locked(snapshot.unlock)
        val exhaustedFocus = snapshot.focus.filter { it.remainingMillis <= 0 }.maxByOrNull { it.occurrence.end }
        if (exhaustedFocus != null) return Gate.FocusCapReached(exhaustedFocus.occurrence.end)
        if (config.rules.prepaid) {
            val buyable = buyable(rewardId, snapshot)
            if (buyable > 0) return Gate.NeedsPurchase(buyable)
        }
        return Gate.ZeroBalance
    }

    /** Work and productive progress for [day] given the replayed [state]. */
    fun unlockStatus(day: LocalDate, state: LedgerState): UnlockStatus {
        val rules = config.rules
        // Extra work earlier this week (net of any shortfall) lowers today's need (rule 12).
        var surplus = 0L
        var d = mondayOf(day)
        while (d.isBefore(day)) {
            surplus += (state.workByDay[d] ?: 0) - workTarget(d)
            d = d.plusDays(1)
        }
        val target = workTarget(day)
        return UnlockStatus(
            workMillis = state.workByDay[day] ?: 0,
            workNeededMillis = (target - surplus.coerceAtLeast(0)).coerceAtLeast(0),
            dayTargetMillis = target,
            productiveMillis = state.productiveByDay[day] ?: 0,
            productiveNeededMillis = rules.productiveMinutesPerDay * MINUTE,
            dayOff = daysOff[day],
        )
    }

    // ---- settlement -------------------------------------------------------------------------

    /** Applies the rules to [session] from its start to [requestedEnd]. */
    fun settle(precise: Session, requestedEnd: Instant, state: LedgerState): Pair<Settlement, LedgerState> {
        val session = precise.copy(
            start = precise.start.truncatedTo(ChronoUnit.MILLIS),
            end = precise.end?.truncatedTo(ChronoUnit.MILLIS),
        )
        val end = maxOf(requestedEnd.truncatedTo(ChronoUnit.MILLIS), session.start)
        val day = dayOf(session.start)
        return when (session.kind) {
            SessionKind.ACTIVITY -> settleActivity(session, end, day, state)
            SessionKind.LOGGED_WORK -> settleActivity(session, end, day, state, earns = false)
            SessionKind.REWARD -> settleReward(session, end, day, state)
            SessionKind.PURCHASE -> settlePurchase(session, day, state)
            SessionKind.BREAK, SessionKind.DAY_OFF -> Settlement(session, day, session.end ?: session.start, null) to state
            SessionKind.BONUS -> {
                val points = session.minutes.coerceAtLeast(0) * 1000L
                Settlement(session, day, session.start, null, earnedPoints = points) to state.copy(points = state.points + points)
            }
        }
    }

    /** Buys prepaid time: never more than [maxPurchase] allows at that moment (rule 15). */
    private fun settlePurchase(session: Session, day: LocalDate, state: LedgerState): Pair<Settlement, LedgerState> {
        val reward = config.reward(session.targetId)
        if (!config.rules.prepaid || reward == null) return Settlement(session, day, session.start, null) to state
        val bought = minOf(session.minutes.coerceAtLeast(0) * MINUTE, maxPurchase(reward.id, session.start, state))
        val cost = reward.cost.pointsFor(bought)
        val credit = state.credit + (reward.id to ((state.credit[reward.id] ?: 0) + bought))
        val settlement = Settlement(session, day, session.start, null, spentPoints = cost, purchasedMillis = bought)
        return settlement to state.copy(points = state.points - cost, credit = credit)
    }

    /**
     * Bought time not used by the time sleep starts is handed back as points (rule 15): for each
     * sleep start in (from, to], every reward's whole unused minutes are refunded at its price.
     * Adds a refund entry to [settlements] for each.
     */
    private fun refundAtSleep(from: Instant, to: Instant, state: LedgerState, settlements: MutableList<Settlement>): LedgerState {
        if (state.credit.values.none { it >= MINUTE }) return state
        val starts = config.blackouts.flatMap { Windows.occurrences(it.window, from, to.plusMillis(1), zone) }
            .map { it.start }.filter { it.isAfter(from) && !it.isAfter(to) }.distinct().sorted()
        val bed = starts.firstOrNull() ?: return state
        var points = state.points
        val credit = state.credit.toMutableMap()
        for ((rewardId, millis) in state.credit) {
            val reward = config.reward(rewardId)
            val whole = millis / MINUTE * MINUTE
            if (whole <= 0) continue
            val back = reward?.cost?.pointsFor(whole) ?: 0
            points += back
            credit[rewardId] = millis - whole
            settlements += Settlement(
                Session("refund-$rewardId-${bed.toEpochMilli()}", SessionKind.PURCHASE, rewardId, bed, bed),
                dayOf(bed), bed, StopReason.BLACKOUT, earnedPoints = back, purchasedMillis = -whole,
            )
        }
        return state.copy(points = points, credit = credit)
    }

    private fun maxPurchase(rewardId: String, t: Instant, state: LedgerState): Long {
        val reward = config.reward(rewardId) ?: return 0
        // Bought time always costs points (a free reward needs no buying).
        if (!config.rules.prepaid || reward.cost.milliPerMinute <= 0 || blackoutAt(t) != null) return 0
        val day = dayOf(t)
        val inFocus = config.focusWindows.mapNotNull { f -> Windows.containing(f.window, t, zone)?.let { f to it } }
        val onBreak = breakAt(t)
        val locked = !unlockStatus(day, state).unlocked
        if (inFocus.isEmpty() && onBreak == null && locked) return 0
        val bought = state.credit[rewardId] ?: 0
        val have = bought + eligibleGrants(rewardId).sumOf { grantRemaining(it, day, state) }
        var room = reward.cost.millisFor(state.points)
        // Daily minutes don't count here: unused bought time is refunded at sleep anyway.
        nextBlackoutStart(t)?.let { bed -> room = minOf(room, Duration.between(t, bed).toMillis() - bought) }
        inFocus.minOfOrNull { (f, occ) -> f.capMinutes * MINUTE - (state.focusUsed[FocusKey(f.id, occ.start)] ?: 0) }
            ?.let { cap -> room = minOf(room, cap - have) }
        // No cap by the break's end: a break can be ended early, which must not undo a purchase
        // made during it. Time left over stays bought (and is refunded at sleep).
        return (room.coerceAtLeast(0) / MINUTE) * MINUTE
    }

    /** Start of the next blackout after [t], within [HORIZON]. */
    private fun nextBlackoutStart(t: Instant): Instant? =
        config.blackouts.flatMap { Windows.occurrences(it.window, t, t.plus(HORIZON), zone) }
            .map { it.start }.filter { it.isAfter(t) }.minOrNull()

    private fun settleActivity(
        session: Session,
        end: Instant,
        day: LocalDate,
        state: LedgerState,
        /** False for logged work (rule 23): it counts as work time but earns nothing. */
        earns: Boolean = true,
    ): Pair<Settlement, LedgerState> {
        val activity = config.activity(session.targetId)
        // Paused time earns nothing and isn't logged as work or productive time.
        val duration = session.activeMillis(end)
        // Points come in whole numbers, per full minute (rule 17).
        val earned = if (!earns) 0 else activity?.earn?.pointsFor(duration / MINUTE * MINUTE)?.let { it / 1000 * 1000 } ?: 0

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
        val prepaid = config.rules.prepaid
        val paidTime = if (prepaid) state.credit[session.targetId] ?: 0 else cost.millisFor(state.points)
        var balance = saturatingAdd(grants.sumOf { grantRemaining(it, day, state) }, paidTime)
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
            if (inFocus.isEmpty() && breakAt(t) == null && !unlockStatus(dayOf(t), state).unlocked) { reason = StopReason.LOCKED; break }
            val capLeft = inFocus.minOfOrNull { (f, occ) ->
                f.capMinutes * MINUTE - (focusUsed[FocusKey(f.id, occ.start)] ?: 0)
            } ?: Long.MAX_VALUE
            if (capLeft <= 0) { reason = StopReason.FOCUS_CAP_REACHED; break }

            val boundary = nextBoundary(t, requestedEnd)
            val segment = Duration.between(t, boundary).toMillis()
            if (segment <= 0) {
                // Less than a millisecond to the boundary: jump to it rather than loop forever.
                t = boundary
                continue
            }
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
        if (prepaid) {
            // Bought time was paid for at purchase; using it costs no more points.
            val left = ((state.credit[session.targetId] ?: 0) - toCharge).coerceAtLeast(0)
            val settlement = Settlement(session, day, t, reason, grantSpend = grantSpend, pointsTimeMillis = toCharge)
            return settlement to state.copy(credit = state.credit + (session.targetId to left), grantUsed = grantUsed, focusUsed = focusUsed)
        }
        val spent = cost.pointsFor(toCharge).coerceAtMost(state.points.coerceAtLeast(0))
        val settlement = Settlement(
            session, day, t, reason,
            grantSpend = grantSpend, pointsTimeMillis = toCharge, spentPoints = spent,
        )
        return settlement to state.copy(points = state.points - spent, grantUsed = grantUsed, focusUsed = focusUsed)
    }

    // ---- helpers ----------------------------------------------------------------------------

    /**
     * Time of [rewardId] that's ready to use without buying more: bought time not used yet plus
     * what's left of today's free allowances. What Today's cards and the widgets show as "left".
     */
    fun timeLeft(rewardId: String, snapshot: Snapshot): Long =
        snapshot.credit(rewardId) + eligibleGrants(rewardId).sumOf { grantRemaining(it.id, snapshot) }

    /** Grants this reward may draw from, narrowest (fewest eligible rewards) first. */
    fun eligibleGrants(rewardId: String): List<DailyGrant> =
        config.grants.filter { rewardId in it.rewardIds }
            .sortedWith(compareBy<DailyGrant> { it.rewardIds.size }.thenBy { it.id })

    private fun grantRemaining(g: DailyGrant, day: LocalDate, state: LedgerState): Long =
        (g.minutesPerDay * MINUTE - (state.grantUsed[GrantKey(g.id, day)] ?: 0)).coerceAtLeast(0)

    private fun focusRemaining(f: FocusWindow, occ: Interval, state: LedgerState): Long =
        (f.capMinutes * MINUTE - (state.focusUsed[FocusKey(f.id, occ.start)] ?: 0)).coerceAtLeast(0)

    /** The work break running at [t], if any. */
    fun breakAt(t: Instant): Interval? = breaks.filter { !t.isBefore(it.start) && t.isBefore(it.end) }.maxByOrNull { it.end }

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
        for (b in breaks) {
            if (b.start.isAfter(t) && b.start.isBefore(next)) next = b.start
            if (b.end.isAfter(t) && b.end.isBefore(next)) next = b.end
        }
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
        // Bought time was paid with this week's points, so it expires with them.
        return if (state.pointsWeek == week) state else state.copy(points = 0, pointsWeek = week, credit = emptyMap())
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
