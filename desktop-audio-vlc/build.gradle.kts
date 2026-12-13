plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":core-model"))
    api(project(":core-audio"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.bytedeco.ffmpeg)
    implementation("org.bytedeco:ffmpeg:${libs.versions.ffmpeg.get()}:windows-x86_64")
    implementation("org.bytedeco:javacpp:${libs.versions.javacpp.get()}:windows-x86_64")
    implementation(libs.jna.jpms)
    implementation(libs.jna.platform.jpms)
    testImplementation(libs.kotlin.test)
}
