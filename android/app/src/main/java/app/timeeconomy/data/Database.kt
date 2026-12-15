package app.timeeconomy.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// Config rows carry `dirty` (changed locally, not yet pushed) and `updatedAt` (local edit time,
// used to only clear `dirty` if the row wasn't edited again during a push).

@Entity(tableName = "activities")
data class ActivityEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Points per minute, in thousandths (1500 = 1.5 pt/min). */
    val earnMilli: Int,
    val work: Boolean = false,
    /** Deleted in the app (kept so past sessions still count). */
    val archived: Boolean = false,
    @ColumnInfo(defaultValue = "1") val countsProductive: Boolean = true,
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
    val icon: String? = null,
    val color: Long? = null,
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "rewards")
data class RewardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val packages: Set<String>,
    val domains: Set<String>,
    val hardBlock: Boolean,
    val archived: Boolean = false,
    /** Points per minute while running, in thousandths. */
    @ColumnInfo(defaultValue = "1000") val costMilli: Int = 1000,
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
    val icon: String? = null,
    val color: Long? = null,
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "grants")
data class GrantEntity(
    @PrimaryKey val id: String,
    val name: String,
    val minutesPerDay: Int,
    val rewardIds: Set<String>,
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
)

enum class WindowType { BLACKOUT, FOCUS }

@Entity(tableName = "windows")
data class WindowEntity(
    @PrimaryKey val id: String,
    val type: WindowType,
    /** Minutes after midnight. */
    val startMinute: Int,
    val endMinute: Int,
    /** ISO day numbers 1 (Mon) .. 7 (Sun). */
    val days: Set<String>,
    /** Focus windows only. */
    val capMinutes: Int = 0,
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
)

/** Unlock rules and the weekly reset. A single row with id [ID]. */
@Entity(tableName = "rules")
data class RulesEntity(
    @PrimaryKey val id: String = ID,
    /** Before per-day hours (v5); read only when [workMinutes] is blank. */
    val workMinutesPerDay: Int = 0,
    val workMinutesPerWeek: Int = 0,
    /** ISO day numbers 1 (Mon) .. 7 (Sun). */
    val workDays: Set<String> = emptySet(),
    /** Work minutes Mon..Sun as "m,m,m,m,m,m,m"; blank = use the old columns. */
    @ColumnInfo(defaultValue = "") val workMinutes: String = "",
    /** B weeks of alternating weeks, same format. */
    @ColumnInfo(defaultValue = "") val workMinutesB: String = "",
    /** ISO date of a Monday starting an A week; null = weeks don't alternate. */
    val weekAMonday: String? = null,
    val productiveMinutesPerDay: Int,
    /** Points expire every Monday 00:00. */
    val weeklyReset: Boolean,
    /** Length of the work break started with a button (rule 20); 0 = none. */
    @ColumnInfo(defaultValue = "30") val breakMinutes: Int = 30,
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val ID = "rules"
    }
}

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val targetId: String,
    val startMillis: Long,
    val endMillis: Long?,
    /** Set when the server has this version of the row; null means it still needs pushing. */
    val syncedAt: Long? = null,
    /** Minutes bought, for PURCHASE rows. */
    @ColumnInfo(defaultValue = "0") val minutes: Int = 0,
    /** Deleted by the user (rule 18); kept so the deletion syncs. */
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    /** Activities: paused time from resumed pauses, in millis. */
    @ColumnInfo(defaultValue = "0") val pausedMillis: Long = 0,
    /** Activities: when the current pause began; null while not paused. */
    val pausedAt: Long? = null,
)

class Converters {
    @TypeConverter
    fun fromSet(value: Set<String>): String = value.joinToString("\n")

    @TypeConverter
    fun toSet(value: String): Set<String> = value.split("\n").filter { it.isNotBlank() }.toSet()
}

@Dao
interface ConfigDao {
    @Query("SELECT * FROM activities ORDER BY position, name")
    fun activities(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM rewards ORDER BY position, name")
    fun rewards(): Flow<List<RewardEntity>>

    @Query("SELECT * FROM grants WHERE deleted = 0 ORDER BY name")
    fun grants(): Flow<List<GrantEntity>>

    @Query("SELECT * FROM windows WHERE deleted = 0 ORDER BY type, startMinute")
    fun windows(): Flow<List<WindowEntity>>

    @Query("SELECT * FROM rules WHERE id = 'rules'")
    fun rules(): Flow<RulesEntity?>

    @Query("SELECT * FROM rules WHERE id = 'rules'")
    suspend fun rulesNow(): RulesEntity?

    @Upsert suspend fun upsert(rules: RulesEntity)

    @Query("SELECT * FROM rules WHERE dirty = 1") suspend fun dirtyRules(): List<RulesEntity>

    @Query("UPDATE rules SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markRulesClean(id: String, updatedAt: Long)

    @Transaction
    suspend fun applyRemote(rules: RulesEntity) { if (rulesNow()?.dirty != true) upsert(rules) }

    @Upsert suspend fun upsert(activity: ActivityEntity)
    @Upsert suspend fun upsert(reward: RewardEntity)
    @Upsert suspend fun upsert(grant: GrantEntity)
    @Upsert suspend fun upsert(window: WindowEntity)

    @Query("UPDATE grants SET deleted = 1, dirty = 1, updatedAt = :now WHERE id = :id")
    suspend fun deleteGrant(id: String, now: Long)

    @Query("UPDATE windows SET deleted = 1, dirty = 1, updatedAt = :now WHERE id = :id")
    suspend fun deleteWindow(id: String, now: Long)

    @Query("SELECT COUNT(*) FROM activities")
    suspend fun activityCount(): Int

    // ---- sync ----

    @Query("SELECT * FROM activities WHERE dirty = 1") suspend fun dirtyActivities(): List<ActivityEntity>
    @Query("SELECT * FROM rewards WHERE dirty = 1") suspend fun dirtyRewards(): List<RewardEntity>
    @Query("SELECT * FROM grants WHERE dirty = 1") suspend fun dirtyGrants(): List<GrantEntity>
    @Query("SELECT * FROM windows WHERE dirty = 1") suspend fun dirtyWindows(): List<WindowEntity>

    @Query("UPDATE activities SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markActivityClean(id: String, updatedAt: Long)

    @Query("UPDATE rewards SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markRewardClean(id: String, updatedAt: Long)

    @Query("UPDATE grants SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markGrantClean(id: String, updatedAt: Long)

    @Query("UPDATE windows SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun markWindowClean(id: String, updatedAt: Long)

    @Query("SELECT dirty FROM activities WHERE id = :id") suspend fun activityDirty(id: String): Boolean?
    @Query("SELECT dirty FROM rewards WHERE id = :id") suspend fun rewardDirty(id: String): Boolean?
    @Query("SELECT dirty FROM grants WHERE id = :id") suspend fun grantDirty(id: String): Boolean?
    @Query("SELECT dirty FROM windows WHERE id = :id") suspend fun windowDirty(id: String): Boolean?

    /** Apply a row from the server unless there is an unpushed local edit (which wins on next push). */
    @Transaction
    suspend fun applyRemote(activity: ActivityEntity) { if (activityDirty(activity.id) != true) upsert(activity) }

    @Transaction
    suspend fun applyRemote(reward: RewardEntity) { if (rewardDirty(reward.id) != true) upsert(reward) }

    @Transaction
    suspend fun applyRemote(grant: GrantEntity) { if (grantDirty(grant.id) != true) upsert(grant) }

    @Transaction
    suspend fun applyRemote(window: WindowEntity) { if (windowDirty(window.id) != true) upsert(window) }
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startMillis")
    fun all(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE endMillis IS NULL AND deleted = 0 ORDER BY startMillis DESC LIMIT 1")
    suspend fun running(): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SessionEntity)

    /** Stops whatever runs. A paused session ends where its pause began. */
    @Query("UPDATE sessions SET endMillis = CASE WHEN pausedAt IS NOT NULL AND pausedAt < :endMillis THEN MAX(pausedAt, startMillis) ELSE :endMillis END, syncedAt = NULL WHERE endMillis IS NULL")
    suspend fun stopRunning(endMillis: Long)

    @Query("UPDATE sessions SET endMillis = CASE WHEN pausedAt IS NOT NULL AND pausedAt < :endMillis THEN MAX(pausedAt, startMillis) ELSE :endMillis END, syncedAt = NULL WHERE id = :id AND endMillis IS NULL")
    suspend fun stop(id: String, endMillis: Long)

    /** Pauses the running activity. */
    @Query("UPDATE sessions SET pausedAt = :now, syncedAt = NULL WHERE endMillis IS NULL AND kind = 'ACTIVITY' AND pausedAt IS NULL AND deleted = 0")
    suspend fun pause(now: Long)

    /** Resumes the paused activity: the pause joins its paused time (at least 1 ms, so the state moves forward). */
    @Query("UPDATE sessions SET pausedMillis = pausedMillis + MAX(1, :now - pausedAt), pausedAt = NULL, syncedAt = NULL WHERE endMillis IS NULL AND pausedAt IS NOT NULL")
    suspend fun resume(now: Long)

    /**
     * The user stopped [sessionId] themselves: a break that paused it no longer starts it again
     * (see BreakResume). Only this device needs to know, so it isn't pushed.
     */
    @Query("UPDATE sessions SET targetId = 'break' WHERE kind = 'BREAK' AND targetId = :sessionId")
    suspend fun unlinkBreaks(sessionId: String)

    /** Ends a running work break early (its end was set when it started). */
    @Query("UPDATE sessions SET endMillis = :now, syncedAt = NULL WHERE kind = 'BREAK' AND startMillis <= :now AND endMillis > :now")
    suspend fun endBreaks(now: Long)

    /** Activity sessions with under a minute of running time aren't kept (they'd earn nothing). */
    @Query("UPDATE sessions SET deleted = 1, syncedAt = NULL WHERE kind = 'ACTIVITY' AND deleted = 0 AND endMillis IS NOT NULL AND " +
        "endMillis - startMillis - pausedMillis - (CASE WHEN pausedAt IS NULL THEN 0 ELSE MAX(0, endMillis - pausedAt) END) < 60000")
    suspend fun dropShortActivities()

    /** Days off (rule 22) that end after [afterMillis]: today's and planned ones. */
    @Query("SELECT * FROM sessions WHERE kind = 'DAY_OFF' AND deleted = 0 AND endMillis > :afterMillis")
    suspend fun daysOffEndingAfter(afterMillis: Long): List<SessionEntity>

    /** Rule 18: deleted sessions are ignored everywhere; the flag syncs to other devices. */
    @Query("UPDATE sessions SET deleted = 1, syncedAt = NULL WHERE id = :id")
    suspend fun delete(id: String)

    /** Single active session: stop whatever runs, then start the new one, atomically. */
    @Transaction
    suspend fun startExclusive(session: SessionEntity) {
        stopRunning(session.startMillis)
        insert(session)
    }

    // ---- sync ----

    @Query("SELECT * FROM sessions WHERE syncedAt IS NULL")
    suspend fun unsynced(): List<SessionEntity>

    /** Marks a pushed row done, unless it changed (stopped, paused or resumed) while being pushed. */
    @Query("UPDATE sessions SET syncedAt = :now WHERE id = :id AND endMillis IS :endMillis AND pausedMillis = :pausedMillis AND pausedAt IS :pausedAt")
    suspend fun markSynced(id: String, endMillis: Long?, pausedMillis: Long, pausedAt: Long?, now: Long)

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: String): SessionEntity?

    /**
     * Merge a session from the server: the earliest stop wins and a running copy never
     * reopens a stopped one (same rule as the server and Economy.normalize).
     */
    @Transaction
    suspend fun applyRemote(remote: SessionEntity, now: Long) {
        val local = byId(remote.id)
        if (local == null) {
            insert(remote.copy(syncedAt = now))
            return
        }
        val end = listOfNotNull(local.endMillis, remote.endMillis).minOrNull()
        // Pause states only move forward; the later one wins (Session.withPauseOf).
        val pause = local.toDomain().withPauseOf(remote.toDomain())
        val pausedAt = pause.pausedAt?.toEpochMilli()
        // If the local copy has a stop, deletion or pause the server doesn't know yet, keep it marked for pushing.
        val needsPush = (local.endMillis != null && (remote.endMillis == null || local.endMillis < remote.endMillis)) ||
            (local.deleted && !remote.deleted) ||
            (pause.pausedMillis != remote.pausedMillis || pausedAt != remote.pausedAt)
        insert(
            local.copy(
                endMillis = end, deleted = local.deleted || remote.deleted,
                pausedMillis = pause.pausedMillis, pausedAt = pausedAt,
                syncedAt = if (needsPush) null else now,
            ),
        )
    }

    /** Local changes waiting to be pushed, across all tables. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM activities WHERE dirty = 1) + (SELECT COUNT(*) FROM rewards WHERE dirty = 1) + " +
            "(SELECT COUNT(*) FROM grants WHERE dirty = 1) + (SELECT COUNT(*) FROM windows WHERE dirty = 1) + " +
            "(SELECT COUNT(*) FROM rules WHERE dirty = 1) + " +
            "(SELECT COUNT(*) FROM sessions WHERE syncedAt IS NULL)",
    )
    fun pendingCount(): Flow<Int>
}

/**
 * Something that happened, kept for stats (blocks hit, app usage, emergency unlocks, ...).
 * Append-only; pushed to the server and never pulled back. See [EventLog] for the types.
 */
@Entity(tableName = "events", indices = [Index("syncedAt"), Index("atMillis")])
data class EventEntity(
    @PrimaryKey val id: String,
    val atMillis: Long,
    val type: String,
    /** What it is about: a reward id, package name, website host, ... */
    val subject: String?,
    /** Extra fields as a JSON object. */
    val detail: String,
    val syncedAt: Long? = null,
)

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: EventEntity)

    @Query("SELECT * FROM events WHERE syncedAt IS NULL ORDER BY atMillis LIMIT :limit")
    suspend fun unsynced(limit: Int): List<EventEntity>

    @Query("UPDATE events SET syncedAt = :now WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>, now: Long)

    @Query("SELECT * FROM events WHERE atMillis >= :fromMillis ORDER BY atMillis")
    fun since(fromMillis: Long): Flow<List<EventEntity>>

    /** Keeps the phone's copy small; the server keeps everything. */
    @Query("DELETE FROM events WHERE syncedAt IS NOT NULL AND atMillis < :beforeMillis")
    suspend fun pruneSynced(beforeMillis: Long)
}

@Database(
    entities = [
        ActivityEntity::class, RewardEntity::class, GrantEntity::class, WindowEntity::class,
        SessionEntity::class, RulesEntity::class, EventEntity::class, ConfigVersionEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao
    abstract fun sessionDao(): SessionDao
    abstract fun eventDao(): EventDao
    abstract fun configVersionDao(): ConfigVersionDao

    companion object {
        /** v2: sync bookkeeping (dirty/updatedAt) and soft deletes for grants and windows. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("activities", "rewards", "grants", "windows")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE $table ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                }
                db.execSQL("ALTER TABLE grants ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE windows ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE sessions SET syncedAt = NULL")
            }
        }

        /**
         * v3: points. Activities earn points per minute, rewards cost points per minute, plus the
         * rules table. Existing rewards cost 3 pt/min and activities are converted so every
         * balance means the same as before (a 3:1 activity earns 1 pt/min).
         */
        /** v4: prepaid rewards. PURCHASE rows carry the minutes bought. */
        /** v10: pausing an activity. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN pausedMillis INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN pausedAt INTEGER")
            }
        }

        /** v9: work break started with a button. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rules ADD COLUMN breakMinutes INTEGER NOT NULL DEFAULT 30")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE activities ADD COLUMN countsProductive INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE activities ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE activities ADD COLUMN icon TEXT")
                db.execSQL("ALTER TABLE activities ADD COLUMN color INTEGER")
                db.execSQL("ALTER TABLE rewards ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE rewards ADD COLUMN icon TEXT")
                db.execSQL("ALTER TABLE rewards ADD COLUMN color INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS config_versions (sinceMillis INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(sinceMillis))")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS events (id TEXT NOT NULL, atMillis INTEGER NOT NULL, type TEXT NOT NULL, " +
                        "subject TEXT, detail TEXT NOT NULL, syncedAt INTEGER, PRIMARY KEY(id))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_events_syncedAt ON events (syncedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_events_atMillis ON events (atMillis)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rules ADD COLUMN workMinutes TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE rules ADD COLUMN workMinutesB TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE rules ADD COLUMN weekAMonday TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN minutes INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE activities_new (id TEXT NOT NULL, name TEXT NOT NULL, earnMilli INTEGER NOT NULL, " +
                        "work INTEGER NOT NULL, archived INTEGER NOT NULL, dirty INTEGER NOT NULL DEFAULT 1, " +
                        "updatedAt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(id))",
                )
                db.execSQL(
                    "INSERT INTO activities_new (id, name, earnMilli, work, archived, dirty, updatedAt) " +
                        "SELECT id, name, (rewardMinutes * 3000) / activityMinutes, 0, archived, 1, updatedAt FROM activities",
                )
                db.execSQL("DROP TABLE activities")
                db.execSQL("ALTER TABLE activities_new RENAME TO activities")

                db.execSQL("ALTER TABLE rewards ADD COLUMN costMilli INTEGER NOT NULL DEFAULT 1000")
                db.execSQL("UPDATE rewards SET costMilli = 3000, dirty = 1")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS rules (id TEXT NOT NULL, workMinutesPerDay INTEGER NOT NULL, " +
                        "workMinutesPerWeek INTEGER NOT NULL, workDays TEXT NOT NULL, productiveMinutesPerDay INTEGER NOT NULL, " +
                        "weeklyReset INTEGER NOT NULL, dirty INTEGER NOT NULL DEFAULT 1, updatedAt INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY(id))",
                )
            }
        }
    }
}
