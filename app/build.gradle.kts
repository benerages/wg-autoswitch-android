// :app – the single app. minSdk 29 because of VpnService.isLockdownEnabled().
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.screenshot)
}

val wgasVersion = providers.gradleProperty("wgas.version").get()
// Build number from CI (-Pwgas.build=<run number>, 0 locally): every CI build gets a higher
// versionCode, so it installs as an update over the previous one.
// Offset 10_000_000 keeps versionCode monotonically above early 0.1.0 builds (10_000_044)
// while leaving room up to version 20.99.99 under Google Play's 2_100_000_000 cap.
val rawWgasBuild = providers.gradleProperty("wgas.build").orNull
val wgasBuild = if (rawWgasBuild == null) {
    0
} else {
    requireNotNull(rawWgasBuild.toIntOrNull()) { "invalid wgas.build=$rawWgasBuild" }
        .also { require(it in 0..9_999) { "wgas.build $it out of range 0..9999" } }
}
val wgasVersionCode = wgasVersion.split(".").map { it.toInt() }
    .let { (major, minor, patch) -> 10_000_000 + (major * 10_000 + minor * 100 + patch) * 10_000 + wgasBuild }
    .also { require(it in 1..2_100_000_000) { "versionCode $it out of Play range" } }

android {
    namespace = "ch.wgautoswitch.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "ch.wgautoswitch.android"
        minSdk = 29
        targetSdk = 36
        versionCode = wgasVersionCode
        versionName = wgasVersion
        // Ship arm64-v8a only (size). libwg-go.so for the other ABIs is dropped.
        ndk { abiFilters += "arm64-v8a" }
    }

    // App languages: English (default), German, French, Italian, Spanish, Dutch, Portuguese (Brazil),
    // Polish, Japanese, Simplified Chinese, Hausa, Yoruba and Igbo (13 languages).
    // Drops library translations for other locales from the APK and lets Android 13+ offer the per-app language setting.
    androidResources {
        localeFilters += listOf("en-rUS", "de", "fr", "it", "es", "nl", "pt-rBR", "pl", "ja", "zh-rCN", "ha", "yo", "ig")
        generateLocaleConfig = true
    }

    // Signing: own key, never in the repo. Path via -Pwgas.signing.store=…,
    // passwords only from environment variables (local shell or GitHub secrets).
    val signingStore = providers.gradleProperty("wgas.signing.store").orNull
    signingConfigs {
        if (signingStore != null) {
            create("release") {
                storeFile = file(signingStore)
                storePassword = System.getenv("WGAS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("WGAS_KEY_ALIAS")
                keyPassword = System.getenv("WGAS_KEY_PASSWORD")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a key the APK stays unsigned (e.g. for local check builds)
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        // Required by the tunnel library
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    // Screenshot tests of the main screens at several window sizes (src/screenshotTest)
    experimentalProperties["android.experimental.enableScreenshotTest"] = true

    packaging {
        // Native libraries uncompressed and page-aligned (16 KB pages)
        jniLibs {
            useLegacyPackaging = false
            // Root/kernel tools of the tunnel library (wg, wg-quick, GPL-2.0): never used –
            // userspace GoBackend only (non-goal: root backend). Smaller APK, no GPL binaries.
            excludes += setOf("**/libwg.so", "**/libwg-quick.so")
        }
        resources { excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "kotlin/**", "DebugProbesKt.bin") }
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        checkReleaseBuilds = true
        // Print every issue to the console (CI log), not just the first one
        textReport = true
        textOutput = File("stdout")   // special value: console
        // Version hints are information, not errors – otherwise CI breaks on every upstream release
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
        // arm64-v8a only is deliberate (size); x86_64 ChromeOS devices are not a target
        disable += "ChromeOsAbiSupport"
    }

    // No dependency info in the APK signing block (not needed without Play)
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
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
    implementation(project(":decide"))

    implementation(libs.wireguard.tunnel)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.zxing.android.embedded)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // JVM unit tests (store, import) – never in the APK
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.junit)
    testImplementation(libs.org.json)

    // Screenshot tests (layoutlib on the JVM) – never in the APK
    screenshotTestImplementation(platform(libs.compose.bom))
    screenshotTestImplementation(libs.screenshot.validation.api)
    screenshotTestImplementation(libs.compose.ui.tooling)
}
