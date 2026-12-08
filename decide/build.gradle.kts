// :decide – pure Kotlin library (JVM). No Android dependency is possible here,
// so the decision logic can be tested completely with JUnit on any machine.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

dependencyLocking {
    lockAllConfigurations()
}

dependencies {
    // kotlin-test with JUnit 5 binding; tests only, never in the APK
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
