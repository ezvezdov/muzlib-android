import javax.inject.Inject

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
            // Signed with this computer's debug key, so it installs over the debug build
            // (keeping the app's data). Not for publishing to a store.
            signingConfig = signingConfigs.getByName("debug")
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
    packaging {
        jniLibs {
            // Extract native libs to nativeLibraryDir, the only place Android allows
            // executing binaries from (ffmpeg, ffprobe and qjs are run as subprocesses).
            useLegacyPackaging = true
        }
    }
}

chaquopy {
    defaultConfig {
        // Must match a Python installed on the build machine (python3.14 on PATH)
        version = "3.14"
        pip {
            install("yt-dlp")
            install("yt-dlp-ejs")
            install("ytmusicapi")
            install("mutagen")
            install("rich")
            install("questionary")
            // rapidfuzz has no Android wheels; this local wheel is its pure-Python
            // fallback (the C++ extensions were stripped out).
            install("wheels/rapidfuzz-3.14.6-py3-none-any.whl")
            install("syncedlyrics")
        }
    }
    sourceSets {
        getByName("main") {
            // Use the muzlib core straight from its sibling checkout; another checkout
            // (e.g. a git worktree) can be used with -PmuzlibSrc=/path/to/muzlib/src
            srcDir(providers.gradleProperty("muzlibSrc").getOrElse("../../muzlib/src"))
        }
    }
}

// ffmpeg, ffprobe and QuickJS (yt-dlp's JS runtime) built for Android, taken from
// the youtubedl-android AARs without using the rest of those libraries.
val nativeTools: Configuration by configurations.creating {
    isTransitive = false
}

// Libraries ffmpeg needs that youtubedl-android ships in its Python bundle instead of
// the ffmpeg one. They are packaged under unique names (only lib*.so files get
// installed, and the names must not clash with other libraries); android_env.py
// links them back to their real names. Keep both lists in sync.
val FFMPEG_EXTRA_LIBS = mapOf(
    "libc++_shared.so" to "libffx_cxx_shared.so",
    "libexpat.so.1.11.1" to "libffx_expat.so",
    "libcrypto.so.3" to "libffx_crypto.so",
    "libandroid-support.so" to "libffx_android_support.so",
    "libandroid-posix-semaphore.so" to "libffx_android_posix_semaphore.so",
)

abstract class ExtractNativeTools : DefaultTask() {
    @get:InputFiles
    abstract val aars: ConfigurableFileCollection

    /** Library name inside youtubedl-android's Python bundle -> name to package it under */
    @get:Input
    abstract val extraLibs: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun extract() {
        val abis = listOf("arm64-v8a", "x86_64")
        // ffmpeg needs libc++_shared.so, which youtubedl-android ships inside its
        // zipped Python. Unpack that archive first to take the library from it.
        val pythonZips = temporaryDir.resolve("python")
        fs.sync {
            into(pythonZips)
            aars.forEach { aar ->
                from(archives.zipTree(aar)) {
                    abis.forEach { include("jni/$it/libpython.zip.so") }
                }
            }
        }
        fs.sync {
            into(outputDir)
            includeEmptyDirs = false
            aars.forEach { aar ->
                from(archives.zipTree(aar)) {
                    for (abi in abis) {
                        include("jni/$abi/libffmpeg.so", "jni/$abi/libffmpeg.zip.so", "jni/$abi/libffprobe.so", "jni/$abi/libqjs.so")
                    }
                    eachFile { path = path.removePrefix("jni/") }
                }
            }
            for (abi in abis) {
                for ((source, shipped) in extraLibs.get()) {
                    from(archives.zipTree(pythonZips.resolve("jni/$abi/libpython.zip.so"))) {
                        include("usr/lib/$source")
                        eachFile { path = "$abi/$shipped" }
                    }
                }
            }
        }
    }
}

val extractNativeTools = tasks.register<ExtractNativeTools>("extractNativeTools") {
    aars.from(nativeTools)
    extraLibs.set(FFMPEG_EXTRA_LIBS)
    outputDir.set(layout.buildDirectory.dir("generated/nativeTools"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(extractNativeTools, ExtractNativeTools::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.recyclerview)
    // Streaming songs (ExoPlayer) with a media session: background playback, notification
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    // Downloads in a foreground worker that outlives the screens and is restarted by the system
    implementation(libs.androidx.work.runtime)
    nativeTools(variantOf(libs.youtubedl.android.ffmpeg) { artifactType("aar") })
    nativeTools(variantOf(libs.youtubedl.android.library) { artifactType("aar") })
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
