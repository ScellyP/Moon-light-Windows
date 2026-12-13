plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":core-model"))
    api(project(":core-network"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlin.test)
}
