package app.timeeconomy.core

/** What metering should do right now (rule 15). */
sealed class MeterAction {
    data object None : MeterAction()
    /** Stop this reward session: its app or site left the front. */
    data class Stop(val sessionId: String) : MeterAction()
    /** Start a reward session (ending whatever runs). */
    data class Start(val rewardId: String) : MeterAction()
}

/**
 * Prepaid metering: a reward's bought time only ticks while that reward is in front.
 * The apps work out what's in front; this decides whether to start or stop a session.
 */
object Meter {
    /**
     * @param inFront the reward whose time is used by what's in front (an app's reward, or
     *   Browsing for a blocked site), or null when nothing chargeable is in front.
     * @param unknown a browser is in front but its address can't be read: keep things as they are.
     * @param startedHere id of the last reward session this device started. Only that one is
     *   stopped here, so two devices never end each other's sessions.
     */
    fun decide(economy: Economy, snapshot: Snapshot, inFront: String?, unknown: Boolean, startedHere: String?): MeterAction {
        if (!economy.config.rules.prepaid || unknown) return MeterAction.None
        val active = snapshot.active?.takeIf { it.session.kind == SessionKind.REWARD && !it.expired(snapshot.now) }
        if (active != null && active.session.targetId == inFront) return MeterAction.None
        // A manual reward (no app or site, e.g. Reading) runs until stopped by hand.
        val manual = active != null && economy.config.reward(active.session.targetId)?.isManual == true
        val stopOwn = if (active != null && !manual && active.session.id == startedHere) MeterAction.Stop(active.session.id) else MeterAction.None
        if (inFront == null || economy.spendable(inFront, snapshot) <= 0) return stopOwn
        return MeterAction.Start(inFront)
    }
}

/** Hours typed as "6:18" or "6.3". */
object Hours {
    /** Minutes, 0 for blank, null when it can't be read or is over 24 h. */
    fun parse(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return 0
        val parts = t.split(":")
        if (parts.size == 2) {
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return if (h in 0..24 && m in 0..59 && h * 60 + m <= 24 * 60) h * 60 + m else null
        }
        if (parts.size != 1) return null
        return t.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..24.0 }?.let { Math.round(it * 60).toInt() }
    }

    /** 378 -> "6:18"; 0 -> "". */
    fun format(minutes: Int): String = if (minutes <= 0) "" else "%d:%02d".format(minutes / 60, minutes % 60)
}
