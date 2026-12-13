plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(libs.org.json)
    testImplementation(libs.kotlin.test)
}
