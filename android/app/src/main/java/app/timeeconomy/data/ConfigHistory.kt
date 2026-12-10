package app.timeeconomy.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.timeeconomy.core.Activity
import app.timeeconomy.core.BlackoutWindow
import app.timeeconomy.core.Config
import app.timeeconomy.core.ConfigVersion
import app.timeeconomy.core.DailyGrant
import app.timeeconomy.core.FocusWindow
import app.timeeconomy.core.PointRate
import app.timeeconomy.core.Reward
import app.timeeconomy.core.Rules
import app.timeeconomy.core.TimeWindow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** The settings from [sinceMillis] on, as JSON (rule 16: edits never rewrite the past). */
@Entity(tableName = "config_versions")
data class ConfigVersionEntity(
    @PrimaryKey val sinceMillis: Long,
    val json: String,
)

@Dao
interface ConfigVersionDao {
    @Query("SELECT * FROM config_versions ORDER BY sinceMillis")
    fun all(): Flow<List<ConfigVersionEntity>>

    @Query("SELECT * FROM config_versions ORDER BY sinceMillis")
    suspend fun allOnce(): List<ConfigVersionEntity>

    @Query("SELECT * FROM config_versions ORDER BY sinceMillis DESC LIMIT 1")
    suspend fun latest(): ConfigVersionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(version: ConfigVersionEntity)
}

/**
 * Keeps a copy of the settings each time they change, kept on this device only. Finished
 * sessions are then settled with the settings of their time, so adding a bedtime or changing a
 * price doesn't change points earned or time bought before the change.
 */
@Singleton
class ConfigHistory @Inject constructor(private val dao: ConfigVersionDao, private val clock: Clock) {
    val versions: Flow<List<ConfigVersion>> = dao.all().map { list ->
        list.mapNotNull { v -> runCatching { ConfigVersion(Instant.ofEpochMilli(v.sinceMillis), ConfigCodec.decode(v.json)) }.getOrNull() }
    }

    /** This device's own history, read once. */
    suspend fun current(): List<ConfigVersion> =
        dao.allOnce().mapNotNull { v -> runCatching { ConfigVersion(Instant.ofEpochMilli(v.sinceMillis), ConfigCodec.decode(v.json)) }.getOrNull() }

    /** Records [config] if it differs from the last version. The first version covers all of the past. */
    suspend fun record(config: Config) {
        val json = ConfigCodec.encode(config)
        val latest = dao.latest()
        if (latest?.json == json) return
        dao.insert(ConfigVersionEntity(if (latest == null) 0 else clock.now().toEpochMilli(), json))
    }
}

/** Config <-> JSON for [ConfigHistory]. Lists are sorted so equal configs encode the same. */
object ConfigCodec {
    fun encode(c: Config): String = JSONObject()
        .put("rules", JSONObject()
            .put("workMinutes", c.rules.workMinutes.toWeekText())
            .put("workMinutesB", c.rules.workMinutesB.toWeekText())
            .put("weekAMonday", c.rules.weekAMonday?.toString() ?: JSONObject.NULL)
            .put("productive", c.rules.productiveMinutesPerDay)
            .put("break", c.rules.breakMinutes)
            .put("weeklyReset", c.rules.weeklyReset)
            .put("prepaid", c.rules.prepaid))
        .put("activities", JSONArray(c.activities.sortedBy { it.id }.map {
            JSONObject().put("id", it.id).put("name", it.name).put("earn", it.earn.milliPerMinute).put("work", it.work).put("archived", it.archived).put("productive", it.countsProductive)
        }))
        .put("rewards", JSONArray(c.rewards.sortedBy { it.id }.map {
            JSONObject().put("id", it.id).put("name", it.name).put("packages", JSONArray(it.packages.sorted()))
                .put("domains", JSONArray(it.domains.sorted())).put("hardBlock", it.hardBlock).put("archived", it.archived)
                .put("cost", it.cost.milliPerMinute)
        }))
        .put("grants", JSONArray(c.grants.sortedBy { it.id }.map {
            JSONObject().put("id", it.id).put("name", it.name).put("minutes", it.minutesPerDay).put("rewards", JSONArray(it.rewardIds.sorted()))
        }))
        .put("blackouts", JSONArray(c.blackouts.sortedBy { it.id }.map { JSONObject().put("id", it.id).put("window", window(it.window)) }))
        .put("focus", JSONArray(c.focusWindows.sortedBy { it.id }.map {
            JSONObject().put("id", it.id).put("window", window(it.window)).put("cap", it.capMinutes)
        }))
        .toString()

    fun decode(json: String): Config {
        val o = JSONObject(json)
        val r = o.getJSONObject("rules")
        return Config(
            rules = Rules(
                workMinutes = parseWeek(r.getString("workMinutes")) ?: emptyMap(),
                weekAMonday = if (r.isNull("weekAMonday")) null else LocalDate.parse(r.getString("weekAMonday")),
                workMinutesB = parseWeek(r.getString("workMinutesB")) ?: emptyMap(),
                productiveMinutesPerDay = r.getInt("productive"),
                breakMinutes = r.optInt("break"),
                weeklyReset = r.getBoolean("weeklyReset"),
                prepaid = r.optBoolean("prepaid", true),
            ),
            activities = o.getJSONArray("activities").objects().map {
                Activity(
                    it.getString("id"), it.getString("name"), PointRate(it.getInt("earn")), it.getBoolean("work"), it.getBoolean("archived"),
                    it.optBoolean("productive", true),
                )
            },
            rewards = o.getJSONArray("rewards").objects().map {
                Reward(
                    it.getString("id"), it.getString("name"), it.getJSONArray("packages").strings(), it.getJSONArray("domains").strings(),
                    it.getBoolean("hardBlock"), it.getBoolean("archived"), PointRate(it.getInt("cost")),
                )
            },
            grants = o.getJSONArray("grants").objects().map {
                DailyGrant(it.getString("id"), it.getString("name"), it.getInt("minutes"), it.getJSONArray("rewards").strings())
            },
            blackouts = o.getJSONArray("blackouts").objects().map { BlackoutWindow(it.getString("id"), window(it.getJSONObject("window"))) },
            focusWindows = o.getJSONArray("focus").objects().map {
                FocusWindow(it.getString("id"), window(it.getJSONObject("window")), it.getInt("cap"))
            },
        )
    }

    private fun window(w: TimeWindow) = JSONObject().put("start", w.start.toString()).put("end", w.end.toString())
        .put("days", JSONArray(w.days.map { it.value }.sorted()))

    private fun window(o: JSONObject) = TimeWindow(
        LocalTime.parse(o.getString("start")), LocalTime.parse(o.getString("end")),
        o.getJSONArray("days").let { a -> (0 until a.length()).map { DayOfWeek.of(a.getInt(it)) }.toSet() },
    )

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }.toSet()
}
