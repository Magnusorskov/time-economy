package app.timeeconomy.blocker

/**
 * Lets the Usage access screen through strict mode when this app sent the user there (for block
 * suggestions). Newer Settings show it in the same activity as App info, so it can't be told apart
 * by class name. The pass ends when Settings leaves the front, or after a few minutes.
 */
object UsageAccessPass {
    @Volatile private var until = 0L

    fun grant(now: Long = System.currentTimeMillis()) { until = now + 3 * 60_000 }
    fun revoke() { until = 0L }
    fun isActive(now: Long = System.currentTimeMillis()) = now < until
}
