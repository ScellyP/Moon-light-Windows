import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.jetbrainsCompose)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":core-model"))
    implementation(project(":core-library"))
    implementation(project(":core-audio"))
    implementation(project(":core-network"))
    implementation(project(":core-sync"))
    implementation(project(":desktop-audio-vlc"))
    implementation(project(":desktop-downloader"))

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)

    testImplementation(libs.kotlin.test)
}

compose.desktop {
    application {
        mainClass = "com.scell.moonlight.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Moonlight"
            packageVersion = project.version.toString()
            description = "Moonlight for Windows — Spotify-inspired desktop music player"
            vendor = "ScellyP"
            licenseFile.set(rootProject.file("LICENSE"))

            windows {
                iconFile.set(project.file("src/main/resources/icons/moonlight.ico"))
                menuGroup = "Moonlight"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7e4120c9-2c71-4e64-b5ef-5c6c0f73a9b1"
            }
        }
    }
}
