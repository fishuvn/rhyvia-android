# RHYVIA Android — M2 Catalog, YouTube Parity & Bounded Offline Cache

## 1. Authoritative Backend Contracts

- **Games Directory**: Public Supabase PostgREST `GET /rest/v1/games` (`is_active=eq.true`, ordered by `sort_order.asc,name.asc`, public anon key with RLS enforced; zero `service_role` keys). Falls back to the 14 canonical game entries only when Supabase is unconfigured in dev/preview builds (never fabricates songs or charts).
- **Song & Chart Database**: `GET {webOrigin}/api/songs` supporting `game`, `q`, `genre`, `difficulty`, `minLevel`, `maxLevel`, `version`, `sort` (`release_date_desc`, `level_desc`, `level_asc`, `title_asc`), `page` (`1..10000`), `limit` (`1..100`, default `24`), and `includeFacets=1`.
- **Safe Retries & Cancellation**: `CatalogApiClient` retries safe read-only GET requests at most once on transient `IOException` or HTTP `429`/`502`/`503`/`504`, never retries `400` validation errors, and never catches or swallows `CancellationException`.

## 2. YouTube Gameplay Query Parity (`YoutubeQueryBuilder`)

- Matches `maimap/lib/songs/youtube.ts` byte-for-byte via shared golden test vectors (`youtube-golden-vectors.v1.json`):
  - Trims `[gameName, title, difficulty, chartType, "gameplay"]`, omits blank parts, joins with single space, and serializes `search_query` using WHATWG `application/x-www-form-urlencoded` rules.
  - Strictly sanitizes curated YouTube URLs to HTTPS-only (`www.youtube.com`, `youtube.com`, `m.youtube.com`, `youtu.be`), default port, no userinfo, valid 11-char video ID, and optional integer `t` (`0..604800`).
  - Parses plus-tier and decimal chart levels (`13+` -> `13.7`, `14` -> `14.0`, `14.9` -> `14.9`).

## 3. Bounded Offline Cache Policy (`core:database`, Room v2)

- **Schema & Cascade Integrity**: Normalized `cached_games`, `cached_recent_songs`, and `cached_song_charts` with `ForeignKey(onDelete = ForeignKey.CASCADE)` and explicit `MIGRATION_1_2`. Evicting a song atomically deletes its child charts (zero orphans).
- **Bounds & TTL**:
  - Maximum **500** cached songs (`CacheBounds.MAX_CACHED_SONGS`).
  - **24-hour** Games TTL (`CacheBounds.GAMES_TTL_MS`).
- **Deterministic Eviction**: Keeps top 500 songs ordered by `lastAccessedAtEpochMs DESC, id ASC` (stable tie-breaking). Opening a song touches `lastAccessedAtEpochMs` to retain actively used songs.
- **Stale & Offline Behavior**: Stale cached games (>24h) and cached songs may be shown during network failure, always accompanied by an explicit non-color-only Offline / Stale warning pill (`StatusPill`).
- **Older-Response Protection**: Monotonic `fetchedAtEpochMs` prevents delayed older responses from overwriting newer cached games or songs.
- **Concurrency & Rollback**: All multi-table writes execute inside `database.withTransaction` guarded by a `Mutex`. No sensitive account data is cached in M2.
