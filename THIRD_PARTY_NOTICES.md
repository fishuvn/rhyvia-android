# Third-Party Notices — RHYVIA Android (`rhyvia-android`)

RHYVIA's own original code in this repository is licensed under **Apache-2.0** (see [LICENSE](./LICENSE) and [NOTICE](./NOTICE)). Third-party SDKs, native binaries, fonts, and external map services retain their original licenses below and are **not** relicensed under RHYVIA's Apache-2.0 grant.

> **In-App Notices Status (`M7.9`):** `app/build.gradle.kts` excludes `/META-INF/{AL2.0,LGPL2.1}` during APK/AAB packaging to resolve JVM packaging collisions. An in-app **Profile -> About & Legal -> Open-Source Notices** screen (`AboutAndLegalScreen.kt` + `OpenSourceNoticesCatalog.kt`) now displays RHYVIA's Apache-2.0 license, verbatim `NOTICE` (including Trademark exclusion), and searchable third-party dependency notices + license texts.

---

## 1. Runtime & Build Dependencies (`gradle/libs.versions.toml`)

| Dependency / Group | License | Scope | Notes |
| :--- | :--- | :--- | :--- |
| `org.maplibre.gl:android-sdk-opengl:13.7.1` | BSD-2-Clause (+ bundled C++ third-party notices) | Runtime (`libmaplibre.so`) | Preserved in the in-app Open-Source Notices screen (`BSD-2-Clause` + upstream attribution). |
| `io.github.jan-tennert.supabase:*:3.2.2` | MIT | Runtime | Official Kotlin Supabase SDK (`auth-kt`, `postgrest-kt`, `storage-kt`). |
| `org.jetbrains.kotlin:*`, `kotlinx-coroutines-*`, `kotlinx-serialization-json`, `com.google.devtools.ksp` | Apache-2.0 | Runtime / Build | JetBrains / Google Kotlin & KSP tooling. |
| `androidx.compose.*`, `androidx.activity`, `androidx.lifecycle`, `androidx.navigation`, `androidx.room`, `androidx.datastore`, `androidx.browser`, `androidx.hilt` | Apache-2.0 | Runtime | Android Jetpack libraries (Room uses Android OS SQLite; zero extra `.so`). |
| `com.google.dagger:hilt-*`, `com.google.crypto.tink:tink-android` | Apache-2.0 | Runtime | Dependency injection and AES256-GCM encrypted session storage. |
| `io.ktor:ktor-*`, `com.squareup.okhttp3:okhttp` | Apache-2.0 | Runtime | Networking client stack. |
| `com.google.firebase:firebase-messaging:24.1.1` | Apache-2.0 | Runtime | Push token lifecycle interface (inactive until FCM provider credentials are separately configured). |
| `com.android.application` / `com.android.library` (AGP), `io.gitlab.arturbosch.detekt`, `com.google.truth:truth`, `app.cash.turbine:turbine` | Apache-2.0 | Build / Test | Build and test dependencies. |
| `org.jlleitschuh.gradle.ktlint`, `org.robolectric:robolectric` | MIT (Robolectric: MIT / Apache-2.0) | Build / Test | Formatting and JVM unit testing. |
| `junit:junit:4.13.2` | EPL-1.0 | **Test-only** (`testImplementation`) | Strictly excluded from distributed APK/AAB artifacts. |

## 2. Planned Fonts & Map Data (M2–M3)

- **Typography (Planned M2):** `Bricolage Grotesque`, `Public Sans`, and `JetBrains Mono` are governed by **SIL Open Font License 1.1 (OFL-1.1)** and must retain OFL notices when bundled.
- **Map Data (Planned M3):** OpenFreeMap vector styles render **OpenStreetMap** data (© OpenStreetMap contributors, **ODbL 1.0** — `https://www.openstreetmap.org/copyright`), requiring visible map attribution in UI.
