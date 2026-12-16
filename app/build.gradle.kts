import java.net.URI
import java.security.MessageDigest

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
        versionCode = 24
        versionName = "1.9.10"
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

// Nothing's Glyph Developer Kit (back lights as a second flashlight). Nothing publishes it without a
// licence, so it is fetched at build time from their repo, pinned by hash, and never committed.
val glyphSdk = file("libs/glyph-matrix-sdk-2.0.aar").also { f ->
    if (!f.exists()) {
        f.parentFile.mkdirs()
        URI("https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar")
            .toURL().openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
    }
    val sha = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    if (sha != "329393019db5f0f987c6245855d13fa273d06756c68829ca0f6ae686ba336da1") {
        f.delete()
        error("Glyph SDK changed upstream; review it, then update the hash in app/build.gradle.kts")
    }
}

dependencies {
    implementation(files(glyphSdk))
    testImplementation(libs.junit)
}
