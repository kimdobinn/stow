plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// What Stow and Stow Music share: YouTube requests and yt-dlp, the sign-in, the self-update, the
// language, the colours and the small controls. The files keep Stow's package names.
android {
    namespace = "dev.stow.core"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    // The sign-in web view: no X-Requested-With header, and cookies with their real attributes.
    implementation(libs.androidx.webkit)
    testImplementation(libs.junit)
    // The real org.json (Android's is a stub in unit tests).
    testImplementation(libs.json)
}
