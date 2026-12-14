package app.timeeconomy.blocker

/**
 * Lets one Settings screen through strict mode when this app sent the user there: Usage access
 * (block suggestions, and the banking pause) and Display over other apps (the banking pause).
 * Both list this app by name but can't switch blocking off. Newer Settings show them in the same
 * activity as App info, so they can't be told apart by class name. The pass ends when Settings
 * leaves the front, or after a few minutes.
 */
object SettingsPass {
    @Volatile private var until = 0L

    fun grant(now: Long = System.currentTimeMillis()) { until = now + 3 * 60_000 }
    fun revoke() { until = 0L }
    fun isActive(now: Long = System.currentTimeMillis()) = now < until
}
