package app.timeeconomy.blocker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import app.timeeconomy.data.EventLog
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * No screen of its own: opened by the Banking pause tile and the button in the app. Pauses
 * blocking, or (when already paused) opens the accessibility settings to switch it back on. A
 * missing permission is asked for first. Being an activity lets the pause's service start.
 */
@AndroidEntryPoint
class BankingPauseActivity : ComponentActivity() {
    @Inject lateinit var eventLog: EventLog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BankingPause.isPaused(this)) {
            runCatching { startActivity(DeviceStatus(this).blockerSettingsIntent()) }
            finish()
            return
        }
        when (BankingPause.missing(this)) {
            BankingPause.Missing.USAGE_ACCESS -> openSettings(
                Settings.ACTION_USAGE_ACCESS_SETTINGS,
                "Allow Usage access for Time Economy, then pause again",
            )
            BankingPause.Missing.OVERLAY -> openSettings(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "Allow Time Economy to display over other apps, then pause again",
            )
            null -> {
                BankingPause.start(this)
                eventLog.log(EventLog.Type.PROTECTION, detail = mapOf("action" to "BANKING_PAUSE"))
                Toast.makeText(this, "Blocking paused. Apps stay blocked, browsers are locked.", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    /** Opens this app's switch on a Settings screen, let through strict mode for this visit. */
    private fun openSettings(action: String, hint: String) {
        SettingsPass.grant()
        val direct = Intent(action, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(direct) }
            .onFailure { runCatching { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
    }
}
