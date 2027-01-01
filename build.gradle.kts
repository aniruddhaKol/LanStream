// DLNA TV: an Android TV screensaver and dashboard. Photos from a DLNA server, clock, weather with humidity and AQI;
// the app also plays internet radio.
plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.20"
}

android {
    namespace = "app.adc.dlnatv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.adc.dlnatv"
        minSdk = 26 // Android 8.0 (Mi Box S runs Android TV 9)
        targetSdk = 36
        // Build number: build.ps1 adds 1 on every build. versionName: patch +1 in every release (0.1.0 … 0.1.49, then 0.2.0).
        versionCode = file("build-number.txt").readText().trim().toInt()
        versionName = "0.1.3"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // same key for every build, so updates install over each other
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // Internet Radio playback (plain streams and HLS)
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
}
