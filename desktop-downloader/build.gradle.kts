plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-library"))
    implementation(project(":core-audio"))
    api(project(":core-network"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlin.test)
}
