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
        versionCode = 13
        versionName = "1.8.0"
    }

    // Release key comes from CI secrets (see release.yml); local builds fall back to the debug key.
    val keystore = System.getenv("NOTHING_KEYSTORE")
    signingConfigs {
        create("release") {
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = System.getenv("NOTHING_KEYSTORE_PASSWORD")
                keyAlias = "nothing"
                keyPassword = System.getenv("NOTHING_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    lint {
        checkReleaseBuilds = false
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
