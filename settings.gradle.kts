pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "rhyvia-android"

include(
    ":app",
    ":core:model",
    ":core:designsystem",
    ":core:network",
    ":core:database",
    ":core:auth",
    ":core:testing",
)
