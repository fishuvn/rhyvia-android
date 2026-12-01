package app.rhyvia.android.core.database

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/**
 * Bounded read-through offline cache entities (ADR-0004).
 * Room runs on Android OS framework SQLite (zero bundled native .so binaries).
 * Account-specific private state must be cleared via clearAccountScopedData() on logout/deletion.
 */
@Entity(tableName = "cached_games")
data class CachedGameEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val shortName: String,
    val publisher: String,
    val accentColor: String?,
    val sortOrder: Int,
    val cachedAtEpochMs: Long,
)

@Entity(tableName = "cached_recent_songs")
data class CachedRecentSongEntity(
    @PrimaryKey val id: String,
    val gameId: String,
    val title: String,
    val artist: String,
    val genre: String,
    val payloadJson: String,
    val lastViewedAtEpochMs: Long,
)

@Entity(tableName = "cached_recent_venues")
data class CachedRecentVenueEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val city: String,
    val countryCode: String,
    val payloadJson: String,
    val lastViewedAtEpochMs: Long,
)

@Entity(tableName = "cached_account_profile")
data class CachedAccountProfileEntity(
    @PrimaryKey val userId: String,
    val username: String,
    val displayName: String?,
    val role: String,
    val isBanned: Boolean,
    val cachedAtEpochMs: Long,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cached_games ORDER BY sortOrder ASC")
    suspend fun getGames(): List<CachedGameEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGames(games: List<CachedGameEntity>)

    @Query("SELECT * FROM cached_recent_songs ORDER BY lastViewedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentSongs(limit: Int = 50): List<CachedRecentSongEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSong(song: CachedRecentSongEntity)

    @Query(
        """
        DELETE FROM cached_recent_songs
        WHERE id NOT IN (
            SELECT id FROM cached_recent_songs
            ORDER BY lastViewedAtEpochMs DESC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneSongsToCap(maxEntries: Int = CacheBounds.MAX_CACHED_SONGS)

    @Query("SELECT * FROM cached_recent_venues ORDER BY lastViewedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentVenues(limit: Int = 50): List<CachedRecentVenueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVenue(venue: CachedRecentVenueEntity)

    @Query(
        """
        DELETE FROM cached_recent_venues
        WHERE id NOT IN (
            SELECT id FROM cached_recent_venues
            ORDER BY lastViewedAtEpochMs DESC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneVenuesToCap(maxEntries: Int = CacheBounds.MAX_CACHED_VENUES)

    @Query("SELECT * FROM cached_account_profile WHERE userId = :userId LIMIT 1")
    suspend fun getAccountProfile(userId: String): CachedAccountProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccountProfile(profile: CachedAccountProfileEntity)

    @Query("DELETE FROM cached_account_profile")
    suspend fun clearAccountScopedProfile()
}

object CacheBounds {
    const val MAX_CACHED_SONGS = 500
    const val MAX_CACHED_VENUES = 50
    const val GAMES_TTL_MS = 24L * 60L * 60L * 1000L
    const val SONGS_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    fun isStale(
        cachedAtEpochMs: Long,
        nowEpochMs: Long,
        ttlMs: Long,
    ): Boolean = nowEpochMs - cachedAtEpochMs > ttlMs
}

@Database(
    entities = [
        CachedGameEntity::class,
        CachedRecentSongEntity::class,
        CachedRecentVenueEntity::class,
        CachedAccountProfileEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class RhyviaDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
}
