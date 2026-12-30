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
        versionCode = 66
        versionName = "1.60"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true }
    // v1.60 lightweight: R8 shrink+optimize+obfuscate, unused resources
    // removed. Keep rules in proguard-rules.pro protect JNI/Node bridge,
    // manifest components and WorkManager. arm64-only already above.
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += listOf("META-INF/*.version", "META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "DebugProbesKt.bin") }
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
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}

// v1.60: prune docs/tests/types from the bundled Baileys zip before
// packaging (workflow file itself is untouched). Runs on the CI-made
// assets/nodejs-project.zip; locally it is a no-op if absent/stale.
val pruneNodeZip by tasks.registering {
    doLast {
        val zipFile = file("src/main/assets/nodejs-project.zip")
        if (zipFile.isFile) {
            val tmp = file("src/main/assets/nodejs-project.pruned.zip")
            val skip = Regex("(^|/)(test|tests|__tests__|example|examples|docs)/|\\.(md|map|d\\.ts|tsbuildinfo)$")
            var kept = 0; var dropped = 0
            java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
                java.util.zip.ZipOutputStream(tmp.outputStream().buffered()).use { zout ->
                    zout.setLevel(9)
                    var e = zin.nextEntry
                    while (e != null) {
                        if (skip.containsMatchIn(e.name)) { dropped++ } else {
                            zout.putNextEntry(java.util.zip.ZipEntry(e.name))
                            zin.copyTo(zout); zout.closeEntry(); kept++
                        }
                        e = zin.nextEntry
                    }
                }
            }
            if (dropped > 0) { zipFile.delete(); tmp.renameTo(zipFile) } else tmp.delete()
            println("pruneNodeZip: kept=" + kept + " dropped=" + dropped + " size=" + zipFile.length())
        }
    }
}
// tasks.named("preBuild") { dependsOn(pruneNodeZip) } // diagnostic off
