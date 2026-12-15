package app.timeeconomy.data.sync

import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.ConfigRepository
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import app.timeeconomy.data.ActivityEntity
import app.timeeconomy.data.ConfigDao
import app.timeeconomy.data.EventDao
import app.timeeconomy.data.EventEntity
import app.timeeconomy.data.GrantEntity
import app.timeeconomy.data.RewardEntity
import app.timeeconomy.data.RulesEntity
import app.timeeconomy.data.SessionDao
import app.timeeconomy.data.SessionEntity
import app.timeeconomy.data.WindowEntity
import app.timeeconomy.data.WindowType
import app.timeeconomy.data.parseWeek
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class SyncStatus(
    val lastSyncedAt: Instant? = null,
    val running: Boolean = false,
    val error: String? = null,
)

/**
 * Two-way sync with Supabase. Local changes are pushed first (an offline outbox: every unsynced
 * row is retried until the server accepts it), then everything changed on the server is pulled.
 * Session ids are UUIDs and merges keep the earliest stop, so retries never double-count.
 */
@Singleton
class SyncManager @Inject constructor(
    @ApplicationContext context: Context,
    private val api: SupabaseApi,
    private val configDao: ConfigDao,
    private val sessionDao: SessionDao,
    private val eventDao: EventDao,
    private val configRepository: ConfigRepository,
    private val appScope: CoroutineScope,
    private val realtime: Realtime,
    private val sharedHistory: SharedHistory,
    private val protection: app.timeeconomy.data.ProtectionRepository,
    private val workReminder: app.timeeconomy.data.WorkReminderRepository,
) {
    private val prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val nudges = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null

    private val _status = MutableStateFlow(SyncStatus(lastSyncedAt = prefs.getLong("last", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    val pendingCount = sessionDao.pendingCount()

    /**
     * Starts syncing: right away, after local changes, when another device changes something
     * (Realtime), and every 30 seconds as a backup. Safe to call twice.
     */
    fun start() {
        if (loop != null) return
        // Changes made on other devices arrive within a second or two.
        realtime.start(::requestSync)
        loop = appScope.launch {
            // Push soon after any local change.
            launch {
                sessionDao.pendingCount().distinctUntilChanged().filter { it > 0 }.collect { nudges.trySend(Unit) }
            }
            while (true) {
                if (api.account.value != null) syncNow()
                withTimeoutOrNull(PERIOD_MS) { nudges.receive() }
                delay(300) // let bursts of edits settle
            }
        }
    }

    fun requestSync() {
        nudges.trySend(Unit)
    }

    /** Forget pull cursors, e.g. after signing in to a different account. */
    fun resetCursors() {
        prefs.edit { clear() }
        sharedHistory.reset()
    }

    suspend fun syncNow(): Boolean = mutex.withLock {
        if (api.account.value == null) return false
        _status.value = _status.value.copy(running = true)
        return try {
            push()
            pull()
            sharedHistory.sync()
            configRepository.moveSitesToBrowsing()
            val now = Instant.now()
            prefs.edit { putLong("last", now.toEpochMilli()) }
            _status.value = SyncStatus(lastSyncedAt = now)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
            _status.value = _status.value.copy(running = false, error = e.message ?: e.javaClass.simpleName)
            false
        }
    }

    // ---- push -------------------------------------------------------------------------------------

    private suspend fun push() {
        val activities = configDao.dirtyActivities()
        api.upsert("activities", JSONArray(activities.map { it.toJson() }))
        activities.forEach { configDao.markActivityClean(it.id, it.updatedAt) }

        val rewards = configDao.dirtyRewards()
        api.upsert("rewards", JSONArray(rewards.map { it.toJson() }))
        rewards.forEach { configDao.markRewardClean(it.id, it.updatedAt) }

        val grants = configDao.dirtyGrants()
        api.upsert("grants", JSONArray(grants.map { it.toJson() }))
        grants.forEach { configDao.markGrantClean(it.id, it.updatedAt) }

        val windows = configDao.dirtyWindows()
        api.upsert("windows", JSONArray(windows.map { it.toJson() }))
        windows.forEach { configDao.markWindowClean(it.id, it.updatedAt) }

        val rules = configDao.dirtyRules()
        val userId = api.account.value?.userId
        if (userId != null) {
            api.upsert("rules", JSONArray(rules.map { it.toJson(userId) }))
            rules.forEach { configDao.markRulesClean(it.id, it.updatedAt) }
        }

        // Test points from the developer tool never leave the device. Mark them done anyway (e.g.
        // after one is deleted), so they don't sit in the outbox forever.
        val (bonus, sessions) = sessionDao.unsynced().partition { it.kind == SessionKind.BONUS.name }
        api.upsert("sessions", JSONArray(sessions.map { it.toJson() }))
        val now = System.currentTimeMillis()
        (sessions + bonus).forEach { sessionDao.markSynced(it.id, it.endMillis, it.pausedMillis, it.pausedAt, now) }

        // Events only go up; ids make a retried batch harmless. A failure here (e.g. the events
        // table isn't there yet) must not stop the rest of sync, so it's retried next time.
        try {
            while (true) {
                val events = eventDao.unsynced(500)
                if (events.isEmpty()) break
                api.upsert("events", JSONArray(events.map { it.toJson() }))
                eventDao.markSynced(events.map { it.id }, now)
                if (events.size < 500) break
            }
            eventDao.pruneSynced(now - 30L * 24 * 60 * 60 * 1000)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't push events; will retry", e)
        }
        pushShared()
    }

    /**
     * The emergency password's hash and each weekday's work start time go up to shared_settings,
     * so the Mac can add forgotten work with the same limits and password (rule 23). Pushed only
     * when they changed; a failure (e.g. the table isn't there yet) is retried next sync.
     */
    private suspend fun pushShared() {
        val userId = api.account.value?.userId ?: return
        val starts = workReminder.settings.value.starts.entries.sortedBy { it.key }.joinToString(",") { "${it.key.value}=${it.value}" }
        val row = JSONObject()
            .put("user_id", userId)
            .put("password_hash", protection.passwordHash ?: JSONObject.NULL)
            .put("work_starts", starts)
        val text = row.toString()
        if (prefs.getString("shared_pushed", null) == text) return
        try {
            api.upsert("shared_settings", JSONArray().put(row))
            prefs.edit { putString("shared_pushed", text) }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't push shared settings; will retry", e)
        }
    }

    // ---- pull -------------------------------------------------------------------------------------

    private suspend fun pull() {
        pullTable("activities") { configDao.applyRemote(activityFrom(it)) }
        pullTable("rewards") { configDao.applyRemote(rewardFrom(it)) }
        pullTable("grants") { configDao.applyRemote(grantFrom(it)) }
        pullTable("windows") { configDao.applyRemote(windowFrom(it)) }
        pullTable("rules") { configDao.applyRemote(rulesFrom(it)) }
        val now = System.currentTimeMillis()
        pullTable("sessions") { sessionDao.applyRemote(sessionFrom(it), now) }
    }

    private suspend fun pullTable(table: String, apply: suspend (JSONObject) -> Unit) {
        val rows = api.changedSince(table, prefs.getString("cursor_$table", null))
        var cursor: String? = null
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            apply(row)
            cursor = row.getString("updated_at")
        }
        if (cursor != null) prefs.edit { putString("cursor_$table", cursor) }
    }

    companion object {
        private const val TAG = "SyncManager"
        private const val PERIOD_MS = 30_000L
    }
}

// ---- JSON mapping (column names match supabase/migrations) -------------------------------------

private fun iso(millis: Long) = Instant.ofEpochMilli(millis).toString()
private fun parseMillis(value: String) = OffsetDateTime.parse(value).toInstant().toEpochMilli()

private fun JSONArray.strings(): Set<String> = (0 until length()).map { get(it).toString() }.toSet()

internal fun ActivityEntity.toJson() = JSONObject()
    .put("id", id).put("name", name)
    .put("earn_milli", earnMilli).put("work", work)
    .put("archived", archived).put("counts_productive", countsProductive)
    .put("position", position).put("icon", icon ?: JSONObject.NULL).put("color", color ?: JSONObject.NULL)

internal fun RewardEntity.toJson() = JSONObject()
    .put("id", id).put("name", name)
    .put("packages", JSONArray(packages.toList())).put("domains", JSONArray(domains.toList()))
    .put("hard_block", hardBlock).put("archived", archived).put("cost_milli", costMilli)
    .put("position", position).put("icon", icon ?: JSONObject.NULL).put("color", color ?: JSONObject.NULL)

internal fun GrantEntity.toJson() = JSONObject()
    .put("id", id).put("name", name).put("minutes_per_day", minutesPerDay)
    .put("reward_ids", JSONArray(rewardIds.toList())).put("deleted", deleted)

internal fun WindowEntity.toJson() = JSONObject()
    .put("id", id).put("type", type.name)
    .put("start_minute", startMinute).put("end_minute", endMinute)
    .put("days", JSONArray(days.mapNotNull { it.toIntOrNull() })).put("cap_minutes", capMinutes)
    .put("deleted", deleted)

internal fun RulesEntity.toJson(userId: String) = JSONObject()
    .put("user_id", userId)
    .put("work_minutes", JSONArray((parseWeek(workMinutes) ?: emptyMap()).let { m -> DayOfWeek.entries.map { m[it] ?: 0 } }))
    .put("work_minutes_b", JSONArray((parseWeek(workMinutesB) ?: emptyMap()).let { m -> DayOfWeek.entries.map { m[it] ?: 0 } }))
    .put("week_a_monday", weekAMonday ?: JSONObject.NULL)
    .put("productive_minutes_per_day", productiveMinutesPerDay).put("weekly_reset", weeklyReset)
    .put("break_minutes", breakMinutes)

private fun JSONObject.weekText(key: String): String {
    val a = optJSONArray(key) ?: return ""
    return if (a.length() == 7) (0 until 7).joinToString(",") { a.optInt(it).toString() } else ""
}

internal fun rulesFrom(o: JSONObject) = RulesEntity(
    workMinutesPerDay = o.optInt("work_minutes_per_day"), workMinutesPerWeek = o.optInt("work_minutes_per_week"),
    workDays = o.optJSONArray("work_days")?.strings() ?: emptySet(),
    workMinutes = o.weekText("work_minutes"), workMinutesB = o.weekText("work_minutes_b"),
    weekAMonday = if (o.isNull("week_a_monday")) null else o.optString("week_a_monday").take(10).ifBlank { null },
    productiveMinutesPerDay = o.optInt("productive_minutes_per_day"),
    weeklyReset = o.optBoolean("weekly_reset"), breakMinutes = o.optInt("break_minutes", 30), dirty = false, updatedAt = 0,
)

/**
 * target_id is a uuid column. A break's target is the id of the activity session it paused (so
 * every device can resume it), or "break" locally when it paused nothing, which Postgres rejected,
 * failing the whole sessions push: on the server that is the nil UUID.
 */
internal const val BREAK_REMOTE_TARGET_ID = "00000000-0000-0000-0000-000000000000"
internal const val BREAK_TARGET_ID = "break"

private val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

internal fun breakRemoteTarget(local: String) = if (UUID_PATTERN.matches(local)) local else BREAK_REMOTE_TARGET_ID

internal fun breakLocalTarget(remote: String) = if (remote == BREAK_REMOTE_TARGET_ID) BREAK_TARGET_ID else remote.lowercase()

private fun SessionEntity.toJson() = JSONObject()
    .put("id", id).put("kind", kind).put("target_id", if (kind == "BREAK") breakRemoteTarget(targetId) else targetId)
    .put("start_at", iso(startMillis)).put("end_at", endMillis?.let(::iso) ?: JSONObject.NULL)
    .put("minutes", minutes).put("deleted", deleted)
    .put("paused_ms", pausedMillis).put("paused_at", pausedAt?.let(::iso) ?: JSONObject.NULL)
    .put("device", android.os.Build.MODEL)

internal fun activityFrom(o: JSONObject) = ActivityEntity(
    id = o.getString("id"), name = o.getString("name"),
    earnMilli = o.optInt("earn_milli", 1000), work = o.optBoolean("work"),
    archived = o.optBoolean("archived"), countsProductive = o.optBoolean("counts_productive", true),
    position = o.optInt("position"), icon = o.optStringOrNull("icon"), color = o.optLongOrNull("color"),
    dirty = false, updatedAt = 0,
)

private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }
private fun JSONObject.optLongOrNull(key: String): Long? = if (isNull(key)) null else optLong(key)

internal fun rewardFrom(o: JSONObject) = RewardEntity(
    id = o.getString("id"), name = o.getString("name"),
    packages = o.getJSONArray("packages").strings(), domains = o.getJSONArray("domains").strings(),
    hardBlock = o.optBoolean("hard_block", true), archived = o.optBoolean("archived"),
    costMilli = o.optInt("cost_milli", 1000),
    position = o.optInt("position"), icon = o.optStringOrNull("icon"), color = o.optLongOrNull("color"),
    dirty = false, updatedAt = 0,
)

internal fun grantFrom(o: JSONObject) = GrantEntity(
    id = o.getString("id"), name = o.getString("name"), minutesPerDay = o.getInt("minutes_per_day"),
    rewardIds = o.getJSONArray("reward_ids").strings(), deleted = o.optBoolean("deleted"), dirty = false, updatedAt = 0,
)

internal fun windowFrom(o: JSONObject) = WindowEntity(
    id = o.getString("id"), type = WindowType.valueOf(o.getString("type")),
    startMinute = o.getInt("start_minute"), endMinute = o.getInt("end_minute"),
    days = o.getJSONArray("days").strings(), capMinutes = o.optInt("cap_minutes"),
    deleted = o.optBoolean("deleted"), dirty = false, updatedAt = 0,
)

private fun sessionFrom(o: JSONObject) = SessionEntity(
    id = o.getString("id"), kind = o.getString("kind"),
    targetId = if (o.getString("kind") == "BREAK") breakLocalTarget(o.getString("target_id")) else o.getString("target_id"),
    startMillis = parseMillis(o.getString("start_at")),
    endMillis = if (o.isNull("end_at")) null else parseMillis(o.getString("end_at")),
    minutes = o.optInt("minutes"), deleted = o.optBoolean("deleted"),
    pausedMillis = o.optLong("paused_ms"),
    pausedAt = if (o.isNull("paused_at")) null else parseMillis(o.getString("paused_at")),
)

private fun EventEntity.toJson() = JSONObject()
    .put("id", id).put("at", iso(atMillis)).put("type", type).put("subject", subject ?: JSONObject.NULL)
    .put("detail", runCatching { JSONObject(detail) }.getOrDefault(JSONObject()))
    .put("device", android.os.Build.MODEL)
