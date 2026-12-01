package app.rhyvia.android.core.database

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Bounded read-through offline cache entities (ADR-0004).
 * Room runs on Android OS framework SQLite (zero bundled native .so binaries).
 * Account-specific private state must be cleared via clearAccountScopedProfile() on logout/deletion.
 */
@Entity(tableName = "cached_games")
data class CachedGameEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val shortName: String,
    val publisher: String,
    val accentColor: String?,
    val isActive: Boolean,
    val sortOrder: Int,
    val createdAt: String?,
    val cachedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
)

@Entity(tableName = "cached_recent_songs")
data class CachedSongEntity(
    @PrimaryKey val id: String,
    val gameId: String,
    val gameSlug: String,
    val gameName: String,
    val externalId: String?,
    val title: String,
    val artist: String,
    val genre: String,
    val bpmText: String?,
    val versionAdded: String?,
    val releaseDate: String?,
    val jacketUrl: String?,
    val youtubeUrl: String?,
    val isLocked: Boolean,
    val maxLevel: Double?,
    val minLevel: Double?,
    val lastAccessedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
)

@Entity(
    tableName = "cached_song_charts",
    foreignKeys = [
        ForeignKey(
            entity = CachedSongEntity::class,
            parentColumns = ["id"],
            childColumns = ["songId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["songId"])],
)
data class CachedSongChartEntity(
    @PrimaryKey val id: String,
    val songId: String,
    val chartType: String,
    val difficulty: String,
    val levelDisplay: String,
    val levelValue: Double?,
    val noteDesigner: String?,
    val totalNotes: Int?,
    val youtubeUrl: String?,
)

data class CachedSongWithCharts(
    @Embedded val song: CachedSongEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "songId",
    )
    val charts: List<CachedSongChartEntity>,
)

@Entity(
    tableName = "cached_recent_venues",
    indices = [Index(value = ["slug"], unique = true)],
)
data class CachedRecentVenueEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val city: String,
    val countryCode: String,
    val payloadJson: String,
    val lastViewedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
)

@Entity(
    tableName = "cached_viewport_venues",
    indices = [Index(value = ["lat", "lng"])],
)
data class CachedViewportVenueEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val lat: Double,
    val lng: Double,
    val payloadJson: String,
    val lastAccessedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
)

@Entity(tableName = "cached_account_profile")
data class CachedAccountProfileEntity(
    @PrimaryKey val userId: String,
    val username: String,
    val displayName: String?,
    val bio: String? = null,
    val homeCountry: String? = null,
    val role: String,
    val isBanned: Boolean,
    val cachedAtEpochMs: Long,
)

@Entity(
    tableName = "cached_forum_threads",
    indices = [Index(value = ["categoryId"]), Index(value = ["lastAccessedAtEpochMs"])],
)
data class CachedForumThreadEntity(
    @PrimaryKey val id: String,
    val categoryId: String,
    val title: String,
    val payloadJson: String,
    val lastAccessedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
)

@Entity(
    tableName = "cached_forum_posts",
    foreignKeys = [
        ForeignKey(
            entity = CachedForumThreadEntity::class,
            parentColumns = ["id"],
            childColumns = ["threadId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["threadId", "createdAt"])],
)
data class CachedForumPostEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val createdAt: String,
    val payloadJson: String,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cached_games ORDER BY sortOrder ASC, name ASC")
    suspend fun getGames(): List<CachedGameEntity>

    @Query("SELECT MAX(fetchedAtEpochMs) FROM cached_games")
    suspend fun getMaxGamesFetchedAt(): Long?

    @Query("DELETE FROM cached_games")
    suspend fun clearGames()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGames(games: List<CachedGameEntity>)

    @Transaction
    @Query("SELECT * FROM cached_recent_songs ORDER BY lastAccessedAtEpochMs DESC, id ASC")
    suspend fun getAllSongsWithCharts(): List<CachedSongWithCharts>

    @Transaction
    @Query("SELECT * FROM cached_recent_songs WHERE id = :songId LIMIT 1")
    suspend fun getSongWithCharts(songId: String): CachedSongWithCharts?

    @Query("SELECT fetchedAtEpochMs FROM cached_recent_songs WHERE id = :songId LIMIT 1")
    suspend fun getSongFetchedAt(songId: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSong(song: CachedSongEntity)

    @Query("DELETE FROM cached_song_charts WHERE songId = :songId")
    suspend fun deleteChartsForSong(songId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCharts(charts: List<CachedSongChartEntity>)

    @Query("UPDATE cached_recent_songs SET lastAccessedAtEpochMs = :accessedAtEpochMs WHERE id = :songId")
    suspend fun touchSong(
        songId: String,
        accessedAtEpochMs: Long,
    )

    /**
     * Deterministic LRU eviction with stable tie-breaking (most recent access kept;
     * lexicographically smaller ID wins exact timestamp ties).
     * ForeignKey.CASCADE on cached_song_charts deletes child charts atomically.
     */
    @Query(
        """
        DELETE FROM cached_recent_songs
        WHERE id NOT IN (
            SELECT id FROM cached_recent_songs
            ORDER BY lastAccessedAtEpochMs DESC, id ASC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneSongsToCap(maxEntries: Int = CacheBounds.MAX_CACHED_SONGS)

    @Query("SELECT COUNT(*) FROM cached_recent_songs")
    suspend fun countSongs(): Int

    @Query("SELECT COUNT(*) FROM cached_song_charts")
    suspend fun countCharts(): Int

    @Query("SELECT * FROM cached_recent_venues ORDER BY lastViewedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentVenues(limit: Int = 50): List<CachedRecentVenueEntity>

    @Query("SELECT * FROM cached_recent_venues WHERE slug = :slug LIMIT 1")
    suspend fun getRecentVenueBySlug(slug: String): CachedRecentVenueEntity?

    @Query("SELECT fetchedAtEpochMs FROM cached_recent_venues WHERE id = :venueId LIMIT 1")
    suspend fun getRecentVenueFetchedAt(venueId: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVenue(venue: CachedRecentVenueEntity)

    @Query(
        """
        DELETE FROM cached_recent_venues
        WHERE id NOT IN (
            SELECT id FROM cached_recent_venues
            ORDER BY lastViewedAtEpochMs DESC, id ASC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneVenuesToCap(maxEntries: Int = CacheBounds.MAX_CACHED_VENUES)

    @Query("SELECT COUNT(*) FROM cached_recent_venues")
    suspend fun countRecentVenues(): Int

    @Query("SELECT * FROM cached_viewport_venues ORDER BY lastAccessedAtEpochMs DESC, id ASC")
    suspend fun getAllViewportVenues(): List<CachedViewportVenueEntity>

    @Query("SELECT fetchedAtEpochMs FROM cached_viewport_venues WHERE id = :venueId LIMIT 1")
    suspend fun getViewportVenueFetchedAt(venueId: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertViewportVenue(venue: CachedViewportVenueEntity)

    @Query(
        """
        DELETE FROM cached_viewport_venues
        WHERE id NOT IN (
            SELECT id FROM cached_viewport_venues
            ORDER BY lastAccessedAtEpochMs DESC, id ASC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneViewportVenuesToCap(maxEntries: Int = CacheBounds.MAX_CACHED_VIEWPORT_VENUES)

    @Query("SELECT COUNT(*) FROM cached_viewport_venues")
    suspend fun countViewportVenues(): Int

    @Query("SELECT * FROM cached_account_profile WHERE userId = :userId LIMIT 1")
    suspend fun getAccountProfile(userId: String): CachedAccountProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccountProfile(profile: CachedAccountProfileEntity)

    @Query("DELETE FROM cached_account_profile")
    suspend fun clearAccountScopedProfile()

    @Query("SELECT * FROM cached_forum_threads ORDER BY lastAccessedAtEpochMs DESC, id ASC LIMIT :limit")
    suspend fun getRecentForumThreads(limit: Int = CacheBounds.MAX_CACHED_FORUM_THREADS): List<CachedForumThreadEntity>

    @Query("SELECT * FROM cached_forum_threads WHERE id = :threadId LIMIT 1")
    suspend fun getForumThreadById(threadId: String): CachedForumThreadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertForumThreads(threads: List<CachedForumThreadEntity>)

    @Query("SELECT * FROM cached_forum_posts WHERE threadId = :threadId ORDER BY createdAt ASC")
    suspend fun getForumPosts(threadId: String): List<CachedForumPostEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertForumPosts(posts: List<CachedForumPostEntity>)

    @Query(
        """
        DELETE FROM cached_forum_threads
        WHERE id NOT IN (
            SELECT id FROM cached_forum_threads
            ORDER BY lastAccessedAtEpochMs DESC, id ASC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun pruneForumThreadsToCap(maxEntries: Int = CacheBounds.MAX_CACHED_FORUM_THREADS)

    @Query("SELECT COUNT(*) FROM cached_forum_threads")
    suspend fun countForumThreads(): Int
}

object CacheBounds {
    const val MAX_CACHED_SONGS = 500
    const val MAX_CACHED_VENUES = 50
    const val MAX_CACHED_VIEWPORT_VENUES = 500
    const val MAX_CACHED_FORUM_THREADS = 50
    const val GAMES_TTL_MS = 24L * 60L * 60L * 1000L
    const val SONGS_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    const val VIEWPORT_VENUES_TTL_MS = 5L * 60L * 1000L
    const val VENUE_DETAIL_TTL_MS = 15L * 60L * 1000L
    const val FORUM_TTL_MS = 10L * 60L * 1000L

    fun isStale(
        cachedAtEpochMs: Long,
        nowEpochMs: Long,
        ttlMs: Long,
    ): Boolean = nowEpochMs - cachedAtEpochMs > ttlMs
}

object RhyviaDatabaseMigrations {
    /**
     * Upgrades M1 v1 disposable read-through cache to M2 v2 normalized songs + charts schema
     * with ForeignKey CASCADE integrity and monotonic fetchedAtEpochMs timestamps.
     */
    val MIGRATION_1_2: Migration =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS cached_games")
                db.execSQL("DROP TABLE IF EXISTS cached_recent_songs")
                createGamesTable(db)
                createSongsTable(db)
                createSongChartsTable(db)
            }
        }

    private fun createGamesTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_games (
                id TEXT NOT NULL PRIMARY KEY,
                slug TEXT NOT NULL,
                name TEXT NOT NULL,
                shortName TEXT NOT NULL,
                publisher TEXT NOT NULL,
                accentColor TEXT,
                isActive INTEGER NOT NULL,
                sortOrder INTEGER NOT NULL,
                createdAt TEXT,
                cachedAtEpochMs INTEGER NOT NULL,
                fetchedAtEpochMs INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createSongsTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_recent_songs (
                id TEXT NOT NULL PRIMARY KEY,
                gameId TEXT NOT NULL,
                gameSlug TEXT NOT NULL,
                gameName TEXT NOT NULL,
                externalId TEXT,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                genre TEXT NOT NULL,
                bpmText TEXT,
                versionAdded TEXT,
                releaseDate TEXT,
                jacketUrl TEXT,
                youtubeUrl TEXT,
                isLocked INTEGER NOT NULL,
                maxLevel REAL,
                minLevel REAL,
                lastAccessedAtEpochMs INTEGER NOT NULL,
                fetchedAtEpochMs INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createSongChartsTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_song_charts (
                id TEXT NOT NULL PRIMARY KEY,
                songId TEXT NOT NULL,
                chartType TEXT NOT NULL,
                difficulty TEXT NOT NULL,
                levelDisplay TEXT NOT NULL,
                levelValue REAL,
                noteDesigner TEXT,
                totalNotes INTEGER,
                youtubeUrl TEXT,
                FOREIGN KEY(songId) REFERENCES cached_recent_songs(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_cached_song_charts_songId ON cached_song_charts(songId)",
        )
    }

    /**
     * Upgrades M2 v2 cache to M3 v3 adding `cached_viewport_venues` for bounded spatial fallback
     * and `fetchedAtEpochMs` + unique `slug` index on `cached_recent_venues`.
     */
    val MIGRATION_2_3: Migration =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS cached_recent_venues")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_recent_venues (
                        id TEXT NOT NULL PRIMARY KEY,
                        slug TEXT NOT NULL,
                        name TEXT NOT NULL,
                        city TEXT NOT NULL,
                        countryCode TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        lastViewedAtEpochMs INTEGER NOT NULL,
                        fetchedAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_cached_recent_venues_slug ON cached_recent_venues(slug)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_viewport_venues (
                        id TEXT NOT NULL PRIMARY KEY,
                        slug TEXT NOT NULL,
                        lat REAL NOT NULL,
                        lng REAL NOT NULL,
                        payloadJson TEXT NOT NULL,
                        lastAccessedAtEpochMs INTEGER NOT NULL,
                        fetchedAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_cached_viewport_venues_lat_lng " +
                        "ON cached_viewport_venues(lat, lng)",
                )
            }
        }

    /**
     * Upgrades M3 v3 cache to M5 v4 adding bounded forum thread/post cache tables and
     * nullable bio/homeCountry columns on `cached_account_profile`.
     */
    val MIGRATION_3_4: Migration =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_account_profile ADD COLUMN bio TEXT")
                db.execSQL("ALTER TABLE cached_account_profile ADD COLUMN homeCountry TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_forum_threads (
                        id TEXT NOT NULL PRIMARY KEY,
                        categoryId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        lastAccessedAtEpochMs INTEGER NOT NULL,
                        fetchedAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_cached_forum_threads_categoryId " +
                        "ON cached_forum_threads(categoryId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_cached_forum_threads_lastAccessedAtEpochMs " +
                        "ON cached_forum_threads(lastAccessedAtEpochMs)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_forum_posts (
                        id TEXT NOT NULL PRIMARY KEY,
                        threadId TEXT NOT NULL,
                        createdAt TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        FOREIGN KEY(threadId) REFERENCES cached_forum_threads(id) ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_cached_forum_posts_threadId_createdAt " +
                        "ON cached_forum_posts(threadId, createdAt)",
                )
            }
        }
}

@Database(
    entities = [
        CachedGameEntity::class,
        CachedSongEntity::class,
        CachedSongChartEntity::class,
        CachedRecentVenueEntity::class,
        CachedViewportVenueEntity::class,
        CachedAccountProfileEntity::class,
        CachedForumThreadEntity::class,
        CachedForumPostEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class RhyviaDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
}
