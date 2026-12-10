package app.timeeconomy.data

import android.content.Context
import app.timeeconomy.core.PillMode
import app.timeeconomy.core.PillSettings
import app.timeeconomy.core.PillVibration
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** When the time-left pill shows over a reward, and its vibration. Local to this phone; not synced. */
@Singleton
class PillSettingsRepository @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pill", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(load())
    val settings: StateFlow<PillSettings> = state.asStateFlow()

    fun update(change: (PillSettings) -> PillSettings) {
        val s = change(state.value)
        prefs.edit()
            .putString("mode", s.mode.name)
            .putInt("every", s.everyMinutes)
            .putInt("flash", s.flashSeconds)
            .putString("marks", s.marksMinutes.joinToString(","))
            .putInt("final", s.finalSeconds)
            .putString("vibration", s.vibration.name)
            .apply()
        state.value = s
    }

    private fun load(): PillSettings {
        val d = PillSettings()
        return PillSettings(
            mode = PillMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: d.mode,
            everyMinutes = prefs.getInt("every", d.everyMinutes),
            flashSeconds = prefs.getInt("flash", d.flashSeconds),
            marksMinutes = prefs.getString("marks", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: d.marksMinutes,
            finalSeconds = prefs.getInt("final", d.finalSeconds),
            vibration = PillVibration.entries.firstOrNull { it.name == prefs.getString("vibration", null) } ?: d.vibration,
        )
    }
}
