pluginManagement {
    val kotlinVersion = providers.gradleProperty("kotlin.version").get()
    val agpVersion = providers.gradleProperty("androidGradlePlugin.version").get()
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    plugins {
        id("org.jetbrains.kotlin.multiplatform") version kotlinVersion
        id("org.jetbrains.kotlin.android") version kotlinVersion
        id("org.jetbrains.kotlin.plugin.serialization") version kotlinVersion
        id("org.jetbrains.kotlin.plugin.compose") version kotlinVersion
        id("com.android.application") version agpVersion
        id("com.android.library") version agpVersion
    }
}
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "Starfish"
include(":shared", ":apps:tv", ":apps:android")
