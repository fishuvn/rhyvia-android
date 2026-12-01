package app.rhyvia.android.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideRhyviaDatabase(
        @ApplicationContext context: Context,
    ): RhyviaDatabase =
        Room
            .databaseBuilder(
                context,
                RhyviaDatabase::class.java,
                "rhyvia_cache.db",
            ).addMigrations(
                RhyviaDatabaseMigrations.MIGRATION_1_2,
                RhyviaDatabaseMigrations.MIGRATION_2_3,
                RhyviaDatabaseMigrations.MIGRATION_3_4,
            )
            // Disposable read-through cache (ADR-0004): safe destructive fallback only for unmigrated schemas
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideCacheDao(db: RhyviaDatabase): CacheDao = db.cacheDao()

    @Provides
    @Singleton
    fun provideCatalogCacheStore(db: RhyviaDatabase): CatalogCacheStore = RoomCatalogCacheStore(db)

    @Provides
    @Singleton
    fun provideVenueCacheStore(db: RhyviaDatabase): VenueCacheStore = RoomVenueCacheStore(db)

    @Provides
    @Singleton
    fun provideForumCacheStore(db: RhyviaDatabase): ForumCacheStore = RoomForumCacheStore(db)
}
