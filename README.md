# RHYVIA Android (`rhyvia-android`)

Native Kotlin + Jetpack Compose Android application for RHYVIA (phones & tablets).

- **Independent Repository:** Integrates with `/srv/antigravity/maimap` via versioned contracts (`docs/api/openapi.yaml` and `docs/api/SUPABASE_CONTRACTS.md`).
- **Canonical Production Domain:** `https://rhyvia.fishu.io.vn` (`https://rhyvia-staging.vercel.app` staging, `http://10.0.2.2:3000` local emulator dev).
- **Provisional Application ID:** `app.rhyvia.android` *(verify Google Play Console ownership before registering)*.
- **SDK Targets:** `minSdk = 26` (Android 8.0) � `compileSdk = 36` � `targetSdk = 36` (Android 16).
- **Target ABIs:** `armeabi-v7a`, `arm64-v8a` (release AAB + split APKs), plus `x86_64` / `x86` for debug/emulator verification.

## Milestone M1 Scope

- Multi-module Gradle architecture (`:app`, `:core:model`, `:core:designsystem`, `:core:network`, `:core:database`, `:core:auth`, `:core:testing`).
- Daylight & Night Editorial Cartography Material 3 Adaptive design system & Phone/Tablet navigation shell.
- Secure PKCE authentication foundation + Jetpack DataStore encrypted via Google Tink (zero deprecated `security-crypto`).
- `/api/v1/meta` version compatibility gate client & golden fixture tests.
- Room offline cache foundation (OS SQLite, zero bundled native `.so`).
- MapLibre OpenGL (`org.maplibre.gl:android-sdk-opengl:13.7.1`) declared for real ABI & 16 KB ELF alignment verification in CI.

> **Milestone M2 Implemented:** Games Directory, Song & Chart DB (`GET /api/songs` search, facets, sorting, pagination, chart details), YouTube gameplay query parity (`YoutubeQueryBuilder`), and Room v2 bounded offline cache (500-song deterministic LRU + cascade chart cleanup + 24h games TTL). See [docs/M2_CATALOG_AND_CACHE.md](./docs/M2_CATALOG_AND_CACHE.md). Full Maps, Venues, Forum, Moderation, and Push features belong to Milestones M3-M6.

## Local & CI Commands

```bash
# Static & unit checks (requires JDK 21 + Android SDK + Gradle 8.13)
gradle ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug

# Verify packaged .so allowlist, 4 ABIs, and 16 KB ELF page alignment
./scripts/check_elf_alignment.sh app/build/outputs/apk/dev/debug/app-dev-debug.apk
```

See [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md) and [docs/DEPENDENCY_UPGRADES.md](./docs/DEPENDENCY_UPGRADES.md).

## License, Trademarks & Third-Party Notices

- **Code License:** [Apache License 2.0](LICENSE) applies to RHYVIA's original source code in this repository. See [NOTICE](NOTICE).
- **Trademarks:** RHYVIA's name, logos, and app icons are **not** granted under Apache-2.0. See [TRADEMARKS.md](TRADEMARKS.md).
- **Third-Party Notices:** Third-party libraries (including MapLibre Native Android OpenGL ES BSD-2-Clause and Supabase Kotlin MIT) retain their own licenses. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). An in-app Open Source Licenses screen is tracked as a mandatory Milestone M7 store-release gate.
- **Contributing:** DCO sign-off (`git commit -s`) is required. See [CONTRIBUTING.md](CONTRIBUTING.md) and [DCO.md](DCO.md).
