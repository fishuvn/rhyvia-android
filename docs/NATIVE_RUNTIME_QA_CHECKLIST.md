# RHYVIA Android — Native Device & Emulator Runtime QA Checklist (M3)

> **Honest Coverage Boundary:** GitHub Actions CI (`ubuntu-latest`) verifies `ktlint`, `detekt`, Android Lint, JVM/Robolectric unit tests (including Room `MIGRATION_2_3`, `CabinetClusterEngine` golden parity, and HTTP 429 state handling), Debug APK assembly, and static 4-ABI / 16 KB ELF alignment via `scripts/check_elf_alignment.sh`. **CI does NOT run an Android emulator, live MapLibre GL Native GPU surface, OS location permission dialogs, TalkBack, or a physical Android device.** Complete every item below on real hardware (plus a 16 KB page-size emulator/device) against `https://staging.rhyvia.app` before release sign-off.

---

## 1. Prerequisites & Staging Build Installation

1. Confirm staging backend is live (`curl -fsSI https://staging.rhyvia.app/api/v1/meta`).
2. Obtain staging-only Supabase URL & anon key (never production keys).
3. Build and install the `staging` flavor (`applicationId = app.rhyvia.android.staging`, `RHYVIA_WEB_ORIGIN = https://staging.rhyvia.app`, `OAUTH_CALLBACK_SCHEME = rhyvia-staging`):
   ```bash
   ./gradlew :app:installStagingDebug \
     -PSTAGING_SUPABASE_URL="https://<STAGING_PROJECT_REF>.supabase.co" \
     -PSTAGING_SUPABASE_ANON_KEY="<STAGING_SUPABASE_ANON_KEY>"
   ```
4. Verify static 4-ABI + 16 KB ELF alignment on the built APK before launching:
   ```bash
   ./scripts/check_elf_alignment.sh app/build/outputs/apk/staging/debug/app-staging-debug.apk --debug
   ```
5. Target device matrix:
   - **Device A (Physical):** Android 14 or 15 ARM64 phone (`arm64-v8a`).
   - **Device B (16 KB Page-Size Verification):** Android 15 16 KB page-size emulator (`google_apis_playstore;arm64-v8a` or `x86_64` with 16 KB kernel) or Pixel 8/9 in 16 KB developer option mode. Confirm page size via `adb shell getconf PAGE_SIZE` -> **`16384`**.

---

## 2. Runtime Verification Checklist

Record **PASS / FAIL**, device model, Android API level, and screenshot/logcat evidence for each item.

### A. MapLibre GL Native Initialization & Vector Tiles
- [ ] Cold launch `app.rhyvia.android.staging` and open the Venues / Map tab.
- [ ] MapLibre GL Native canvas initializes cleanly with zero OpenGL/Vulkan crash or black frame.
- [ ] Live OpenFreeMap vector tiles render smoothly during pan and pinch-zoom.
- [ ] Switch Android system theme between Light and Dark: basemap style transitions cleanly between OpenFreeMap `liberty` (Daylight) and `dark` (Night).
- [ ] MapLibre / OpenFreeMap attribution control remains visible and unobstructed by bottom sheet or floating controls.

### B. Cabinet Markers, Cabinet-Aware Clusters & Co-Located Venues
- [ ] Individual markers display exact physical cabinet count (`12`, `4`, `999+` for `>= 1000`).
- [ ] Zooming out merges nearby venues into a single cluster displaying the **summed total cabinets** across all venues in that cluster (not the venue count).
- [ ] Tapping a cluster opens the cluster preview sheet showing summed cabinet total, venue count, and member list; tapping **Zoom in** expands into individual markers.
- [ ] Co-located venues (sharing coordinates within `15m`) remain grouped in a co-located cluster even at zoom `>= 14` and allow selecting each individual venue cleanly.

### C. Unknown Inventory (`?`) vs Confirmed Zero (`0`) & Freshness Separation
- [ ] Unverified venue with `0` recorded cabinets renders **`?`** (never `0`), contributes `0` to cluster sums, and displays separate unconfirmed count indicator.
- [ ] Moderator-verified venue with `0` cabinets renders **`0`** with confirmed-zero badge (`0 confirmed`), distinct from `?`.
- [ ] Venue detail sheet displays `verified_at` (Moderator verified) and `last_inventory_confirmed_at` (Inventory confirmed) as separate labeled rows — never conflated.
- [ ] When viewport exceeds server limit (`meta.truncated == true`), explicit truncation banner warns that counts are partial and prompts zooming in.

### D. Search & Filter Parity with Web
- [ ] Apply multi-game filter (e.g., `maimai DX` + `CHUNITHM`): marker cabinet counts and cluster totals recalculate to filtered game counts only; list stays synchronized with map.
- [ ] Toggle **Working only** and **Verified only** and **Min cabinets**: results match Web (`https://staging.rhyvia.app/map`) for identical viewport/filters.
- [ ] Default status (`Open & temp closed`, omitted `status` query param) returns both `active` and `temporarily_closed` venues and excludes `permanently_closed` in **both** viewport bounds mode and `"Locate Me"` nearby mode (`M3.6-CONTRACT-01`).
- [ ] Explicit status filters (`Open only`, `Temporarily closed`, `Permanently closed`, `All`) filter accurately.
- [ ] Panning map reveals **"Search this area"** button; tapping refetches bounds and updates markers/list.

### E. One-Shot Foreground Location Permission & Failure Handling
- [ ] Verify Android never requests `ACCESS_BACKGROUND_LOCATION` ("Allow all the time" option must not be prompted by app flow).
- [ ] **Grant (While using / Only this time):** Tapping **Locate Me** obtains a single fix, centers map, fetches `/api/venues/nearby`, displays distances, and stops GPS polling immediately (location icon clears from status bar).
- [ ] **Deny (Once):** App displays non-blocking permission rationale and stays fully usable via manual pan/city search.
- [ ] **Permanently Denied ("Don't ask again"):** Tapping **Locate Me** explains how to enable location in Android App Settings without crashing or looping.
- [ ] **Location Services Off / Timeout:** Shows graceful recoverable error message; existing map markers remain visible.

### F. Offline Cached Venues & Stale-State Behavior
- [ ] Browse a populated viewport and open at least 2 venue detail screens online (populating Room v3 `cached_viewport_venues` and `cached_recent_venues`).
- [ ] Enable **Airplane Mode**, force-stop app, and relaunch.
- [ ] Cached venues render on map/list with explicit offline/stale banner; `permanently_closed` venues remain excluded under default filter; zero caller-relative `distance_km` leaked from prior sessions.
- [ ] Opening a recently viewed venue offline displays cached public details with zero reporter/uploader PII.
- [ ] Disable **Airplane Mode** and tap **Refresh / Retry**: fresh network data replaces stale banner smoothly without duplicate rows or stale overwrite.

### G. HTTP 429 Rate-Limit & `Retry-After` Behavior
- [ ] Trigger HTTP `429` with `Retry-After` on `/api/venues/bounds` or `/api/venues/nearby` (via rapid viewport refreshes or staging test throttle).
- [ ] Previously loaded venues **remain visible** marked **stale** (`isStaleData = true`); app does **NOT** switch to offline Room fallback or clear markers.
- [ ] UI surfaces the parsed `Retry-After` wait guidance and does not enter a blind retry storm.

### H. Accessibility (TalkBack, Font Scaling, Touch Targets, Keyboard)
- [ ] Enable **TalkBack**: verify logical traversal order across search bar, filter chips, Locate Me, Search This Area, cluster preview, venue cards, and venue detail sheet.
- [ ] Confirm markers/list cards announce cabinet count, inventory status (`?` vs `0 confirmed`), and venue status using text labels (never color-only).
- [ ] Increase Android Font Size to **200%** and Display Size to Largest: no clipped cabinet counts, overlapping buttons, or unreachable controls; all primary buttons remain `>= 48dp`.
- [ ] Connect hardware keyboard (or emulator keyboard): Tab / Shift+Tab / Enter / Escape operate filter controls and dismiss sheets cleanly.

### I. 16 KB Page-Size Runtime Check (Android 15+)
- [ ] On 16 KB page-size device/emulator (`adb shell getconf PAGE_SIZE` == `16384`), install and launch `app-staging-debug.apk`.
- [ ] Open Venues tab, load MapLibre GL Native (`libmaplibre.so`), pan/zoom, open venue detail, and rotate screen.
- [ ] Confirm `adb logcat -d | grep -iE "dlopen|16kb|alignment|FATAL"` shows **zero** native library load or alignment failures.

---

## 3. Sign-Off Record

| Field | Value |
| :--- | :--- |
| Tested Commit SHA | |
| Staging Origin Verified | `https://staging.rhyvia.app` |
| Physical Device Model / OS | |
| 16 KB Device/Emulator / OS (`getconf PAGE_SIZE`) | |
| Reviewer & Date | |
| Final Verdict (`PASS` / `FAIL`) | |
