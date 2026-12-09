package app.timeeconomy.blocker

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/** Device admin, so the app can't be uninstalled without first turning this off. */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Turning this off lets Time Economy be uninstalled and removes your blocking."
}
