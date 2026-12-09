plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val robolectricSdks by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdks")

val prepareRobolectricSdks by tasks.registering(Sync::class) {
    from(robolectricSdks)
    into(robolectricSdkDir)
}

android {
    // Provisional identifier: verify Google Play Console ownership before registering/publishing.
    namespace = "app.rhyvia.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.rhyvia.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-rc.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SUPPORT_URL", "\"${project.findProperty("RHYVIA_SUPPORT_URL") ?: ""}\"")
        buildConfigField("String", "SUPPORT_EMAIL", "\"${project.findProperty("RHYVIA_SUPPORT_EMAIL") ?: ""}\"")
    }

    flavorDimensions += "env"
    productFlavors {
        create("dev") {
            dimension = "env"
            applicationIdSuffix = ".debug"
            // All 4 ABIs included for emulator & CI ELF alignment verification.
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            }
            buildConfigField("String", "RHYVIA_ENV_NAME", "\"dev\"")
            buildConfigField("String", "RHYVIA_WEB_ORIGIN", "\"http://10.0.2.2:3000\"")
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
            buildConfigField("String", "OAUTH_CALLBACK_SCHEME", "\"rhyvia-dev\"")
            manifestPlaceholders["appLinksHost"] = "rhyvia-staging.vercel.app"
            manifestPlaceholders["oauthScheme"] = "rhyvia-dev"
        }
        create("staging") {
            dimension = "env"
            applicationIdSuffix = ".staging"
            // Include emulator ABIs alongside ARM for staging QA devices and emulators.
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            }
            buildConfigField("String", "RHYVIA_ENV_NAME", "\"staging\"")
            buildConfigField("String", "RHYVIA_WEB_ORIGIN", "\"https://rhyvia-staging.vercel.app\"")
            buildConfigField("String", "SUPABASE_URL", "\"${project.findProperty("STAGING_SUPABASE_URL") ?: ""}\"")
            buildConfigField(
                "String",
                "SUPABASE_ANON_KEY",
                "\"${project.findProperty("STAGING_SUPABASE_ANON_KEY") ?: ""}\"",
            )
            buildConfigField("String", "OAUTH_CALLBACK_SCHEME", "\"rhyvia-staging\"")
            manifestPlaceholders["appLinksHost"] = "rhyvia-staging.vercel.app"
            manifestPlaceholders["oauthScheme"] = "rhyvia-staging"
        }
        create("prod") {
            dimension = "env"
            // Production Play Store AAB strictly ships ARM ABIs (arm64-v8a + armeabi-v7a).
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            }
            buildConfigField("String", "RHYVIA_ENV_NAME", "\"prod\"")
            buildConfigField("String", "RHYVIA_WEB_ORIGIN", "\"https://rhyvia.fishu.io.vn\"")
            buildConfigField("String", "SUPABASE_URL", "\"${project.findProperty("PROD_SUPABASE_URL") ?: ""}\"")
            buildConfigField(
                "String",
                "SUPABASE_ANON_KEY",
                "\"${project.findProperty("PROD_SUPABASE_ANON_KEY") ?: ""}\"",
            )
            buildConfigField("String", "OAUTH_CALLBACK_SCHEME", "\"rhyvia\"")
            manifestPlaceholders["appLinksHost"] = "rhyvia.fishu.io.vn"
            manifestPlaceholders["oauthScheme"] = "rhyvia"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Release signing provided strictly via CI environment variables; never commit keystores.
        }
    }

    packaging {
        jniLibs {
            // Preserve uncompressed 16 KB aligned .so files for Android 15/16 compliance
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.dependsOn(prepareRobolectricSdks)
            test.systemProperty("robolectric.offline", "true")
            test.systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:auth"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.compose.material3.adaptive.suite)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.navigation.compose)
    ksp(libs.hilt.compiler)

    // MapLibre Native Android OpenGL ES (sole native .so; verified via scripts/check_elf_alignment.sh)
    implementation(libs.maplibre.android.opengl)
    // Pure Java/Kotlin Firebase Cloud Messaging AAR (no native .so binaries; runtime-guarded when unconfigured)
    implementation(libs.firebase.messaging)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    robolectricSdks(libs.robolectric.android.all)
    testImplementation(project(":core:testing"))
}
