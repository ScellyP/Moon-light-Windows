plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":core-model"))
    api(project(":core-audio"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.vlcj)
    testImplementation(libs.kotlin.test)
}
