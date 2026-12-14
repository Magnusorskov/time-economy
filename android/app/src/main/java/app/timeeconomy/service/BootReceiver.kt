package app.timeeconomy.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores the live timer and the work reminder after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SessionService.startIfNeeded(context)
            // A banking pause outlives a reboot: keep blocking apps and reminding.
            if (app.timeeconomy.blocker.BankingPause.isPaused(context)) app.timeeconomy.blocker.PausedBlockerService.start(context)
            // Alarms don't survive a reboot or an update. (The app's start sets it too; this is cheap.)
            dagger.hilt.android.EntryPointAccessors
                .fromApplication(context.applicationContext, WorkReminderEntryPoint::class.java)
                .reminder().schedule()
        }
    }
}
