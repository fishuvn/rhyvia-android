# RHYVIA Android — M8.6 Media Integration

> Milestone M8.6 Media Infrastructure specification for `rhyvia-android` (zero paid SDKs, zero additional native `.so` binaries, zero problem-report attachment uploads).

## 1. Media API Contract

All authenticated media API calls target the active flavor's `RhyviaEnvironment.webOrigin` (configured in `app/build.gradle.kts`) and are parity-tested against the shared cross-platform golden fixture `m8-media-contract-golden.v1.json` (mirrored byte-identically under `core/model/src/test/resources/fixtures/` and `core/network/src/test/resources/fixtures/`).

| Endpoint | Method | Auth Headers | Purpose |
| :--- | :--- | :--- | :--- |
| `/api/v1/media/upload-authorizations` | `POST` | `Authorization: Bearer <jwt>`, `X-Rhyvia-Platform: android`, `X-Rhyvia-App-Version` | Issue a short-lived presigned R2 `PUT` grant (`201 Created`). |
| `<grant.url>` (Cloudflare R2 presigned URL) | `PUT` | **`grant.headers` ONLY** (e.g. `Content-Type`). **Never** send `Authorization`, `apikey`, or `X-Rhyvia-*` headers. | Direct-to-R2 binary upload. |
| `/api/v1/media/{mediaId}/complete` | `POST` | `Authorization: Bearer <jwt>`, `X-Rhyvia-Platform: android`, `X-Rhyvia-App-Version` | Verify stored bytes, strip/confirm metadata, publish variants (`200 OK`, idempotent replay supported). |
| `/api/v1/media/{mediaId}/url?variant={thumb\|card\|detail}` | `GET` | Optional `Authorization: Bearer <jwt>` (required for private media) | Resolve canonical public CDN variant URL or short-lived signed URL. |
| `/api/v1/media/{mediaId}` | `DELETE` | `Authorization: Bearer <jwt>`, `X-Rhyvia-Platform: android`, `X-Rhyvia-App-Version` | Delete owned media (`200 OK` deleted, `202 Accepted` queued with `retryable: true`). |

### Variant & Policy Constants (`MediaPolicyConstants`)

- **Approved variants**: `thumb` (`240px`), `card` (`640px`), `detail` (`1600px`).
- **Purpose variant sets**:
  - `avatar`: `thumb`, `card` (max upload `4 MB`, visibility `public`).
  - `venue_photo`: `thumb`, `card`, `detail` (max upload `8 MB`, visibility `public`).
  - `report_media`: `card`, `detail` (max upload `8 MB`, visibility `private` — **not exposed in Android upload UI**).
- **Allowed MIME types**: `image/jpeg`, `image/png`, `image/webp`, `image/avif`.
- **Decompression-bomb limits**: max `8192px` on any edge, max `25,000,000` total pixels (25 MP).
- **Backwards compatibility**: `PublicVenuePhoto` adds optional `mediaId` (`@SerialName("media_id")` with `@JsonNames("mediaId")`) and `variants: MediaVariantMap?` while preserving `media_url` fallback via `displayUrl(preferred)`.

## 2. Upload Lifecycle

Implemented across `MediaImagePreparer` (`app/media`), `MediaApiClient` (`core/network`), and `MediaUploadController` (`app/media`):

1. **`Preparing`**: `MediaImagePreparer` reads bounded bytes (max 24 MB raw stream cap), inspects bounds (`inJustDecodeBounds`), rejects >8192px / >25 MP inputs, applies EXIF orientation to pixels, downscales to `1600px` (`venue_photo`) or `640px` (`avatar`) without upscaling, and re-encodes via `Bitmap.compress` (`WEBP_LOSSY` on API 30+, `JPEG` on API 26–29) so EXIF GPS/device metadata is stripped before bytes leave the device.
2. **`Authorizing`**: `MediaApiClient.authorizeUpload` sends `POST /api/v1/media/upload-authorizations` with a UUID `clientRequestId`.
3. **`Uploading(percent)`**: `MediaApiClient.uploadBytesToPresignedUrl` executes `PUT` directly to the presigned R2 URL using strictly `grant.headers` and reports progress `0..100` via Ktor `onUpload`.
4. **`Finalizing`**: `MediaApiClient.completeUpload` sends `POST /api/v1/media/{mediaId}/complete` with the same `clientRequestId` plus optional venue photo metadata (`caption`, `photoType`, `cabinetId`).
5. **`Succeeded` / `Failed`**: On success, cached entries for `mediaId` and `entityId` are invalidated. On failure, the canonical `AppError` and `retryable` flag are surfaced directly with zero silent fallback.

### Variant-Aware Venue Gallery (`VenuePhotoGallerySection`)

- Horizontal venue photo strip strictly requests `MediaImageVariant.CARD` (`640px`), never full-resolution `DETAIL` images.
- Full-screen dialog preview requests `MediaImageVariant.DETAIL` (`1600px`).
- Missing URLs, decode errors, and network failures render explicit placeholder/retry states with WCAG-accessible labels.
- Problem-report attachment uploads are intentionally excluded (`MediaUploadController` rejects `MediaPurpose.REPORT_MEDIA`).

## 3. Image Caching & Privacy Behavior

`MediaImageCache` is a bounded, thread-safe in-memory LRU cache (`16 MB` / `128` entries default) keyed by `(cacheKey, MediaImageVariant)`.

- **Private media exclusion**: `MediaImageCache.put(...)` unconditionally refuses `MediaVisibility.PRIVATE` and any URL containing signed query markers (`X-Amz-Signature=`, `X-Amz-Credential=`, `X-Amz-Algorithm=`, `token=`).
- **Invalidation**: `invalidate(cacheKey)` evicts all variants (`thumb`, `card`, `detail`) for an updated or deleted media item.
- **Sign-out & account switching**:
  - `RhyviaApplication` (`AppConfigModule`) provides a `@Singleton MediaImageCache` and wires `mediaImageCache.clearAll()` into `AuthSessionCoordinator`'s `LocalCacheWiper`.
  - `AuthSessionCoordinator` invokes `wipeAccountScopedCaches()` on both `signOutLocally()` and `onSessionEstablished(newSession)` whenever `userId` changes.
  - `ProfileAndAccountController` and `MediaUploadController.resetForAccountSwitch()` additionally clear media caches and cancel in-flight uploads on sign-out, confirmed account deletion, or account switch.
- **Zero credential leakage to R2**: Presigned `PUT` requests never attach `Authorization: Bearer`, Supabase `apikey`, or `X-Rhyvia-*` headers.

## 4. Failure, Cancellation & Retry Behavior

- **Duplicate-submission lock**: `MediaUploadController.startUpload` uses an atomic in-flight guard (`AtomicBoolean`) so rapid double-taps are ignored while an upload is active.
- **Cancellation safety**: `MediaApiClient` and `MediaUploadController` always rethrow `CancellationException`. Calling `MediaUploadController.cancel()` cancels the active coroutine job, releases the lock, and returns cleanly to `Idle`.
- **Idempotent retry vs. expired authorization**:
  - Transient failures (`UNAVAILABLE`, `RATE_LIMITED`, `INTERNAL_ERROR`) keep `retryable = true`; calling `retry(session)` **preserves the exact `clientRequestId`** so the backend replays idempotently.
  - Expired grants (`HTTP 410` / `UPLOAD_EXPIRED`, mapped in both `MediaApiClient` and `SupabaseErrorMapper` with `retryable = true`) cause `retry(session)` to **rotate to a new UUID `clientRequestId`** so a fresh upload authorization is issued.
  - Terminal client errors (`VALIDATION_ERROR` 400, `FORBIDDEN` 403, `NOT_FOUND` 404, `UNAUTHENTICATED` 401) set `retryable = false` and refuse automatic/manual retry without user intervention.
- **Deletion retry**: `DELETE /api/v1/media/{mediaId}` handles both `200 OK` (`deleted`, `retryable = false`) and `202 Accepted` (`queued`, `retryable = true`), as well as idempotent `200 OK` when the storage object was already removed.

## 5. Configuration Requirements

Android never embeds R2 keys, S3 secrets, or Supabase service keys. Required build flavor properties (`app/build.gradle.kts`):

- `RHYVIA_WEB_ORIGIN` (already flavor-configured):
  - `dev`: `http://10.0.2.2:3000`
  - `staging`: `https://rhyvia-staging.vercel.app`
  - `prod`: `https://rhyvia.app`
- `STAGING_SUPABASE_URL` / `STAGING_SUPABASE_ANON_KEY` (staging flavor) and `PROD_SUPABASE_URL` / `PROD_SUPABASE_ANON_KEY` (prod flavor) via Gradle properties or CI secrets.

## 6. Android-Specific Constraints & Limitations

- **16 KB ELF alignment & `.so` allowlist**: `scripts/check_elf_alignment.sh` strictly allows only `libmaplibre.so`, `libandroidx.graphics.path.so`, and `libdatastore_shared_counter.so`. M8.6 adds **zero** third-party native libraries or paid SDKs, using only Android framework `BitmapFactory`, `android.media.ExifInterface` (API 24+, project `minSdk = 26`), and existing Ktor/Compose dependencies.
- **Zero-permission Photo Picker**: Image selection should use Android's system Photo Picker (`ActivityResultContracts.PickVisualMedia`), requiring zero `READ_MEDIA_IMAGES` or `READ_EXTERNAL_STORAGE` runtime permissions.
- **Encoding format by API level**: API 30+ encodes prepared uploads as `image/webp` (`Bitmap.CompressFormat.WEBP_LOSSY`); API 26–29 encodes as `image/jpeg` (`Bitmap.CompressFormat.JPEG`). AVIF decoding/encoding is handled server-side / via Cloudflare Image Transformations (`format=auto`).
- **Offline uploads**: Media uploads require active connectivity; failed uploads surface explicit retryable state rather than silently queuing unencrypted media blobs on disk.

## 7. Required Cloudflare Resources for Staging

Before enabling live staging uploads against `https://rhyvia-staging.vercel.app`, ensure the following Cloudflare resources are provisioned server-side (configured in the web/backend staging environment, never in the Android repo):

1. **Cloudflare R2 Staging Bucket** (e.g. `rhyvia-media-staging`):
   - CORS policy permitting `PUT` from client upload flows with allowed header `Content-Type` and exposed `ETag`.
   - Lifecycle rule expiring orphaned `pending_upload` objects after 24–48 hours as defense-in-depth alongside backend reconciliation.
2. **Custom Public Delivery Domain** (e.g. `media-staging.rhyvia.app`) connected to the staging R2 bucket (public read for `m/vp/*` and `m/av/*` prefixes; private prefixes blocked from unauthenticated public reads).
3. **Cloudflare Image Transformations** enabled on the staging delivery zone so `/cdn-cgi/image/width={240|640|1600},fit=scale-down,format=auto,metadata=none/...` variant URLs serve resized WebP/AVIF derivatives.
4. **Scoped R2 S3 API Token** (object read/write/delete on the staging bucket only) stored exclusively in the staging backend environment variables (`R2_ACCOUNT_ID`, `R2_BUCKET`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `MEDIA_PUBLIC_BASE_URL`).
