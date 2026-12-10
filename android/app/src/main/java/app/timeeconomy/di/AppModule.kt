package app.timeeconomy.di

import android.content.Context
import androidx.room.Room
import app.timeeconomy.data.AppDatabase
import app.timeeconomy.data.Clock
import app.timeeconomy.data.ConfigDao
import app.timeeconomy.data.SessionDao
import app.timeeconomy.data.SystemClock
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "time-economy.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10)
            .build()

    @Provides fun configDao(db: AppDatabase): ConfigDao = db.configDao()
    @Provides fun sessionDao(db: AppDatabase): SessionDao = db.sessionDao()
    @Provides fun eventDao(db: AppDatabase): app.timeeconomy.data.EventDao = db.eventDao()
    @Provides fun configVersionDao(db: AppDatabase): app.timeeconomy.data.ConfigVersionDao = db.configVersionDao()

    /** Lives as long as the process; used for app-wide state such as the live economy. */
    @Provides
    @Singleton
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun clock(impl: SystemClock): Clock
}
