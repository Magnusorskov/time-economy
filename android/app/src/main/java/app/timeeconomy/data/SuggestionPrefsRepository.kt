package app.timeeconomy.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Apps hidden from Block suggestions: [never] for good, [snoozed] until a time (epoch millis). */
data class SuggestionPrefs(
    val never: Set<String> = emptySet(),
    val snoozed: Map<String, Long> = emptyMap(),
) {
    fun isHidden(packageName: String, now: Long): Boolean =
        packageName in never || (snoozed[packageName] ?: 0L) > now
}

/** Which apps Block suggestions should leave out. Local to this phone; not synced. */
@Singleton
class SuggestionPrefsRepository @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("suggestions", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(load())
    val prefsFlow: StateFlow<SuggestionPrefs> = state.asStateFlow()

    fun never(packageName: String) = save(state.value.copy(never = state.value.never + packageName, snoozed = state.value.snoozed - packageName))

    fun snooze(packageName: String, until: Long) = save(state.value.copy(snoozed = state.value.snoozed + (packageName to until)))

    /** Puts an app back in the suggestions. */
    fun restore(packageName: String) = save(state.value.copy(never = state.value.never - packageName, snoozed = state.value.snoozed - packageName))

    private fun load(): SuggestionPrefs {
        val never = prefs.getStringSet(KEY_NEVER, emptySet()).orEmpty().toSet()
        val snoozed = prefs.getStringSet(KEY_SNOOZED, emptySet()).orEmpty().mapNotNull { entry ->
            val i = entry.lastIndexOf('|')
            entry.substring(i + 1).toLongOrNull()?.let { entry.substring(0, i) to it }
        }.toMap()
        return SuggestionPrefs(never, snoozed)
    }

    private fun save(p: SuggestionPrefs) {
        val now = System.currentTimeMillis()
        val live = p.snoozed.filterValues { it > now }
        prefs.edit()
            .putStringSet(KEY_NEVER, p.never)
            .putStringSet(KEY_SNOOZED, live.map { (pkg, until) -> "$pkg|$until" }.toSet())
            .apply()
        state.value = p.copy(snoozed = live)
    }

    private companion object {
        const val KEY_NEVER = "never"
        const val KEY_SNOOZED = "snoozed"
    }
}
