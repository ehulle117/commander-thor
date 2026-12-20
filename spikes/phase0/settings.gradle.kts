pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        mavenLocal() // Forge 2.0.16 jars from `mvn install` in a Forge checkout (see README)
    }
}
rootProject.name = "phase0-spike"
include(":app")
