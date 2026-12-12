plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// No AndroidX: platform APIs only, so the APK stays tiny.
android {
    namespace = "com.real3rr0r303yt.nothingisland"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.real3rr0r303yt.nothingisland"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation(libs.junit)
}
