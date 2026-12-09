package app.timeeconomy.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "activities")
data class ActivityEntity(
    @PrimaryKey val id: String,
    val name: String,
    val activityMinutes: Int,
    val rewardMinutes: Int,
    val archived: Boolean = false,
)

@Entity(tableName = "rewards")
data class RewardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val packages: Set<String>,
    val domains: Set<String>,
    val hardBlock: Boolean,
    val archived: Boolean = false,
)

@Entity(tableName = "grants")
data class GrantEntity(
    @PrimaryKey val id: String,
    val name: String,
    val minutesPerDay: Int,
    val rewardIds: Set<String>,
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
)

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val targetId: String,
    val startMillis: Long,
    val endMillis: Long?,
    /** Set when the server has acknowledged this version of the row (used by sync, M3). */
    val syncedAt: Long? = null,
)

class Converters {
    @TypeConverter
    fun fromSet(value: Set<String>): String = value.joinToString("\n")

    @TypeConverter
    fun toSet(value: String): Set<String> = value.split("\n").filter { it.isNotBlank() }.toSet()
}

@Dao
interface ConfigDao {
    @Query("SELECT * FROM activities ORDER BY name")
    fun activities(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM rewards ORDER BY name")
    fun rewards(): Flow<List<RewardEntity>>

    @Query("SELECT * FROM grants ORDER BY name")
    fun grants(): Flow<List<GrantEntity>>

    @Query("SELECT * FROM windows ORDER BY type, startMinute")
    fun windows(): Flow<List<WindowEntity>>

    @Upsert suspend fun upsert(activity: ActivityEntity)
    @Upsert suspend fun upsert(reward: RewardEntity)
    @Upsert suspend fun upsert(grant: GrantEntity)
    @Upsert suspend fun upsert(window: WindowEntity)

    @Query("DELETE FROM grants WHERE id = :id")
    suspend fun deleteGrant(id: String)

    @Query("DELETE FROM windows WHERE id = :id")
    suspend fun deleteWindow(id: String)

    @Query("SELECT COUNT(*) FROM activities")
    suspend fun activityCount(): Int
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startMillis")
    fun all(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE endMillis IS NULL ORDER BY startMillis DESC LIMIT 1")
    suspend fun running(): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SessionEntity)

    @Query("UPDATE sessions SET endMillis = :endMillis, syncedAt = NULL WHERE endMillis IS NULL")
    suspend fun stopRunning(endMillis: Long)

    @Query("UPDATE sessions SET endMillis = :endMillis, syncedAt = NULL WHERE id = :id AND endMillis IS NULL")
    suspend fun stop(id: String, endMillis: Long)

    /** Single active session: stop whatever runs, then start the new one, atomically. */
    @Transaction
    suspend fun startExclusive(session: SessionEntity) {
        stopRunning(session.startMillis)
        insert(session)
    }
}

@Database(
    entities = [ActivityEntity::class, RewardEntity::class, GrantEntity::class, WindowEntity::class, SessionEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao
    abstract fun sessionDao(): SessionDao
}
