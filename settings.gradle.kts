pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "elyms-music"

include(":app")
include(":domain")
include(":ui")
include(":playback")
include(":source-api")
include(":source")
include(":data")
include(":rust-bridge")
