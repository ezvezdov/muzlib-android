plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "com.ezvezdov.muzlib"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.ezvezdov.muzlib"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // arm64-v8a: real devices, x86_64: emulator
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

chaquopy {
    defaultConfig {
        // Must match a Python installed on the build machine (python3.14 on PATH)
        version = "3.14"
        pip {
            install("yt-dlp")
            install("ytmusicapi")
            install("mutagen")
            // syncedlyrics (needs native rapidfuzz), deno and FFmpeg are
            // left out until the Week 2 feasibility spike.
        }
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
