plugins {
    id("com.android.application") version "9.5.3" apply false
    // Kotlin itself is provided by AGP 9 built-in Kotlin; only the Compose
    // compiler plugin still needs an explicit version (it must match KGP).
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
