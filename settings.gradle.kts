// WG-AutoSwitch für Android – Projektstruktur
//
// :app     – die einzige App (Dienst, UI, Speicher, Tunnel)
// :decide  – reine Entscheidungslogik ohne Android-Importe, auf der JVM testbar
//            (eigenes Modul, damit der Compiler Android-Importe gar nicht erst zulässt)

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
    // Keine projektlokalen Repositories: alle Quellen sind hier zentral und sichtbar.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "WG-AutoSwitch"
include(":app", ":decide")
