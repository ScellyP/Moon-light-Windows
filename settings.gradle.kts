pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

rootProject.name = "Moonlight-Windows"

include(
    ":core-model",
    ":core-library",
    ":core-audio",
    ":core-network",
    ":core-sync",
    ":desktop-audio-vlc",
    ":desktop-downloader",
    ":app-desktop"
)
