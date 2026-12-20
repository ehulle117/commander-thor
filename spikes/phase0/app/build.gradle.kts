plugins { id("com.android.application") }

android {
    namespace = "commanderthor.spike"
    compileSdk = 35
    defaultConfig {
        applicationId = "commanderthor.spike"
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Release = not debuggable (debuggable ART code is far slower); signed with the debug key for sideloading.
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    packaging { resources { excludes += setOf("META-INF/**") } }
}

dependencies {
    implementation("forge:forge-gui:2.0.16") {
        // Networking/test deps a local AI game never touches. (jupnp stays: IGuiBase signatures reference it.)
        exclude(group = "io.netty"); exclude(group = "org.eclipse.jetty");
        exclude(group = "org.testng"); exclude(group = "org.mockito"); exclude(group = "org.assertj")
    }
}
