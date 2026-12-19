plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val watcherSigningReady = listOf(
    "WATCHER_KEYSTORE_PATH", "WATCHER_KEYSTORE_PASSWORD",
    "WATCHER_KEY_ALIAS", "WATCHER_KEY_PASSWORD"
).all { !System.getenv(it).isNullOrBlank() }

android {
    signingConfigs {
        if (watcherSigningReady) {
            create("watcherRelease") {
                storeFile = file(System.getenv("WATCHER_KEYSTORE_PATH"))
                storePassword = System.getenv("WATCHER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("WATCHER_KEY_ALIAS")
                keyPassword = System.getenv("WATCHER_KEY_PASSWORD")
            }
        }
    }
    namespace = "io.github.jpluker.watcherlauncher"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.jpluker.watcherlauncher"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (watcherSigningReady) signingConfig = signingConfigs.getByName("watcherRelease")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val media3Version = "1.11.1"
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-datasource:$media3Version")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
