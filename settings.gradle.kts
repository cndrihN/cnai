pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven {
                    name = "GoogleMavenCentralAsiaMirror"
                    url = uri("https://maven-central-asia.storage-download.googleapis.com/maven2/")
                }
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
        mavenCentral()
    }
}

rootProject.name = "CNAI"
include(":app")
