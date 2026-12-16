import java.util.Properties

plugins {
    id("com.android.application")
    // AGP 9 provides built-in Kotlin support; only the Compose compiler plugin is declared explicitly.
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun signingValue(vararg envNames: String, propName: String): String? {
    for (envName in envNames) {
        val value = System.getenv(envName)
        if (!value.isNullOrEmpty()) return value
    }
    return keystoreProperties.getProperty(propName)?.takeIf { it.isNotEmpty() }
}

val releaseStorePath = signingValue("DIRECTROUTER_KEYSTORE_PATH", "KEYSTORE_PATH", "KEYSTORE_FILE", propName = "storeFile")?.trim()?.takeIf { it.isNotEmpty() }
val releaseStorePassword = signingValue("DIRECTROUTER_KEYSTORE_PASSWORD", "KEYSTORE_PASSWORD", propName = "storePassword")
val releaseKeyAlias = signingValue("DIRECTROUTER_KEY_ALIAS", "KEY_ALIAS", propName = "keyAlias")?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeyPassword = signingValue("DIRECTROUTER_KEY_PASSWORD", "KEY_PASSWORD", propName = "keyPassword")
val releaseStoreFile = releaseStorePath?.let { rootProject.file(it) }
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrEmpty() &&
    !releaseKeyPassword.isNullOrEmpty()

if (releaseStorePath != null && (releaseStoreFile == null || !releaseStoreFile.isFile)) {
    logger.warn("Release keystore file not found at '$releaseStorePath'; release APK will be built unsigned.")
}

android {
    namespace = "com.directrouter.app"
    compileSdk = 37
    // AndroidX/Compose artifacts require API 37 minor releases (e.g. Compose UI 1.13.x needs 37.1).
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.directrouter.app"
        minSdk = 26
        // Target Android 16 (API 36); API 37 enforces ACCESS_LOCAL_NETWORK runtime permission.
        targetSdk = 36
        versionCode = 5
        versionName = "1.3.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    dependenciesInfo {
        // Disables Google dependency metadata block in APK/AAB (required by IzzyOnDroid & F-Droid).
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric requires merged resources/manifest to inflate Compose UI.
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.google.zxing:core:3.5.4")

    implementation("com.wgtunnel:hevtunnel:1.14.8")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")

    // JVM Compose UI tests via Robolectric.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
