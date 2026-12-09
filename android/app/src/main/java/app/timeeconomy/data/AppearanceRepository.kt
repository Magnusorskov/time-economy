package app.timeeconomy.data

import android.content.Context
import app.timeeconomy.ui.common.Appearance
import app.timeeconomy.ui.common.DarkMode
import app.timeeconomy.ui.common.LightBackground
import app.timeeconomy.ui.common.Palette
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Colour theme and light/dark choice. Local to this phone; not synced. */
@Singleton
class AppearanceRepository @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(
        Appearance(
            palette = Palette.entries.firstOrNull { it.name == prefs.getString("palette", null) } ?: Palette.MINT,
            mode = DarkMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: DarkMode.SYSTEM,
            background = LightBackground.entries.firstOrNull { it.name == prefs.getString("background", null) } ?: LightBackground.COOL,
        ),
    )
    val appearance: StateFlow<Appearance> = state.asStateFlow()

    fun setPalette(palette: Palette) = save(state.value.copy(palette = palette))

    fun setMode(mode: DarkMode) = save(state.value.copy(mode = mode))

    fun setBackground(background: LightBackground) = save(state.value.copy(background = background))

    private fun save(a: Appearance) {
        prefs.edit().putString("palette", a.palette.name).putString("mode", a.mode.name).putString("background", a.background.name).apply()
        state.value = a
    }
}
