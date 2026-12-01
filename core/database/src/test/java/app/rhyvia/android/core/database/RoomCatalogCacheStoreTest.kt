package app.rhyvia.android.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongChart
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSortOption
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomCatalogCacheStoreTest {
    private lateinit var database: RhyviaDatabase
    private lateinit var store: RoomCatalogCacheStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, RhyviaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        store = RoomCatalogCacheStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun makeSong(
        index: Int,
        gameSlug: String = "maimai-dx",
        title: String = "Song %04d".format(index),
        level: Double = 12.0 + (index % 4),
    ): Song {
        val songId = "song-%04d".format(index)
        return Song(
            id = songId,
            gameId = "game-$gameSlug",
            gameSlug = gameSlug,
            gameName = if (gameSlug == "maimai-dx") "maimai DX" else "SOUND VOLTEX",
            title = title,
            artist = "Artist $index",
            genre = if (index % 2 == 0) "ORIGINAL" else "VARIETY",
            bpmText = "180",
            versionAdded = "PRiSM",
            releaseDate = "2025-01-%02d".format((index % 28) + 1),
            charts =
                listOf(
                    SongChart(
                        id = "$songId-expert",
                        chartType = "DX",
                        difficulty = "EXPERT",
                        levelDisplay = "12",
                        levelValue = 12.0,
                    ),
                    SongChart(
                        id = "$songId-master",
                        chartType = "DX",
                        difficulty = "MASTER",
                        levelDisplay = "${level.toInt()}",
                        levelValue = level,
                    ),
                ),
            maxLevel = level,
            minLevel = 12.0,
        )
    }

    @Test
    fun `enforces 500-song cap with deterministic LRU eviction, touch preservation, and cascade chart cleanup`() =
        runTest {
            val baseTime = 1_700_000_000_000L
            // Insert 520 songs with ascending access timestamps (song-0001 oldest, song-0520 newest)
            val batch1 = (1..500).map { makeSong(it) }
            store.upsertSongs(batch1, accessedAtEpochMs = baseTime, fetchedAtEpochMs = baseTime)
            assertThat(store.countSongs()).isEqualTo(500)
            assertThat(store.countCharts()).isEqualTo(1000)

            // Touch song-0499 (would otherwise be evicted on id tie-breaking) so it becomes most recently accessed
            store.touchSong("song-0499", accessedAtEpochMs = baseTime + 50_000L)

            // Insert 20 newer songs -> total 520 -> cap evicts 20 songs with oldest access & largest id tie-break
            val batch2 = (501..520).map { makeSong(it) }
            store.upsertSongs(batch2, accessedAtEpochMs = baseTime + 10_000L, fetchedAtEpochMs = baseTime + 10_000L)

            assertThat(store.countSongs()).isEqualTo(500)
            // Zero orphaned charts: 500 songs * 2 charts each = 1000
            assertThat(store.countCharts()).isEqualTo(1000)

            // Recently touched song-0499 MUST survive eviction
            assertThat(store.readSong("song-0499")).isNotNull()
            // Oldest tie-break victims song-0481..song-0500 (except touched 0499) evicted deterministically
            assertThat(store.readSong("song-0500")).isNull()
            assertThat(store.readSong("song-0001")).isNotNull()
            assertThat(store.readSong("song-0520")).isNotNull()
        }

    @Test
    fun `enforces 24h games TTL freshness, stale signaling, and prevents older responses overwriting newer cache`() =
        runTest {
            val t0 = 1_700_000_000_000L
            val freshGames =
                listOf(
                    Game("g1", "maimai-dx", "maimai DX New", "maimai DX", "SEGA", sortOrder = 1),
                )
            val olderGames =
                listOf(
                    Game("g1", "maimai-dx", "maimai DX Stale", "maimai DX", "SEGA", sortOrder = 1),
                )

            assertThat(store.saveGames(freshGames, fetchedAtEpochMs = t0 + 5_000L, cachedAtEpochMs = t0)).isTrue()
            // Older response (t0) MUST NOT overwrite newer (t0 + 5000)
            assertThat(store.saveGames(olderGames, fetchedAtEpochMs = t0, cachedAtEpochMs = t0)).isFalse()

            val freshSnap = store.readGames(nowEpochMs = t0 + CacheBounds.GAMES_TTL_MS - 1L)
            assertThat(freshSnap.isStale).isFalse()
            assertThat(freshSnap.games.single().name).isEqualTo("maimai DX New")

            val staleSnap = store.readGames(nowEpochMs = t0 + CacheBounds.GAMES_TTL_MS + 1L)
            assertThat(staleSnap.isStale).isTrue()
            assertThat(staleSnap.games.single().name).isEqualTo("maimai DX New")

            // Song older-response protection
            val newerSong = makeSong(1, title = "Newer Title")
            val olderSong = makeSong(1, title = "Older Title")
            store.upsertSongs(listOf(newerSong), accessedAtEpochMs = t0 + 2_000L, fetchedAtEpochMs = t0 + 2_000L)
            store.upsertSongs(listOf(olderSong), accessedAtEpochMs = t0 + 3_000L, fetchedAtEpochMs = t0 + 1_000L)
            assertThat(store.readSong("song-0001")?.title).isEqualTo("Newer Title")
        }

    @Test
    fun `supports offline filtering, sorting, and pagination`() =
        runTest {
            val t0 = 1_700_000_000_000L
            val songs =
                listOf(
                    makeSong(1, gameSlug = "maimai-dx", title = "Altale", level = 13.7),
                    makeSong(2, gameSlug = "maimai-dx", title = "Pandora Paradoxxx", level = 15.0),
                    makeSong(3, gameSlug = "sound-voltex", title = "Lachryma", level = 20.0),
                )
            store.upsertSongs(songs, accessedAtEpochMs = t0, fetchedAtEpochMs = t0)

            val offline =
                store.queryCachedSongs(
                    SongSearchQuery(
                        gameSlug = "maimai-dx",
                        minLevel = 13.5,
                        sort = SongSortOption.LEVEL_DESC,
                        includeFacets = true,
                    ),
                )
            assertThat(offline.songs.map { it.title }).containsExactly("Pandora Paradoxxx", "Altale").inOrder()
            assertThat(offline.facets?.versions).containsExactly("PRiSM")
        }

    @Test
    fun `rolls back interrupted writes and serializes concurrent refreshes safely`() =
        runTest {
            val t0 = 1_700_000_000_000L
            store.upsertSongs(listOf(makeSong(1)), accessedAtEpochMs = t0, fetchedAtEpochMs = t0)

            var rolledBack = false
            try {
                database.withTransaction {
                    database.cacheDao().upsertSong(
                        CachedSongEntity(
                            id = "corrupt-song",
                            gameId = "g",
                            gameSlug = "maimai-dx",
                            gameName = "maimai DX",
                            externalId = null,
                            title = "Should Roll Back",
                            artist = "None",
                            genre = "ORIGINAL",
                            bpmText = null,
                            versionAdded = null,
                            releaseDate = null,
                            jacketUrl = null,
                            youtubeUrl = null,
                            isLocked = false,
                            maxLevel = 10.0,
                            minLevel = 10.0,
                            lastAccessedAtEpochMs = t0,
                            fetchedAtEpochMs = t0,
                        ),
                    )
                    error("simulated write interruption")
                }
            } catch (_: IllegalStateException) {
                rolledBack = true
            }
            assertThat(rolledBack).isTrue()
            assertThat(store.readSong("corrupt-song")).isNull()
            assertThat(store.countSongs()).isEqualTo(1)

            val jobs =
                (1..6).map { worker ->
                    async {
                        val batch = ((worker * 100)..(worker * 100 + 25)).map { makeSong(it) }
                        store.upsertSongs(
                            batch,
                            accessedAtEpochMs = t0 + worker * 1_000L,
                            fetchedAtEpochMs = t0 + worker * 1_000L,
                        )
                    }
                }
            jobs.awaitAll()
            assertThat(store.countSongs()).isAtMost(CacheBounds.MAX_CACHED_SONGS)
            assertThat(store.countCharts()).isEqualTo(store.countSongs() * 2)
        }
}
