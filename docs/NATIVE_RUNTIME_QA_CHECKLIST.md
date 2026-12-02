# RHYVIA Android — Physical-Device Runtime QA Checklist (M1–M7.9)

> **Current Execution Status:** **`NOT TESTED`** (development host is headless Debian Linux with zero physical Android hardware).
> GitHub Actions CI (`ubuntu-latest`) verifies `ktlint`, `detekt`, Android Lint, JVM/Robolectric unit tests, Debug APK assembly, 4 ABIs, and static 16 KB ELF alignment. **CI does NOT prove physical ARM64 runtime, GPU map rendering, GPS hardware dialogs, TalkBack, IME behavior, or 16 KB kernel execution.** Execute every test case below on physical hardware against `https://rhyvia-staging.vercel.app` before release sign-off.

---

## 1. Build & Device Matrix

- **Device A (Physical ARM64):** Android 14 / 15 / 16 ARM64 phone (`arm64-v8a`), e.g. Pixel 7/8/9 or Samsung Galaxy S-series.
- **Device B (16 KB Page-Size):** Android 15+ 16 KB page-size physical device (Developer Option 16 KB mode) or 16 KB system image (`adb shell getconf PAGE_SIZE` == `16384`).
- **Staging Build Command:**
  ```bash
  ./gradlew :app:installStagingDebug \
    -PSTAGING_SUPABASE_URL="https://dfngybicrsbgbdwcefin.supabase.co" \
    -PSTAGING_SUPABASE_ANON_KEY="<STAGING_SUPABASE_ANON_KEY>"
  ./scripts/check_elf_alignment.sh app/build/outputs/apk/staging/debug/app-staging-debug.apk --debug
  ```

---

## 2. Device Execution Matrix (All Items Initialized `NOT TESTED`)

| ID | Area | Preconditions | Steps | Expected Result | Actual Result | Status | Device Model | Android Version / API |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: | :--- | :--- |
| `AND-01` | ARM64 Cold Launch & Version | `app.rhyvia.android.staging` installed on physical ARM64 phone | Launch app; open Profile -> About & Legal | Cold launch succeeds without crash; shows `0.1.0-rc.1 (build 1)`, `staging`, `https://rhyvia-staging.vercel.app` | *(record output)* | `NOT TESTED` | | |
| `AND-02` | 16 KB Page-Size Compatibility | Device/emulator with `getconf PAGE_SIZE == 16384` | Install staging APK; open Map, pan/zoom, rotate, open venue detail; run `adb logcat -d \| grep -iE "dlopen\|16kb\|alignment\|FATAL"` | `libmaplibre.so` loads cleanly; zero alignment/dlopen/fatal errors | *(record logcat)* | `NOT TESTED` | | |
| `AND-03` | MapLibre Rendering, Pan/Zoom & GPS | Online; Location Services enabled | Open Map; pan/zoom; switch system Light/Dark theme; tap Locate Me (Grant "While using") | Vector tiles render smoothly; style switches `liberty`/`dark`; single GPS fix centers map and stops GPS polling (status bar icon clears) | *(record result)* | `NOT TESTED` | | |
| `AND-04` | Permission Denial & Recovery | Location permission unset or revoked | Tap Locate Me -> Deny once; tap again -> Deny permanently; disable GPS and retry | Non-blocking rationale shown; manual pan & city search stay usable; zero crash or background-location prompt | *(record result)* | `NOT TESTED` | | |
| `AND-05` | Offline Catalog & Forum Cache | Browse venues, songs, and forum threads online | Enable Airplane Mode, force-stop app, relaunch, inspect Map/Songs/Forum, disable Airplane Mode & refresh | Cached data renders with explicit offline/stale banner; zero PII leaked; reconnect refreshes cleanly without duplicates | *(record result)* | `NOT TESTED` | | |
| `AND-06` | Push Permission & Token Lifecycle (No Live FCM) | Signed in with disposable QA user on Android 13+ (API 33+) | Open Profile -> Preferences; tap Enable Push Notifications -> Grant and test Deny | Runtime `POST_NOTIFICATIONS` prompt works cleanly; UI accurately reflects permission state without claiming live FCM delivery | *(record result)* | `NOT TESTED` | | |
| `AND-07` | Deep Links & Notification Routing | Staging app installed; signed in | Trigger `adb shell am start -W -a android.intent.action.VIEW -d "rhyvia-staging://auth/callback?code=test"`; tap an inbox forum notification | Auth callback parser handles staging scheme; untrusted host `https://evil.example/...` is ignored; inbox item routes to target thread | *(record result)* | `NOT TESTED` | | |
| `AND-08` | Accessibility & TalkBack | TalkBack enabled; Font scale `200%` + Largest display size | Navigate Map markers (`?` vs `0 confirmed`), Forum, Profile, Moderation, and About & Legal -> Open-Source Notices | Logical focus order; text labels announce states (never color-only); zero clipped counts; all primary controls `>= 48dp` | *(record result)* | `NOT TESTED` | | |
| `AND-09` | Account Switching & Local Cache Cleanup | Two disposable QA accounts (`A` and `B`) | Sign in as `A`, create draft/load inbox, Sign Out; sign in as `B`; also test disposable account deletion (`DELETE`) | Sign-out and deletion wipe Tink/DataStore tokens and account-scoped Room caches; zero cross-user data leakage | *(record result)* | `NOT TESTED` | | |
| `AND-10` | Safe Markdown & Moderation Behavior | Disposable ordinary user, suspended user, and admin accounts | Render untrusted HTML/JS Markdown payloads in Forum; verify suspended user sees read-only restriction; verify admin moderation actions | Raw HTML/JS renders strictly as inert text (zero WebView execution); ordinary users cannot see Moderation tab; server enforces permissions | *(record result)* | `NOT TESTED` | | |
| `AND-11` | Legal, Support & Open-Source Notices | Signed out & signed in | Open Profile -> About & Legal; tap Privacy, Terms, Account Deletion, RHYVIA NOTICE, and search `MapLibre` / `Supabase` in Open-Source Notices | Legal links open `https://rhyvia-staging.vercel.app/{privacy,terms,account/delete}`; support shows unconfigured notice (zero fake email); license reader displays Apache-2.0, BSD-2-Clause, MIT, ODbL-1.0 cleanly | *(record result)* | `NOT TESTED` | | |

---

## 3. Sign-Off Record

| Field | Value |
| :--- | :--- |
| Tested Commit SHA | |
| Staging Origin Verified | `https://rhyvia-staging.vercel.app` |
| Physical ARM64 Device / Android Version / API | |
| 16 KB Page-Size Device / `getconf PAGE_SIZE` | |
| Reviewer & Date | |
| Final Verdict (`PASS` / `FAIL` / `NOT TESTED`) | `NOT TESTED` |
