pluginManagement {
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.chaquo.python") {
                // Resolve the implementation module directly. This avoids relying on
                // the Gradle plugin marker artifact, which intermittently failed in CI.
                useModule("com.chaquo.python:gradle:${requested.version}")
            }
        }
    }
    repositories {
        google()
        // Google-hosted mirror of Maven Central, used as a fallback for CI reliability.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "AuroraMusic"
include(":app")
