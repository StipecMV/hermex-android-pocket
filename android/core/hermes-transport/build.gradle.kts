// The Kotlin plugins are already on the build classpath through the app module,
// so they are applied here without a version (Gradle refuses a second, versioned request).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
}

tasks.withType<Test>().configureEach {
    useJUnit()
}
