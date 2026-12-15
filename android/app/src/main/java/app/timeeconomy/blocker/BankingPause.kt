package app.timeeconomy.blocker

import android.content.Context
import android.provider.Settings
import app.timeeconomy.usage.AppUsage

/**
 * "Pause for banking": some banking apps (Nordea) refuse to run while any accessibility service
 * is on. The pause switches the blocker off; meanwhile [PausedBlockerService] keeps app blocking
 * going through Usage access and an ordinary overlay, and its notification asks the user to switch
 * the blocker back on. Android lets an app switch its accessibility service off, never back on.
 */
object BankingPause {
    /** What the fallback needs before the blocker can be switched off. */
    enum class Missing { USAGE_ACCESS, OVERLAY }

    private fun prefs(context: Context) = context.getSharedPreferences("banking_pause", Context.MODE_PRIVATE)

    fun isPaused(context: Context): Boolean = since(context) != null

    /** When the pause started (epoch millis), or null when not paused. */
    fun since(context: Context): Long? = prefs(context).getLong(KEY_SINCE, -1).takeIf { it >= 0 }

    fun missing(context: Context): Missing? = when {
        !AppUsage(context).hasAccess() -> Missing.USAGE_ACCESS
        !Settings.canDrawOverlays(context) -> Missing.OVERLAY
        else -> null
    }

    /**
     * Starts the pause. Call from a visible activity: Android only lets the fallback's foreground
     * service start from the background in a few cases. False when a permission is missing.
     */
    fun start(context: Context): Boolean {
        if (missing(context) != null) return false
        if (!isPaused(context)) prefs(context).edit().putLong(KEY_SINCE, System.currentTimeMillis()).commit()
        PausedBlockerService.start(context)
        BlockerService.instance?.switchOff()
        BankingTileService.refresh(context)
        return true
    }

    /** Ends the pause: the blocker is back on. */
    fun end(context: Context) {
        prefs(context).edit().remove(KEY_SINCE).commit()
        context.stopService(android.content.Intent(context, PausedBlockerService::class.java))
        BankingTileService.refresh(context)
    }

    private const val KEY_SINCE = "since"
}
