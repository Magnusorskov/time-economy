package app.timeeconomy.service

import android.content.Context
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.SessionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The one place sessions are started and stopped, so the rules and the timer service stay in step. */
@Singleton
class SessionController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessions: SessionRepository,
    private val economy: EconomyRepository,
) {
    suspend fun startActivity(activityId: String) {
        sessions.start(SessionKind.ACTIVITY, activityId)
        SessionService.startIfNeeded(context)
    }

    /** Returns false when the reward can't be started (no time left, blackout or focus cap). */
    suspend fun startReward(rewardId: String): Boolean {
        val live = economy.live.value ?: return false
        if (!live.economy.canStartReward(rewardId, live.snapshot)) return false
        sessions.start(SessionKind.REWARD, rewardId)
        SessionService.startIfNeeded(context)
        return true
    }

    suspend fun stop() = sessions.stopRunning()
}
