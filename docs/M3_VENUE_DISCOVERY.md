# RHYVIA Android - M3.4 Cabinet-Aware Venue Discovery Contract & Architecture

## 1. Backend API Contract (M3.2 Authoritative Reference)

All endpoints run against `RhyviaEnvironment.webOrigin` (`https://rhyvia.fishu.io.vn` in production, `https://rhyvia-staging.vercel.app` in staging, `http://10.0.2.2:3000` in local dev) and require no authentication (`security: []`).

### `GET /api/venues/bounds`
- **Query parameters**:
  - `minLat`, `maxLat` (`-90..90`, `minLat <= maxLat`)
  - `minLng`, `maxLng` (`-1080..1080`, supports antimeridian crossing where `minLng > maxLng` and MapLibre unwrapped bounds)
  - `games` (optional comma-separated canonical game slugs)
  - `verifiedOnly` (`true` when enabled)
  - `workingOnly` (`true` when enabled)
  - `minCabinets` (`0..10000`, default `0`)
  - `status` (`active | temporarily_closed | permanently_closed | all`; omitted excludes `permanently_closed`)
  - `limit` (`1..500`, default `500`)
  - `q` (optional keyword filter, max `100` chars)
- **Success (`200`)**:
  - `venues: VenueSummary[]`
  - `configured: Boolean` (`false` surfaces explicit unconfigured backend state)
  - `meta: { count, totalInBounds, truncated, limit }`
  - `Cache-Control: public, s-maxage=30, stale-while-revalidate=120`
- **Errors**: `400` validation error (non-retryable), `429` rate limited (`Retry-After` header parsed and surfaced without blind immediate retry), `500` server error.

### `GET /api/venues/nearby`
- **Query parameters**: `lat`, `lng`, `radiusKm` (`1..250`), `games`, `verifiedOnly`, `workingOnly`, `minCabinets`, `status`, `limit` (`1..100`), `offset`, `q`.
- **Success (`200`)**: `{ venues: VenueSummary[], configured: Boolean, meta: { lat, lng, radiusKm, count, limit, offset } }` where each item includes `distance_km`.

### `GET /api/venues/{slug}`
- **Path validation**: `^[a-z0-9]+(?:-[a-z0-9]+)*$` (`1..80` chars); invalid slugs fail fast client-side before network dispatch.
- **Success (`200`)**: `{ venue: PublicVenueDetail, games: VenueGameAggregate[], cabinets: PublicVenueCabinet[], photos: PublicVenuePhoto[] }`.
- **Privacy**: Strictly public venue and cabinet fields. Zero reporter IDs, reporter usernames, uploader IDs, or private moderation notes are parsed, rendered, or cached.
- **Errors**: `400`, `404`, `429` (`Retry-After`), `500`, `503` (unconfigured).

### `GET /api/v1/meta`
- Supplies dynamic `mapStyles.light` and `mapStyles.dark` OpenFreeMap style URLs, falling back to `https://tiles.openfreemap.org/styles/liberty` and `https://tiles.openfreemap.org/styles/dark` when offline or unconfigured.

## 2. Inventory & Clustering Semantics (`CabinetClusterEngine` v1)

- **Physical vs Working**: `total_cabinet_count` counts approved physical rows in `venue_cabinets`. Open high-severity `problem_reports` reduce `working_count` only, never `total_cabinet_count`.
- **Inventory Status**:
  - `confirmed`: `total_cabinet_count > 0` -> badge shows numeric count (`999+` when `>= 1000`).
  - `zero_confirmed`: `total_cabinet_count == 0 && is_verified == true` -> badge shows `0`.
  - `unknown`: `total_cabinet_count == 0 && is_verified == false` -> badge shows `?` (never `0`), contributes `0` to cluster `totalCabinets`, and increments `unknownInventoryVenueCount`.
- **Freshness Separation**: `verified_at` (moderator verification) and `last_inventory_confirmed_at` (community cabinet confirmation) are displayed in separate labeled rows and never conflated.
- **Deterministic Clustering Parity**: `app.rhyvia.android.core.model.CabinetClusterEngine` matches `maimap/lib/venues/cluster-engine.ts` (`engineVersion = 1`, `clusterPixelRadius = 52`, `individualMinZoom = 14`, `colocatedDistanceMeters = 15`, 0.5-step zoom quantization, UTF-8 FNV-1a 32-bit cluster IDs, codepoint `id ASC` ordering, antimeridian-safe Mercator projection & circular-mean centroid) and is verified directly against `venue-clustering-golden.v1.json`.
- **Truncation Honesty**: When `meta.truncated == true`, `isExhaustive` is `false` and the UI displays an explicit warning instructing the user to zoom in rather than presenting partial totals as exhaustive.

## 3. Room Cache & Cancellation Policy (Room v3, `MIGRATION_2_3`)

- **Recent Venue Details (`cached_recent_venues`)**: Max **50** entries LRU (`lastViewedAtEpochMs DESC, id ASC`), **15-minute** freshness TTL (`CacheBounds.VENUE_DETAIL_TTL_MS`), public `PublicVenueDetailResponse` JSON only.
- **Bounded Viewport Venues (`cached_viewport_venues`)**: Max **500** `VenueSummary` entries LRU (`lastAccessedAtEpochMs DESC, id ASC`), **5-minute** freshness TTL (`CacheBounds.VIEWPORT_VENUES_TTL_MS`), antimeridian-safe spatial bounds lookup for offline/stale fallback.
- **Monotonic Writes**: Incoming responses with `fetchedAtEpochMs < existingFetchedAtEpochMs` never overwrite newer cached records.
- **Cancellation & Request Ordering**: `VenueDiscoveryController` cancels superseded viewport/detail `Job`s and enforces monotonic request sequence IDs so out-of-order completions never overwrite newer map state.
- **Location**: Foreground one-shot location via Android framework `LocationManager` (`ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` only; zero continuous tracking, zero `ACCESS_BACKGROUND_LOCATION`).
