pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        mavenLocal() // Forge engine jars: run scripts/build-forge.sh first
    }
}
rootProject.name = "commander-thor"
include(":app")
