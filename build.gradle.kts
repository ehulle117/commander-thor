plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 has Kotlin built in (KGP 2.2.10); this pins the newer Kotlin that Compose's libraries need.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
