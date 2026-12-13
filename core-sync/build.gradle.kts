plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-library"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlin.test)
}
