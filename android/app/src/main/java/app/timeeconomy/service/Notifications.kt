package app.timeeconomy.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.timeeconomy.MainActivity
import app.timeeconomy.R

object Notifications {
    const val CHANNEL_SESSION = "session"
    const val CHANNEL_ALERTS = "alerts"
    const val ID_SESSION = 1
    const val ID_ALERT = 2
    const val ID_BLOCKER = 3
    const val CHANNEL_REMINDERS = "reminders"
    const val ID_WORK_REMINDER = 4
    const val CHANNEL_PAUSE = "banking_pause"
    const val ID_BANKING_PAUSE = 5

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SESSION, "Running timer", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows the session that is running right now"
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Time warnings", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Automatic stops"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "Work reminder", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Asks whether to start work once your workday has started"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PAUSE, "Banking pause", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminds you to switch blocking back on after a banking pause"
            },
        )
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The running-session notification. [paused] adds Pause (false) or Resume (true); null adds neither. */
    fun session(context: Context, title: String, text: String, paused: Boolean? = null): android.app.Notification {
        val stop = PendingIntent.getService(
            context, 1, Intent(context, SessionService::class.java).setAction(SessionService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(openApp(context))
        if (paused != null) {
            val action = if (paused) SessionService.ACTION_RESUME else SessionService.ACTION_PAUSE
            val intent = PendingIntent.getService(
                context, 2, Intent(context, SessionService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, if (paused) "Resume" else "Pause", intent)
        }
        return builder.addAction(0, "Stop", stop).build()
    }

    fun alert(context: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp(context))
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID_ALERT, n)
        } catch (_: SecurityException) {
            // Notification permission not granted.
        }
    }

    /** After an update Android sometimes leaves the blocker switched on but not running. */
    fun blockerRestart(context: Context, settings: Intent) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Blocker needs a restart")
            .setContentText("Android stopped it during the update. Tap to switch it back on.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Android stopped it during the update. Tap, then switch Time Economy on (or off and on if it already is)."))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(PendingIntent.getActivity(context, 3, settings, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID_BLOCKER, n)
        } catch (_: SecurityException) {
            // Notification permission not granted.
        }
    }

    /**
     * While blocking is paused for banking: tap to open the accessibility settings and switch it
     * back on. [alert] makes it sound again (every 15 minutes), so a forgotten pause is noticed.
     */
    fun bankingPause(context: Context, since: Long, alert: Boolean): android.app.Notification {
        val settings = app.timeeconomy.blocker.DeviceStatus(context).blockerSettingsIntent()
        return NotificationCompat.Builder(context, CHANNEL_PAUSE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Blocking is paused")
            .setContentText("Done banking? Tap to switch Time Economy back on.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Done banking? Tap, then switch Time Economy back on. Apps stay blocked meanwhile; browsers are locked."))
            .setWhen(since)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(PendingIntent.getActivity(context, 5, settings, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    }

    /** "Start work?" once the usual start time has passed: Start, a quick delay, or pick a delay. */
    fun workReminder(context: Context, text: String) {
        fun broadcast(code: Int, action: String, minutes: Int? = null) = PendingIntent.getBroadcast(
            context, code,
            Intent(context, WorkReminderReceiver::class.java).setAction(action).apply { minutes?.let { putExtra(WorkReminderReceiver.EXTRA_MINUTES, it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pick = PendingIntent.getActivity(
            context, 4, Intent(context, WorkReminderActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Start work?")
            .setContentText(text)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(pick)
            .addAction(0, "Start work", broadcast(10, WorkReminderReceiver.ACTION_START))
            .addAction(0, "In 15 min", broadcast(11, WorkReminderReceiver.ACTION_DELAY, 15))
            .addAction(0, "Later…", pick)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID_WORK_REMINDER, n)
        } catch (_: SecurityException) {
            // Notification permission not granted.
        }
    }
}
