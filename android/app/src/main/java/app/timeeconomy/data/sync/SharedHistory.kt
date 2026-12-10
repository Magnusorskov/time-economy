package app.timeeconomy.data.sync

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import app.timeeconomy.core.BlackoutWindow
import app.timeeconomy.core.ConfigItem
import app.timeeconomy.core.ConfigTimeline
import app.timeeconomy.core.FocusWindow
import app.timeeconomy.core.ItemChange
import app.timeeconomy.core.TimeWindow
import app.timeeconomy.data.ConfigHistory
import app.timeeconomy.data.WindowEntity
import app.timeeconomy.data.WindowType
import app.timeeconomy.data.toDomain
import app.timeeconomy.data.toEntity
import app.timeeconomy.data.toTimeWindow
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The settings history shared by all devices (supabase config_history). The server stamps each
 * change to an activity, reward, grant, window or the rules when it's pushed, so every device
 * settles finished sessions with the same settings and shows the same balance. Kept in a file;
 * until the table exists (or before the first pull) the app uses this device's own history.
 */
@Singleton
class SharedHistory @Inject constructor(
    @ApplicationContext context: Context,
    private val api: SupabaseApi,
    private val local: ConfigHistory,
) {
    private val file = File(context.filesDir, "config_history.json")
    private val prefs = context.getSharedPreferences("config_history", Context.MODE_PRIVATE)
    private val rows = MutableStateFlow(load())

    private val _changes = MutableStateFlow(rows.value.values.mapNotNull(::changeFrom))

    /** The shared item changes; empty until they're pulled. */
    val changes: StateFlow<List<ItemChange>> = _changes.asStateFlow()

    /** Uploads this device's own history once, then pulls new rows. Never fails sync. */
    suspend fun sync() {
        val userId = api.account.value?.userId ?: return
        try {
            uploadOnce(userId)
            pull()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't sync the settings history; using this device's own", e)
        }
    }

    /** Forget everything, e.g. after signing in to another account. */
    fun reset() {
        prefs.edit { clear() }
        file.delete()
        rows.value = emptyMap()
        _changes.value = emptyList()
    }

    private suspend fun uploadOnce(userId: String) {
        if (prefs.getString(KEY_UPLOADED, null) == userId) return
        val changes = ConfigTimeline.changesOf(local.current(), includeFirst = true)
        val out = changes.map { c ->
            JSONObject().put("kind", c.kind).put("item_id", if (c.kind == ConfigTimeline.RULES) userId else c.itemId)
                .put("since_at", c.since.toString()).put("data", dataOf(c, userId))
        }
        // The primary key makes a second upload (or one from another device) harmless.
        out.chunked(500).forEach { api.insertNew("config_history", JSONArray(it)) }
        prefs.edit { putString(KEY_UPLOADED, userId) }
    }

    /** Pulls in pages: PostgREST returns at most 1000 rows at a time. */
    private suspend fun pull() {
        repeat(50) { if (pullPage() < 1000) return }
    }

    private suspend fun pullPage(): Int {
        val got = api.changedSince("config_history", prefs.getString(KEY_CURSOR, null))
        if (got.length() == 0) return 0
        val merged = rows.value.toMutableMap()
        var cursor: String? = null
        for (i in 0 until got.length()) {
            val row = got.getJSONObject(i)
            merged[keyOf(row)] = row
            cursor = row.getString("updated_at")
        }
        rows.value = merged
        _changes.value = merged.values.mapNotNull(::changeFrom)
        withContext(Dispatchers.IO) { file.writeText(JSONArray(merged.values.toList()).toString()) }
        prefs.edit { putString(KEY_CURSOR, cursor) }
        return got.length()
    }

    private fun load(): Map<String, JSONObject> = runCatching {
        if (!file.exists()) return emptyMap()
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.associateBy(::keyOf)
    }.getOrDefault(emptyMap())

    private fun keyOf(row: JSONObject) = "${row.getString("kind")}|${row.getString("item_id")}|${parse(row.getString("since_at"))}"

    companion object {
        private const val TAG = "SharedHistory"
        private const val KEY_UPLOADED = "uploaded"
        private const val KEY_CURSOR = "cursor"

        private fun parse(value: String): Instant = OffsetDateTime.parse(value).toInstant()

        /** A history row as an item change; null when it can't be read. */
        fun changeFrom(row: JSONObject): ItemChange? = runCatching {
            val kind = row.getString("kind")
            val data = row.getJSONObject("data")
            val item: ConfigItem? = if (data.optBoolean("deleted")) null else when (kind) {
                ConfigTimeline.ACTIVITIES -> ConfigItem.ActivityItem(activityFrom(data).toDomain())
                ConfigTimeline.REWARDS -> ConfigItem.RewardItem(rewardFrom(data).toDomain())
                ConfigTimeline.GRANTS -> ConfigItem.GrantItem(grantFrom(data).toDomain())
                ConfigTimeline.WINDOWS -> windowFrom(data).let { w ->
                    if (w.type == WindowType.FOCUS) ConfigItem.FocusItem(FocusWindow(w.id, w.toTimeWindow(), w.capMinutes))
                    else ConfigItem.BlackoutItem(BlackoutWindow(w.id, w.toTimeWindow()))
                }
                ConfigTimeline.RULES -> ConfigItem.RulesItem(rulesFrom(data).toDomain())
                else -> return null
            }
            ItemChange(kind, row.getString("item_id"), parse(row.getString("since_at")), item)
        }.getOrNull()

        /** An item's columns, as the server keeps them. */
        fun dataOf(c: ItemChange, userId: String): JSONObject = when (val item = c.item) {
            null -> JSONObject().put("id", c.itemId).put("deleted", true)
            is ConfigItem.ActivityItem -> item.activity.toEntity().toJson()
            is ConfigItem.RewardItem -> item.reward.toEntity().toJson()
            is ConfigItem.GrantItem -> item.grant.toEntity().toJson()
            is ConfigItem.BlackoutItem -> windowEntity(item.window.id, WindowType.BLACKOUT, item.window.window, 0).toJson()
            is ConfigItem.FocusItem -> windowEntity(item.window.id, WindowType.FOCUS, item.window.window, item.window.capMinutes).toJson()
            is ConfigItem.RulesItem -> item.rules.toEntity().toJson(userId).apply { remove("user_id") }
        }

        private fun windowEntity(id: String, type: WindowType, w: TimeWindow, cap: Int) = WindowEntity(
            id = id, type = type, startMinute = w.start.toSecondOfDay() / 60, endMinute = w.end.toSecondOfDay() / 60,
            days = w.days.map { it.value.toString() }.toSet(), capMinutes = cap,
        )
    }
}
