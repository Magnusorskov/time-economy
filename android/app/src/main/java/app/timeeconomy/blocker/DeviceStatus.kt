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
)

/** Reads which system permissions the blocker currently has. */
class DeviceStatus @Inject constructor(@ApplicationContext private val context: Context) {

    val adminComponent = ComponentName(context, AdminReceiver::class.java)

    fun read(): DeviceProtectionStatus {
        val service = ComponentName(context, BlockerService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        return DeviceProtectionStatus(
            accessibilityOn = enabled.split(':').any { it.equals(service, ignoreCase = true) },
            adminOn = dpm.isAdminActive(adminComponent),
            notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            batteryUnrestricted = power.isIgnoringBatteryOptimizations(context.packageName),
        )
    }
}
