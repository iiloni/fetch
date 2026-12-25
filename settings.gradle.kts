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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // GeckoView is published only to Mozilla's Maven repository.
        exclusiveContent {
            forRepository {
                maven("https://maven.mozilla.org/maven2/") { name = "Mozilla" }
            }
            filter { includeGroup("org.mozilla.geckoview") }
        }
        mavenCentral()
    }
}

rootProject.name = "fetch"

include(":app")
include(":core:design")
include(":core:engine")
include(":core:data")

// For the end-to-end tests alone.
include(":linkapps")
