plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.messenger"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.multiwa.messenger"
        minSdk = 26
        targetSdk = 34
        versionCode = 67
        versionName = "1.61"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true }
    // v1.60 lightweight: R8 shrink+optimize+obfuscate, unused resources
    // removed. Keep rules in proguard-rules.pro protect JNI/Node bridge,
    // manifest components and WorkManager. arm64-only already above.
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.work:work-runtime:2.9.0")
    // Lottie (Airbnb, Apache-2.0) empty/loading animation; ProfileInstaller
    // (AndroidX, Apache-2.0) applies the shipped baseline profile.
    implementation("com.airbnb.android:lottie-compose:6.5.2")
    // Play Services Auth: Google Drive appDataFolder authorization
    // (AuthorizationClient, drive.appdata scope). No client secret in app.
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    // Baseline profile ships in src/main/baselineProfiles (AGP packages it); no extra runtime dep.
}

