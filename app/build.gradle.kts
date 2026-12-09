plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.samneang.mp3downloader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.samneang.mp3downloader"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "1.1.1"

        // armeabi-v7a (32-bit): Neang's phone could not install the arm64-only
        // v1.1 APK ("problem parsing the package"). A 32-bit build installs on
        // both 32-bit and 64-bit phones, so ship this ABI instead.
        ndk {
            abiFilters += "armeabi-v7a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // --- yt-dlp for Android (youtubedl-android) ---
    // Repo: https://github.com/yausername/youtubedl-android (NOT archived, GPL-3.0)
    // The app repo is public under GPL-3.0, so this dependency is fine.
    // Bundled yt-dlp version in 0.18.1: 2025.11.12 (13 months old at time of writing).
    // The app self-updates yt-dlp at runtime on first launch (see MainActivity.initYoutubeDl)
    // and offers a manual "Update yt-dlp" button, because sites change often.
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    // ffmpeg module — REQUIRED for MP3 extraction (-x --audio-format mp3).
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
