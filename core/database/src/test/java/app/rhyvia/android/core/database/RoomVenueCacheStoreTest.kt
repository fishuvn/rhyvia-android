package app.rhyvia.android.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rhyvia.android.core.model.CabinetCondition
import app.rhyvia.android.core.model.InventoryStatus
import app.rhyvia.android.core.model.PaymentType
import app.rhyvia.android.core.model.PublicVenueCabinet
import app.rhyvia.android.core.model.PublicVenueDetail
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueGameAggregate
import app.rhyvia.android.core.model.VenueStatus
import app.rhyvia.android.core.model.VenueSummary
import app.rhyvia.android.core.model.ViewportBounds
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomVenueCacheStoreTest {
    private lateinit var database: RhyviaDatabase
    private lateinit var store: RoomVenueCacheStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, RhyviaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        store = RoomVenueCacheStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun makeSummary(
        index: Int,
        lat: Double = 35.66 + index * 0.001,
        lng: Double = 139.70 + index * 0.001,
        name: String = "Venue %03d".format(index),
        cabs: Int = 8,
    ): VenueSummary =
        VenueSummary(
            id = "venue-%03d".format(index),
            slug = "venue-%03d".format(index),
            name = name,
            address = "1-2-3 District",
            city = "Tokyo",
            countryCode = "JP",
            lat = lat,
            lng = lng,
            status = VenueStatus.ACTIVE,
            isVerified = true,
            totalCabinetCount = cabs,
            inventoryStatus = if (cabs > 0) InventoryStatus.CONFIRMED else InventoryStatus.ZERO_CONFIRMED,
            games =
                if (cabs > 0) {
                    listOf(
                        VenueGameAggregate(
                            slug = "maimai-dx",
                            name = "maimai DX",
                            shortName = "maimai",
                            cabinetCount = cabs,
                            workingCount = cabs,
                        ),
                    )
                } else {
                    emptyList()
                },
        )

    private fun makeDetail(
        index: Int,
        name: String = "Venue Detail %03d".format(index),
    ): PublicVenueDetailResponse =
        PublicVenueDetailResponse(
            venue =
                PublicVenueDetail(
                    id = "detail-%03d".format(index),
                    slug = "venue-%03d".format(index),
                    name = name,
                    address = "1-1 Main",
                    city = "Tokyo",
                    countryCode = "JP",
                    lat = 35.66,
                    lng = 139.70,
                    status = VenueStatus.ACTIVE,
                    isVerified = true,
                    verifiedAt = "2026-10-15T09:30:00Z",
                    lastInventoryConfirmedAt = "2026-11-28T14:20:00Z",
                    totalCabinetCount = 4,
                    workingCabinetCount = 4,
                    inventoryStatus = InventoryStatus.CONFIRMED,
                    openReportsCount = 0,
                    openHighSeverityReportsCount = 0,
                    updatedAt = "2026-11-28T14:20:00Z",
                ),
            cabinets =
                listOf(
                    PublicVenueCabinet(
                        id = "cab-$index",
                        label = "maimai #1",
                        paymentType = PaymentType.COINS,
                        condition = CabinetCondition.WORKING,
                        isWorking = true,
                    ),
                ),
        )

    @Test
    fun `caches viewport venues with antimeridian lookup, stale TTL, and older-response protection`() =
        runTest {
            val t0 = 1_700_000_000_000L
            val fijiWest = makeSummary(1, lat = -16.82, lng = 179.85, name = "Fiji West")
            val fijiEast = makeSummary(2, lat = -16.84, lng = -179.85, name = "Fiji East")
            val tokyo = makeSummary(3, lat = 35.66, lng = 139.70, name = "Tokyo Center")

            store.saveViewportVenues(
                venues = listOf(fijiWest, fijiEast, tokyo),
                accessedAtEpochMs = t0,
                fetchedAtEpochMs = t0 + 5_000L,
            )

            // Older response MUST NOT overwrite newer cache entry
            val staleTokyo = tokyo.copy(name = "Old Tokyo Name")
            store.saveViewportVenues(listOf(staleTokyo), accessedAtEpochMs = t0 + 6_000L, fetchedAtEpochMs = t0)

            val antimeridianQuery =
                VenueBoundsQuery(
                    bounds = ViewportBounds(minLat = -20.0, minLng = 175.0, maxLat = -15.0, maxLng = -175.0),
                )
            val fresh = store.queryViewportVenues(antimeridianQuery, nowEpochMs = t0 + 6_000L)
            assertThat(fresh.isStale).isFalse()
            assertThat(fresh.venues.map { it.name }).containsExactly("Fiji East", "Fiji West")

            val stale =
                store.queryViewportVenues(
                    VenueBoundsQuery(bounds = ViewportBounds(35.0, 139.0, 36.0, 140.0)),
                    nowEpochMs = t0 + CacheBounds.VIEWPORT_VENUES_TTL_MS + 10_000L,
                )
            assertThat(stale.isStale).isTrue()
            assertThat(stale.venues.single().name).isEqualTo("Tokyo Center")
        }

    @Test
    fun `enforces 50-venue detail LRU cap and stores strictly public payloads`() =
        runTest {
            val t0 = 1_700_000_000_000L
            for (i in 1..60) {
                store.saveVenueDetail(
                    detail = makeDetail(i),
                    viewedAtEpochMs = t0 + i * 1_000L,
                    fetchedAtEpochMs = t0 + i * 1_000L,
                )
            }
            assertThat(store.countRecentVenueDetails()).isEqualTo(CacheBounds.MAX_CACHED_VENUES)
            assertThat(store.readVenueDetail("venue-060", nowEpochMs = t0 + 65_000L)).isNotNull()
            assertThat(store.readVenueDetail("venue-001", nowEpochMs = t0 + 65_000L)).isNull()

            val rawRow = database.cacheDao().getRecentVenueBySlug("venue-060")!!
            assertThat(rawRow.payloadJson).doesNotContain("reporter_id")
            assertThat(rawRow.payloadJson).doesNotContain("uploaded_by")
        }

    @Test
    fun `MIGRATION_2_3 preserves existing v2 games and account profile while creating v3 venue tables`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dbName = "rhyvia-migration-2-3-test.db"
            val dbFile = context.getDatabasePath(dbName)
            dbFile.parentFile?.mkdirs()
            dbFile.delete()

            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
                seedV2SchemaAndRows(sqlite)
            }

            val migrated =
                Room
                    .databaseBuilder(context, RhyviaDatabase::class.java, dbName)
                    .addMigrations(
                        RhyviaDatabaseMigrations.MIGRATION_2_3,
                        RhyviaDatabaseMigrations.MIGRATION_3_4,
                    )
                    .allowMainThreadQueries()
                    .build()
            try {
                val dao = migrated.cacheDao()
                assertThat(dao.getGames().map { it.slug }).containsExactly("maimai-dx")
                assertThat(dao.getAccountProfile("u1")?.username).isEqualTo("tester")

                val migratedStore = RoomVenueCacheStore(migrated)
                migratedStore.saveViewportVenues(listOf(makeSummary(1)), 1_000L, 1_000L)
                assertThat(migratedStore.countViewportVenues()).isEqualTo(1)
            } finally {
                migrated.close()
                context.deleteDatabase(dbName)
            }
        }

    private fun seedV2SchemaAndRows(sqlite: SQLiteDatabase) {
        val ddlStatements =
            listOf(
                "CREATE TABLE cached_games (id TEXT NOT NULL PRIMARY KEY, slug TEXT NOT NULL, name TEXT NOT NULL, " +
                    "shortName TEXT NOT NULL, publisher TEXT NOT NULL, accentColor TEXT, isActive INTEGER NOT NULL, " +
                    "sortOrder INTEGER NOT NULL, createdAt TEXT, cachedAtEpochMs INTEGER NOT NULL, " +
                    "fetchedAtEpochMs INTEGER NOT NULL)",
                "CREATE TABLE cached_recent_songs (id TEXT NOT NULL PRIMARY KEY, gameId TEXT NOT NULL, " +
                    "gameSlug TEXT NOT NULL, gameName TEXT NOT NULL, externalId TEXT, title TEXT NOT NULL, " +
                    "artist TEXT NOT NULL, genre TEXT NOT NULL, bpmText TEXT, versionAdded TEXT, releaseDate TEXT, " +
                    "jacketUrl TEXT, youtubeUrl TEXT, isLocked INTEGER NOT NULL, maxLevel REAL, minLevel REAL, " +
                    "lastAccessedAtEpochMs INTEGER NOT NULL, fetchedAtEpochMs INTEGER NOT NULL)",
                "CREATE TABLE cached_song_charts (id TEXT NOT NULL PRIMARY KEY, songId TEXT NOT NULL, " +
                    "chartType TEXT NOT NULL, difficulty TEXT NOT NULL, levelDisplay TEXT NOT NULL, " +
                    "levelValue REAL, noteDesigner TEXT, totalNotes INTEGER, youtubeUrl TEXT, " +
                    "FOREIGN KEY(songId) REFERENCES cached_recent_songs(id) ON DELETE CASCADE)",
                "CREATE INDEX index_cached_song_charts_songId ON cached_song_charts(songId)",
                "CREATE TABLE cached_recent_venues (id TEXT NOT NULL PRIMARY KEY, slug TEXT NOT NULL, " +
                    "name TEXT NOT NULL, city TEXT NOT NULL, countryCode TEXT NOT NULL, payloadJson TEXT NOT NULL, " +
                    "lastViewedAtEpochMs INTEGER NOT NULL)",
                "CREATE TABLE cached_account_profile (userId TEXT NOT NULL PRIMARY KEY, username TEXT NOT NULL, " +
                    "displayName TEXT, role TEXT NOT NULL, isBanned INTEGER NOT NULL, " +
                    "cachedAtEpochMs INTEGER NOT NULL)",
                "INSERT INTO cached_games VALUES ('g1','maimai-dx','maimai DX','maimai','SEGA',NULL,1,1,NULL,100,100)",
                "INSERT INTO cached_account_profile VALUES ('u1','tester','Tester','user',0,100)",
            )
        ddlStatements.forEach(sqlite::execSQL)
        sqlite.version = 2
    }
}
