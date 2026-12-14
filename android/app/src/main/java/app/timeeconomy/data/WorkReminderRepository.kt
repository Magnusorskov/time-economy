package app.timeeconomy.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.timeeconomy.core.WorkReminder
import app.timeeconomy.core.WorkReminderSettings
import app.timeeconomy.service.WorkReminderReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "start work?" reminder: whether it's on, each workday's start time (set with the work hours
 * in Unlock rules), a delay the user picked, and the alarm that checks. Local to this phone; not synced.
 */
@Singleton
class WorkReminderRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("work_reminder", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(load())
    val settings: StateFlow<WorkReminderSettings> = state.asStateFlow()

    fun save(s: WorkReminderSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, s.enabled)
            .putString(KEY_STARTS, s.starts.entries.sortedBy { it.key }.joinToString(",") { "${it.key.value}=${it.value}" })
            .apply()
        state.value = s
        schedule()
    }

    /** Ask again in [minutes]. */
    fun delay(minutes: Int) {
        val until = Instant.now().plusSeconds(minutes * 60L)
        prefs.edit().putLong(KEY_DELAYED_UNTIL, until.toEpochMilli()).apply()
        schedule()
    }

    /** Work started (or the day is handled): drop a pending delay. */
    fun clearDelay() {
        if (!prefs.contains(KEY_DELAYED_UNTIL)) return
        prefs.edit().remove(KEY_DELAYED_UNTIL).apply()
        schedule()
    }

    /** Sets the alarm for the next check, or cancels it when the reminder is off. */
    fun schedule() {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, WorkReminderReceiver::class.java).setAction(WorkReminderReceiver.ACTION_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val delayed = prefs.getLong(KEY_DELAYED_UNTIL, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        val next = WorkReminder.nextCheck(Instant.now(), ZoneId.systemDefault(), state.value, delayed)
        if (next == null) {
            alarms.cancel(intent)
            return
        }
        // Inexact by at most a few minutes, and needs no exact-alarm permission.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), intent)
    }

    private fun load(): WorkReminderSettings {
        val d = WorkReminderSettings()
        return WorkReminderSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, d.enabled),
            starts = prefs.getString(KEY_STARTS, null)?.split(",")?.mapNotNull { entry ->
                val (day, minute) = entry.split("=").takeIf { it.size == 2 } ?: return@mapNotNull null
                val weekday = day.toIntOrNull()?.takeIf { it in 1..7 }?.let(DayOfWeek::of) ?: return@mapNotNull null
                weekday to (minute.toIntOrNull() ?: return@mapNotNull null)
            }?.toMap() ?: d.starts,
        )
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_STARTS = "starts"
        const val KEY_DELAYED_UNTIL = "delayedUntil"
    }
}
