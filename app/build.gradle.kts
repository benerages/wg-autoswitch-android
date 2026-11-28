// :app – die einzige App. minSdk 29 wegen VpnService.isLockdownEnabled().
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val wgasVersion = providers.gradleProperty("wgas.version").get()
val wgasVersionCode = wgasVersion.split(".").map { it.toInt() }
    .let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

android {
    namespace = "ch.wgautoswitch.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "ch.wgautoswitch.android"
        minSdk = 29
        targetSdk = 36
        versionCode = wgasVersionCode
        versionName = wgasVersion
        // Nur arm64-v8a ausliefern (Grösse). libwg-go.so der anderen ABIs fällt weg.
        ndk { abiFilters += "arm64-v8a" }
    }

    // Signatur: eigener Schlüssel, nie im Repo. Pfad per -Pwgas.signing.store=…,
    // Passwörter nur aus Umgebungsvariablen (lokal oder GitHub-Secrets).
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
            // Ohne Schlüssel bleibt die APK unsigniert (z. B. für lokale Prüfbuilds)
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        // Von der Tunnel-Bibliothek verlangt
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    packaging {
        // Native Bibliotheken unkomprimiert und seitenausgerichtet (16-KB-Seiten)
        jniLibs { useLegacyPackaging = false }
        resources { excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "kotlin/**", "DebugProbesKt.bin") }
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        checkReleaseBuilds = true
        // Versionshinweise sind Informationen, keine Fehler – sonst bricht CI bei jedem neuen Release
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    // Keine Abhängigkeitsinfo im APK-Signaturblock (unnötig ohne Play)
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

dependencies {
    implementation(project(":decide"))

    implementation(libs.wireguard.tunnel)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)

    coreLibraryDesugaring(libs.desugar.jdk.libs)
}
