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
rootProject.name = "ReadItToMe"
include(":app") // Android
include(":desktop") // Linux
// "shared" isn't a module: both apps compile its source directly, so they can't drift apart.
