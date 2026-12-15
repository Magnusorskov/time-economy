package app.timeeconomy.service

import android.content.Context
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.SessionRepository
import java.time.Instant
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The one place sessions are started and stopped, so the rules and the timer service stay in step. */
@Singleton
class SessionController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessions: SessionRepository,
    private val economy: EconomyRepository,
    private val workReminder: app.timeeconomy.data.WorkReminderRepository,
) {
    /** The activity used most recently (still in the list), for one-tap "Start Coding" buttons. */
    fun lastActivity(): app.timeeconomy.core.Activity? {
        val live = economy.live.value ?: return null
        val config = live.economy.config
        return live.snapshot.settlements.asReversed().asSequence()
            .filter { it.session.kind == SessionKind.ACTIVITY }
            .mapNotNull { config.activity(it.session.targetId) }
            .firstOrNull { !it.archived }
            // Nothing used yet: the first activity in the list that isn't Work.
            ?: config.activities.firstOrNull { !it.archived && !it.work }
    }

    suspend fun startActivity(activityId: String) {
        sessions.start(SessionKind.ACTIVITY, activityId)
        SessionService.startIfNeeded(context)
        // Work started however it was started: the "Start work?" prompt and its delay are done.
        if (economy.live.value?.economy?.config?.activity(activityId)?.work == true) {
            WorkReminderReceiver.cancel(context)
            workReminder.clearDelay()
        }
    }

    /** Returns false when the reward can't be started (no time left, blackout or focus cap). */
    suspend fun startReward(rewardId: String): Boolean {
        val live = economy.live.value ?: return false
        if (!live.economy.canStartReward(rewardId, live.snapshot)) return false
        // Already running (e.g. a burst of screen events before the live state caught up).
        val running = sessions.running()
        if (running != null && running.kind == SessionKind.REWARD && running.targetId == rewardId) return true
        val session = sessions.start(SessionKind.REWARD, rewardId)
        prefs.edit().putString(KEY_LOCAL_REWARD, session.id).apply()
        SessionService.startIfNeeded(context)
        return true
    }

    /**
     * The last reward session started on this phone. Metering only stops sessions started here,
     * so the phone never ends a Browsing session the Mac is metering (and the other way round).
     */
    private val prefs by lazy { context.getSharedPreferences("metering", Context.MODE_PRIVATE) }
    private fun startedHere(id: String) = prefs.getString(KEY_LOCAL_REWARD, null) == id

    /** Id of the last reward session started on this phone (see [stopReward]). */
    val localRewardSessionId: String? get() = prefs.getString(KEY_LOCAL_REWARD, null)

    suspend fun stop() = sessions.stopRunning()

    /** Pauses the running activity: its clock freezes and it earns nothing until resumed. */
    suspend fun pause(at: Instant = Instant.now()) = sessions.pause(at)

    suspend fun resume(at: Instant = Instant.now()) = sessions.resume(at)

    /** Stops the running reward session if this phone started it (used when its app leaves the screen). */
    suspend fun stopReward(rewardId: String) {
        val active = economy.live.value?.snapshot?.active ?: return
        if (active.session.kind == SessionKind.REWARD && active.session.targetId == rewardId && startedHere(active.session.id)) {
            sessions.stop(active.session.id, java.time.Instant.now())
        }
    }

    /**
     * Buys [minutes] of a reward with points. The core caps it at what's allowed right now
     * (balance, bedtime, focus cap); returns false when nothing at all can be bought.
     */
    suspend fun buy(rewardId: String, minutes: Int): Boolean {
        val live = economy.live.value ?: return false
        if (live.economy.buyable(rewardId, live.snapshot) <= 0) return false
        return sessions.buy(rewardId, minutes)
    }

    /** What starting a break did: null when it couldn't start. */
    data class BreakStarted(
        /** The activity that was running and got paused for the break, if any. */
        val pausedName: String? = null,
    )

    /**
     * Starts today's work break (rule 20): rewards may be used for its length even before the day
     * is unlocked. A running activity pauses, since a break isn't work, and carries on by itself
     * when the break ends ([resumeAfterBreak]). Once a day.
     */
    suspend fun startBreak(): BreakStarted? {
        val live = economy.live.value ?: return null
        val minutes = live.economy.config.rules.breakMinutes
        if (minutes <= 0 || live.snapshot.breakTakenToday || live.snapshot.onBreak != null) return null
        val running = live.snapshot.active?.takeIf { it.session.kind == SessionKind.ACTIVITY && !it.session.paused }
        val id = sessions.startBreak(minutes)
        prefs.edit().putString(KEY_LOCAL_BREAK, id).apply()
        return BreakStarted(running?.let { live.economy.config.activity(it.session.targetId)?.name ?: "Activity" })
    }

    /**
     * Once a break is over, carries on with the activity it paused: resumes it, or starts it again
     * when a reward stopped it during the break (only on the device that started the break, so
     * stopping it on purpose on this phone is respected). Called on every tick.
     */
    suspend fun resumeAfterBreak() {
        val live = economy.live.value ?: return
        val snap = live.snapshot
        val now = snap.now
        // Cheap check first: nothing to do unless a paused activity runs, or nothing runs shortly after a break.
        val pausedRunning = snap.active?.session?.paused == true
        val justAfterBreak = snap.active == null &&
            snap.breaks.any { !it.end.isAfter(now) && java.time.Duration.between(it.end, now) < app.timeeconomy.core.BreakResume.RESTART_WITHIN }
        if (!pausedRunning && !justAfterBreak) return
        val action = app.timeeconomy.core.BreakResume.due(sessions.all(), now) { prefs.getString(KEY_LOCAL_BREAK, null) == it } ?: return
        val name = live.economy.config.activity(
            when (action) {
                is app.timeeconomy.core.BreakResume.Action.Resume -> action.activityId
                is app.timeeconomy.core.BreakResume.Action.Restart -> action.activityId
            },
        )?.name ?: "Activity"
        when (action) {
            is app.timeeconomy.core.BreakResume.Action.Resume -> sessions.resumeAfterBreak(action.sessionId, action.at)
            is app.timeeconomy.core.BreakResume.Action.Restart -> {
                if (!sessions.startRemote(action.sessionId, SessionKind.ACTIVITY, action.activityId, action.at)) return
                SessionService.startIfNeeded(context)
            }
        }
        // Only say so when it just happened (not when catching up hours later).
        if (java.time.Duration.between(action.at, now) < java.time.Duration.ofMinutes(5)) {
            Notifications.alert(context, "Break over", "$name is running again")
        }
    }

    /** Ends the running break early. */
    suspend fun endBreak() = sessions.endBreak()

    suspend fun buyFromWatch(id: String, rewardId: String, minutes: Int, at: Instant): Boolean {
        val live = economy.live.value ?: return false
        if (live.economy.buyable(rewardId, live.snapshot) <= 0) return false
        return sessions.buy(rewardId, minutes, id, at)
    }

    /**
     * A start from the watch, with the watch's own session id and start time.
     * Rewards are checked against the rules first; a refused reward is simply not started.
     */
    suspend fun startFromWatch(id: String, kind: SessionKind, targetId: String, at: Instant): Boolean {
        if (kind == SessionKind.REWARD) {
            val live = economy.live.value ?: return false
            if (!live.economy.canStartReward(targetId, live.snapshot)) return false
        }
        val started = sessions.startRemote(id, kind, targetId, at)
        if (started) SessionService.startIfNeeded(context)
        return started
    }

    suspend fun stopFromWatch(at: Instant) = sessions.stopRunningAt(at)

    private companion object {
        const val KEY_LOCAL_REWARD = "localRewardSessionId"
        /** The last break started on this phone (see [resumeAfterBreak]). */
        const val KEY_LOCAL_BREAK = "localBreakId"
    }
}
