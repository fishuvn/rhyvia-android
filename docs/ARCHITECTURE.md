# Android Architecture & ABI Policy (`rhyvia-android`)

## Module Graph (Strict Unidirectional Dependencies)

- `:app` -> `:core:designsystem`, `:core:auth`, `:core:network`, `:core:database`, `:core:model`
- `:core:auth` -> `:core:network`, `:core:model`
- `:core:network` -> `:core:model`
- `:core:database` -> `:core:model`
- `:core:designsystem` -> `:core:model`
- `:core:testing` -> `:core:auth`, `:core:model`

## Native Library & 32-Bit ARM (`armeabi-v7a`) Guarantee

1. **Single Native Binary Policy:** `org.maplibre.gl:android-sdk-opengl:13.7.1` (`libmaplibre.so`) is the **only** native `.so` library permitted in M1. Room uses Android OS SQLite; Tink + DataStore, Ktor OkHttp, `supabase-kt`, and Hilt are pure Kotlin/JVM.
2. **Why OpenGL ES (`android-sdk-opengl`):** Avoids Vulkan driver instability on legacy 32-bit `armeabi-v7a` Android 8–10 devices while retaining all 4 ABIs and 16 KB ELF alignment (`LOAD` align `2**14` = 16384 bytes) on 64-bit ABIs.
3. **Honest Compatibility Rule:** Listing ABIs in `build.gradle.kts` does **not** prove runtime compatibility. Every PR runs `scripts/check_elf_alignment.sh` on the actual built APK/AAB, and Milestone M7 requires physical 32-bit `armeabi-v7a` + 64-bit `arm64-v8a` hardware sign-off.

## Unverified Backend Assumptions (M0 Staging Pending)

- `GET /api/v1/meta` and `docs/api/fixtures/meta.v1.json` are verified locally in `maimap`, not yet live on `https://staging.rhyvia.app` (`PRE-04` pending).
- OAuth redirect URLs (`https://rhyvia.app/auth/callback`, `rhyvia://auth/callback`) await owner configuration (`PRE-05`).
- Authorization is enforced strictly server-side via Supabase RLS and `SECURITY DEFINER` RPCs; client checks are UX-only.
