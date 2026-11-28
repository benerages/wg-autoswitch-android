// WG-AutoSwitch for Android – project layout
//
// :app     – the single app (service, UI, storage, tunnel)
// :decide  – pure decision logic without Android imports, testable on the JVM
//            (separate module so the compiler rejects Android imports outright)

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // No per-project repositories: every source is declared here, in one visible place.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "WG-AutoSwitch"
include(":app", ":decide")
