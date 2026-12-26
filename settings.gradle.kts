pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // Asia-Pacific mirror of Maven Central reduces dependency throttling in CI.
        maven {
            name = "GoogleMavenCentralAsiaMirror"
            url = uri("https://maven-central-asia.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Keep Maven Central as the fallback for artifacts not yet present on the mirror.
        maven {
            name = "GoogleMavenCentralAsiaMirror"
            url = uri("https://maven-central-asia.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "CNAI"
include(":app")
