import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing credentials come from local.properties (untracked) or environment variables.
// Nothing secret is stored in this tracked Gradle file.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) runCatching { f.inputStream().use { load(it) } }
}
fun signingValue(propName: String, envName: String): String? =
    localProps.getProperty(propName)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("lp.keystore.file", "LP_KEYSTORE_FILE") ?: "keystore/liquidplayer-release.jks"
val releaseStorePassword = signingValue("lp.store.password", "LP_STORE_PASSWORD")
val releaseKeyAlias = signingValue("lp.key.alias", "LP_KEY_ALIAS") ?: "liquidplayer"
val releaseKeyPassword = signingValue("lp.key.password", "LP_KEY_PASSWORD") ?: releaseStorePassword
val hasReleaseSigning = releaseStorePassword != null &&
    rootProject.file(releaseStoreFile).exists()
// Optional CI guard: fail assembleRelease when the release key is missing instead of quietly
// producing a debug-signed release APK (that APK cannot update-install over a real release).
val requireReleaseSigning = (signingValue("lp.require.release.signing", "LP_REQUIRE_RELEASE_SIGNING") ?: "false")
    .equals("true", ignoreCase = true)

android {
    namespace = "com.liquidplayer.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.liquidplayer.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 23
        versionName = "2.6"
        vectorDrawables { useSupportLibrary = true }
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // Fixed release key kept in the repo so every future build installs as an update.
        // Passwords are supplied through local.properties or LP_* environment variables.
        create("release") {
            storeFile = rootProject.file(releaseStoreFile)
            storePassword = releaseStorePassword ?: ""
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword ?: ""
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Safe local fallback: when no signing secrets are available, debug signing keeps
            // local builds working. CI / release builds set LP_STORE_PASSWORD (or local props).
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        // About reads the real version from BuildConfig instead of a hard coded string.
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

// Release signing safety: warn loudly, and (with lp.require.release.signing=true) fail the
// release build when no release key/password was supplied.
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst {
        if (!hasReleaseSigning) {
            val message = "WARNING: hasReleaseSigning == false. This release build will be " +
                "signed with the DEBUG key, so it cannot update over a properly signed release " +
                "APK (INSTALL_FAILED_UPDATE_INCOMPATIBLE). Set lp.store.password / lp.key.password " +
                "in local.properties or LP_STORE_PASSWORD / LP_KEY_PASSWORD, or put the release " +
                "keystore at $releaseStoreFile."
            logger.warn(message)
            if (requireReleaseSigning) {
                throw GradleException(
                    "Release signing is required (lp.require.release.signing=true) but no release " +
                        "keystore/password was found. Refusing to build an unsigned/debug-signed release."
                )
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.biometric:biometric:1.1.0")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")

    // Optional fallback engine for containers/codecs the device ExoPlayer stack rejects.
    implementation("org.videolan.android:libvlc-all:3.6.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
