plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val forgeTag = "forge-2.0.16" // keep in step with FORGE_TAG in scripts/build-forge.sh
val forgeVersion = forgeTag.removePrefix("forge-")

android {
    namespace = "commanderthor"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "io.github.ehulle117.commanderthor"
        minSdk = 33 // Android 13, what the Thor runs
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.0"
        buildConfigField("String", "FORGE_TAG", "\"$forgeTag\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Release = not debuggable: Forge's AI runs 6-10x slower in a debuggable build (Phase 0).
    // Published APKs are signed with the release key, passed in by the release workflow (never committed).
    // Without it (local and CI builds) the debug key signs, which can't update a published install.
    val releaseKey = System.getenv("CT_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = releaseKey
            storePassword = System.getenv("CT_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("CT_KEY_ALIAS") ?: "commanderthor"
            keyPassword = System.getenv("CT_KEY_PASSWORD") ?: System.getenv("CT_KEYSTORE_PASSWORD")
        }
    }
    buildTypes { release { signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug") } }
    packaging { resources { excludes += setOf("META-INF/**") } }
}

// Forge's card data bundle (from scripts/build-forge.sh), shipped as an APK asset.
val forgeResAsset by tasks.registering(Copy::class) {
    val bundle = rootProject.file(".forge/forge-res-$forgeTag.zip")
    doFirst { check(bundle.exists()) { "Missing $bundle: run scripts/build-forge.sh" } }
    from(bundle) { rename { "forge-res.zip" } }
    into(layout.buildDirectory.dir("generated/forgeRes"))
}
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addStaticSourceDirectory(layout.buildDirectory.dir("generated/forgeRes").get().asFile.path)
    }
}
tasks.named("preBuild") { dependsOn(forgeResAsset) }

dependencies {
    implementation("forge:forge-gui:$forgeVersion") {
        // Networking and test libraries an offline AI game never loads. (org.jupnp stays: IGuiBase's signatures use it.)
        exclude(group = "io.netty"); exclude(group = "org.eclipse.jetty")
        exclude(group = "org.testng"); exclude(group = "org.mockito"); exclude(group = "org.assertj")
    }
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
}
