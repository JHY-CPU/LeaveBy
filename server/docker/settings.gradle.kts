// Docker-only minimal settings file. The real repository settings live at /settings.gradle.kts
// and include the Android modules; the server image only needs :server (no Android SDK).
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "AiIntoDaily"
include(":server")
