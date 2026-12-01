# Third-Party Notices — RHYVIA Android (`rhyvia-android`)

RHYVIA's own original code in this repository is licensed under **Apache-2.0** (see [LICENSE](./LICENSE) and [NOTICE](./NOTICE)). Third-party SDKs, native binaries, fonts, and external map services retain their original licenses below and are **not** relicensed under RHYVIA's Apache-2.0 grant.

> **Release Compliance Notice (M7 Gate):** `app/build.gradle.kts` excludes `/META-INF/{AL2.0,LGPL2.1}` during APK/AAB packaging to resolve JVM packaging collisions. Therefore, **an in-app "Open Source Licenses & Attributions" screen displaying consolidated Apache-2.0, BSD-2-Clause, MIT, SIL OFL 1.1, and OpenStreetMap ODbL 1.0 notices is a mandatory Milestone M7 release gate** before publishing to Google Play. The M1 scaffold does **not** yet include this screen.

---

## 1. Runtime & Build Dependencies (`gradle/libs.versions.toml`)

| Dependency / Group | License | Scope | Notes |
| :--- | :--- | :--- | :--- |
| `org.maplibre.gl:android-sdk-opengl:13.7.1` | BSD-2-Clause (+ bundled C++ third-party notices) | Runtime (`libmaplibre.so`) | Preserve MapLibre BSD-2-Clause & upstream C++ attribution in the in-app Licenses screen before store release. |
| `io.github.jan-tennert.supabase:*:3.9.0` | MIT | Runtime | Official Kotlin Supabase SDK (`auth-kt`, `postgrest-kt`, `storage-kt`). |
| `org.jetbrains.kotlin:*`, `kotlinx-coroutines-*`, `kotlinx-serialization-json`, `com.google.devtools.ksp` | Apache-2.0 | Runtime / Build | JetBrains / Google Kotlin & KSP tooling. |
| `androidx.compose.*`, `androidx.activity`, `androidx.lifecycle`, `androidx.navigation`, `androidx.room`, `androidx.datastore`, `androidx.browser`, `androidx.hilt` | Apache-2.0 | Runtime | Android Jetpack libraries (Room uses Android OS SQLite; zero extra `.so`). |
| `com.google.dagger:hilt-*`, `com.google.crypto.tink:tink-android` | Apache-2.0 | Runtime | Dependency injection and AES256-GCM encrypted session storage. |
| `io.ktor:ktor-*`, `com.squareup.okhttp3:okhttp` | Apache-2.0 | Runtime | Networking client stack. |
| `com.android.application` / `com.android.library` (AGP), `io.gitlab.arturbosch.detekt`, `com.google.common.truth:truth`, `app.cash.turbine:turbine` | Apache-2.0 | Build / Test | Build and test dependencies. |
| `org.jlleitschuh.gradle.ktlint`, `org.robolectric:robolectric` | MIT (Robolectric: MIT / Apache-2.0) | Build / Test | Formatting and JVM unit testing. |
| `junit:junit:4.13.2` | EPL-1.0 | **Test-only** (`testImplementation`) | Strictly excluded from distributed APK/AAB artifacts. |

## 2. Planned Fonts & Map Data (M2–M3)

- **Typography (Planned M2):** `Bricolage Grotesque`, `Public Sans`, and `JetBrains Mono` are governed by **SIL Open Font License 1.1 (OFL-1.1)** and must retain OFL notices when bundled.
- **Map Data (Planned M3):** OpenFreeMap vector styles render **OpenStreetMap** data (© OpenStreetMap contributors, **ODbL 1.0** — `https://www.openstreetmap.org/copyright`), requiring visible map attribution in UI.
