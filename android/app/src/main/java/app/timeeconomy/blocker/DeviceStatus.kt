package app.timeeconomy.blocker

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

data class DeviceProtectionStatus(
    val accessibilityOn: Boolean,
    val adminOn: Boolean,
    val notificationsOn: Boolean,
    val batteryUnrestricted: Boolean,
    /** Switched on in Settings, but Android hasn't started it (happens after some updates). */
    val blockerStuck: Boolean = false,
    /** Switched off for a banking pause (see [BankingPause]). */
    val bankingPaused: Boolean = false,
)

/** Reads which system permissions the blocker currently has. */
class DeviceStatus @Inject constructor(@ApplicationContext private val context: Context) {

    val adminComponent = ComponentName(context, AdminReceiver::class.java)

    /** Just the blocker's state, cheap enough to check every second: (switched on, running). */
    fun blocker(): Pair<Boolean, Boolean> {
        val service = ComponentName(context, BlockerService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val on = enabled.split(':').any { it.equals(service, ignoreCase = true) }
        remember(on)
        return on to BlockerService.running
    }

    /**
     * Keeps whether the blocker was switched on the last time the app looked, so after an update
     * it can tell "Android switched it off" from "it was never on". Written only on change.
     */
    fun remember(on: Boolean) {
        if (lastRemembered == on) return
        lastRemembered = on
        context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putBoolean(KEY_BLOCKER_WAS_ON, on).apply()
    }

    fun bankingPaused(): Boolean = BankingPause.isPaused(context)

    companion object {
        const val KEY_BLOCKER_WAS_ON = "blockerWasOn"
        @Volatile private var lastRemembered: Boolean? = null
    }

    /**
     * Android's accessibility list, where the blocker is switched on. (The page for one service
     * needs a permission only system apps get.)
     */
    fun blockerSettingsIntent(): android.content.Intent =
        android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    fun read(): DeviceProtectionStatus {
        val service = ComponentName(context, BlockerService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val on = enabled.split(':').any { it.equals(service, ignoreCase = true) }
        remember(on)
        return DeviceProtectionStatus(
            accessibilityOn = on && BlockerService.running,
            blockerStuck = on && !BlockerService.running,
            bankingPaused = BankingPause.isPaused(context),
            adminOn = dpm.isAdminActive(adminComponent),
            notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            batteryUnrestricted = power.isIgnoringBatteryOptimizations(context.packageName),
        )
    }
}
