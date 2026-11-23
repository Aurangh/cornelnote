plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.cornellink"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.cornellink"
        // Lenovo Tab P12 ships with Android 13; the Idea Tab Pro with 14.
        minSdk = 33
        targetSdk = 35
        // Each GitHub build gets a higher number, so Android accepts it as an update.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key for every build (here and on GitHub), so updates install over
    // the existing app without uninstalling it. Personal app in a private repo.
    signingConfigs {
        create("cornell") {
            storeFile = rootProject.file("signing/cornell-ink.jks")
            storePassword = "cornellink"
            keyAlias = "cornell"
            keyPassword = "cornellink"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("cornell") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("cornell")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")

    testImplementation("junit:junit:4.13.2")
}
