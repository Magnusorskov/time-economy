package app.timeeconomy.usage

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One app and how long it was in the foreground over the look-back period. */
data class AppUsageEntry(val packageName: String, val label: String, val foregroundMillis: Long)

/**
 * Reads Android's per-app screen time (needs the "Usage access" permission, granted by the user in
 * Settings) so the app can suggest what to turn into rewards.
 */
class AppUsage @Inject constructor(@ApplicationContext private val context: Context) {

    fun hasAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun accessSettingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Launchable apps used in the last [days] days, most used first. Excludes this app and the home screen. */
    suspend fun topApps(days: Int = 7): List<AppUsageEntry> = withContext(Dispatchers.IO) {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val end = System.currentTimeMillis()
        val start = end - days * 24L * 60 * 60 * 1000
        val pm = context.packageManager
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            ?.activityInfo?.packageName
        usm.queryAndAggregateUsageStats(start, end).values
            .filter { it.totalTimeInForeground > 0 }
            .filter { it.packageName != context.packageName && it.packageName != home }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .map { stats ->
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(stats.packageName, 0)).toString()
                }.getOrDefault(stats.packageName)
                AppUsageEntry(stats.packageName, label, stats.totalTimeInForeground)
            }
            .sortedByDescending { it.foregroundMillis }
    }
}
