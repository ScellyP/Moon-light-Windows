plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-library"))
    implementation(project(":core-network"))
    implementation(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.network.tls.certificates)
    implementation(libs.jmdns)
    implementation(libs.zxing.core)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.ktor.client.cio)
}
