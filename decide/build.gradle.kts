// :decide – reine Kotlin-Bibliothek (JVM). Keine Android-Abhängigkeit möglich,
// dadurch ist die Entscheidungslogik vollständig mit JUnit auf dem Rechner testbar.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    // kotlin-test mit JUnit-5-Anbindung; nur für Tests, nicht in der APK
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
