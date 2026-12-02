package app.rhyvia.android.core.model

/**
 * Verified open-source license entry displayed in the in-app Open-Source Notices screen.
 * Only dependencies actually resolved in `gradle/libs.versions.toml` and distributed in
 * the Android application (plus map data attribution) are included. Test-only libraries
 * such as JUnit 4 (EPL-1.0) are excluded from distributed APK/AAB artifacts.
 */
data class OpenSourceNotice(
    val id: String,
    val name: String,
    val coordinate: String,
    val version: String,
    val spdxLicense: String,
    val copyrightHolder: String,
    val sourceUrl: String,
    val notes: String,
)

object OpenSourceNoticesCatalog {
    const val RHYVIA_ANDROID_REPO_URL = "https://github.com/fishuvn/rhyvia-android"
    const val RHYVIA_NOTICE_TEXT =
        "RHYVIA Android (rhyvia-android)\n" +
            "Copyright (c) 2026 Pham Minh Duc (GitHub: fishuvn)\n\n" +
            "This product includes software developed for the RHYVIA project (https://rhyvia.app).\n" +
            "RHYVIA's original source code in this repository is licensed under the Apache License,\n" +
            "Version 2.0 (Apache-2.0).\n\n" +
            "Trademark & Brand Exclusion:\n" +
            "Pursuant to Section 6 of the Apache License, Version 2.0, this license does NOT grant\n" +
            "permission to use the trade names, trademarks, service marks, logos, app icons, or\n" +
            "product names of RHYVIA.\n\n" +
            "Third-Party Components:\n" +
            "Third-party libraries, native binaries (including MapLibre Native Android OpenGL ES),\n" +
            "fonts, and map tile datasets retain their own licenses and copyrights."

    val entries: List<OpenSourceNotice> =
        listOf(
            OpenSourceNotice(
                id = "rhyvia-android",
                name = "RHYVIA Android",
                coordinate = "app.rhyvia.android",
                version = "0.1.0-rc.1",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "Copyright (c) 2026 Pham Minh Duc (fishuvn)",
                sourceUrl = RHYVIA_ANDROID_REPO_URL,
                notes = "Original RHYVIA Android client code. Excludes RHYVIA trademarks and brand assets.",
            ),
            OpenSourceNotice(
                id = "maplibre-native-android",
                name = "MapLibre Native Android (OpenGL ES)",
                coordinate = "org.maplibre.gl:android-sdk-opengl",
                version = "13.7.1",
                spdxLicense = "BSD-2-Clause",
                copyrightHolder = "MapLibre Contributors & upstream C++ authors",
                sourceUrl = "https://github.com/maplibre/maplibre-native",
                notes = "Vector map rendering SDK (libmaplibre.so). Preserves upstream BSD-2-Clause and C++ notices.",
            ),
            OpenSourceNotice(
                id = "supabase-kt",
                name = "Supabase Kotlin SDK (auth-kt, postgrest-kt, storage-kt)",
                coordinate = "io.github.jan-tennert.supabase:bom",
                version = "3.2.2",
                spdxLicense = "MIT",
                copyrightHolder = "Jan Tennert & Supabase Kotlin Contributors",
                sourceUrl = "https://github.com/supabase-community/supabase-kt",
                notes = "Authentication, PostgREST, and Storage integration.",
            ),
            OpenSourceNotice(
                id = "kotlin-stdlib-coroutines-serialization",
                name = "Kotlin, Coroutines & Serialization",
                coordinate = "org.jetbrains.kotlinx:kotlinx-{coroutines,serialization}",
                version = "Kotlin 2.2.0 / Coroutines 1.10.2 / Serialization 1.8.1",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "JetBrains s.r.o. and Kotlin Contributors",
                sourceUrl = "https://github.com/JetBrains/kotlin",
                notes = "Kotlin runtime, structured concurrency, and JSON serialization.",
            ),
            OpenSourceNotice(
                id = "androidx-jetpack",
                name = "AndroidX Jetpack & Material 3 Compose",
                coordinate = "androidx.{compose,activity,lifecycle,navigation,room,datastore,browser,hilt}",
                version = "Compose BOM 2025.05.00 / Room 2.7.1 / DataStore 1.1.7 / Nav 2.9.0",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "The Android Open Source Project",
                sourceUrl = "https://github.com/androidx/androidx",
                notes = "Jetpack Compose UI, Adaptive Navigation, Room offline cache, DataStore, and Custom Tabs.",
            ),
            OpenSourceNotice(
                id = "dagger-hilt",
                name = "Dagger Hilt",
                coordinate = "com.google.dagger:hilt-android",
                version = "2.56.2",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "The Dagger Authors",
                sourceUrl = "https://github.com/google/dagger",
                notes = "Compile-time dependency injection.",
            ),
            OpenSourceNotice(
                id = "google-tink",
                name = "Google Tink for Android",
                coordinate = "com.google.crypto.tink:tink-android",
                version = "1.17.0",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "Google LLC",
                sourceUrl = "https://github.com/tink-crypto/tink-java",
                notes = "Android Keystore-backed AES256-GCM encryption for local auth session tokens.",
            ),
            OpenSourceNotice(
                id = "ktor-client",
                name = "Ktor HTTP Client",
                coordinate = "io.ktor:ktor-client-{core,okhttp,content-negotiation}",
                version = "3.2.2",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "JetBrains s.r.o.",
                sourceUrl = "https://github.com/ktorio/ktor",
                notes = "HTTP networking and JSON content negotiation.",
            ),
            OpenSourceNotice(
                id = "okhttp",
                name = "OkHttp",
                coordinate = "com.squareup.okhttp3:okhttp",
                version = "4.12.0",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "Square, Inc.",
                sourceUrl = "https://github.com/square/okhttp",
                notes = "HTTP/2 and TLS transport engine.",
            ),
            OpenSourceNotice(
                id = "firebase-messaging",
                name = "Firebase Cloud Messaging Android SDK",
                coordinate = "com.google.firebase:firebase-messaging",
                version = "24.1.1",
                spdxLicense = "Apache-2.0",
                copyrightHolder = "Google LLC",
                sourceUrl = "https://github.com/firebase/firebase-android-sdk",
                notes =
                    "Push token lifecycle interface; inactive until provider credentials are separately configured.",
            ),
            OpenSourceNotice(
                id = "osm-openfreemap",
                name = "OpenStreetMap Data & OpenFreeMap Tiles",
                coordinate = "tiles.openfreemap.org",
                version = "Live vector tiles",
                spdxLicense = "ODbL-1.0",
                copyrightHolder = "OpenStreetMap Contributors",
                sourceUrl = "https://www.openstreetmap.org/copyright",
                notes = "Map data licensed under Open Database License 1.0 (ODbL-1.0).",
            ),
        )

    fun search(query: String): List<OpenSourceNotice> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return entries
        return entries.filter { item ->
            item.name.lowercase().contains(needle) ||
                item.coordinate.lowercase().contains(needle) ||
                item.spdxLicense.lowercase().contains(needle) ||
                item.notes.lowercase().contains(needle)
        }
    }

    fun licenseFullText(spdxLicense: String): String =
        when (spdxLicense) {
            "Apache-2.0" -> APACHE_2_TEXT
            "BSD-2-Clause" -> BSD_2_CLAUSE_TEXT
            "MIT" -> MIT_TEXT
            "ODbL-1.0" -> ODBL_SUMMARY_TEXT
            else -> "See upstream repository for complete license terms."
        }

    private const val APACHE_2_TEXT =
        "Apache License, Version 2.0 (January 2004)\n" +
            "https://www.apache.org/licenses/LICENSE-2.0\n\n" +
            "Licensed under the Apache License, Version 2.0 (the \"License\"); you may not use " +
            "this software except in compliance with the License. You may obtain a copy of the " +
            "License at https://www.apache.org/licenses/LICENSE-2.0.\n\n" +
            "Unless required by applicable law or agreed to in writing, software distributed " +
            "under the License is distributed on an \"AS IS\" BASIS, WITHOUT WARRANTIES OR " +
            "CONDITIONS OF ANY KIND, either express or implied. See the License for the specific " +
            "language governing permissions and limitations under the License."

    private const val BSD_2_CLAUSE_TEXT =
        "BSD 2-Clause \"Simplified\" License\n\n" +
            "Redistribution and use in source and binary forms, with or without modification, " +
            "are permitted provided that the following conditions are met:\n" +
            "1. Redistributions of source code must retain the above copyright notice, this list " +
            "of conditions and the following disclaimer.\n" +
            "2. Redistributions in binary form must reproduce the above copyright notice, this " +
            "list of conditions and the following disclaimer in the documentation and/or other " +
            "materials provided with the distribution.\n\n" +
            "THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS \"AS IS\" AND " +
            "ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED " +
            "WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED."

    private const val MIT_TEXT =
        "MIT License\n\n" +
            "Permission is hereby granted, free of charge, to any person obtaining a copy of " +
            "this software and associated documentation files (the \"Software\"), to deal in the " +
            "Software without restriction, including without limitation the rights to use, copy, " +
            "modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, " +
            "and to permit persons to whom the Software is furnished to do so, subject to the " +
            "following conditions:\n\n" +
            "The above copyright notice and this permission notice shall be included in all " +
            "copies or substantial portions of the Software.\n\n" +
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED."

    private const val ODBL_SUMMARY_TEXT =
        "Open Database License (ODbL) v1.0\n" +
            "https://opendatacommons.org/licenses/odbl/1-0/\n\n" +
            "Map data is © OpenStreetMap contributors and available under the Open Database " +
            "License (ODbL 1.0). Vector map styles and tiles are rendered via OpenFreeMap. " +
            "Attribution details: https://www.openstreetmap.org/copyright."
}
