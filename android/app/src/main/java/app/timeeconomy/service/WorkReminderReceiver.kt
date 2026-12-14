package app.timeeconomy.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.timeeconomy.core.WorkReminder
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.WorkReminderRepository
import app.timeeconomy.formatMinutes
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkReminderEntryPoint {
    fun economy(): EconomyRepository
    fun controller(): SessionController
    fun reminder(): WorkReminderRepository
    fun appScope(): CoroutineScope
}

/** The reminder alarm, and the Start and delay buttons on its notification. */
class WorkReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, WorkReminderEntryPoint::class.java)
        val pending = goAsync()
        deps.appScope().launch {
            try {
                when (intent.action) {
                    ACTION_CHECK -> check(context, deps)
                    ACTION_START -> start(context, deps)
                    ACTION_DELAY -> {
                        cancel(context)
                        deps.reminder().delay(intent.getIntExtra(EXTRA_MINUTES, 15))
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun check(context: Context, deps: WorkReminderEntryPoint) {
        val reminder = deps.reminder()
        // Set the next alarm first: tomorrow's time, as the delay (if any) has now passed.
        reminder.schedule()
        val live = withTimeoutOrNull(8_000) { deps.economy().live.filterNotNull().first() } ?: return
        if (!WorkReminder.shouldAsk(live.snapshot, live.economy.config)) return
        val left = live.snapshot.unlock.workLeftMillis
        Notifications.workReminder(context, "${formatMinutes(left)} of work left today")
    }

    private suspend fun start(context: Context, deps: WorkReminderEntryPoint) {
        cancel(context)
        val live = withTimeoutOrNull(8_000) { deps.economy().live.filterNotNull().first() } ?: return
        val work = live.economy.config.activities.firstOrNull { it.work && !it.archived } ?: return
        deps.controller().startActivity(work.id)
    }

    companion object {
        const val ACTION_CHECK = "app.timeeconomy.WORK_REMINDER_CHECK"
        const val ACTION_START = "app.timeeconomy.WORK_REMINDER_START"
        const val ACTION_DELAY = "app.timeeconomy.WORK_REMINDER_DELAY"
        const val EXTRA_MINUTES = "minutes"

        fun cancel(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(Notifications.ID_WORK_REMINDER)
        }
    }
}
