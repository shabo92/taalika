plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.taalika"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.taalika"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // The release key comes from the TAALIKA_KEYSTORE GitHub secret (decoded by the
    // workflow to app/release.jks). The keystore file itself is the secret, so the store
    // password can live here. Every build signed with it can update the installed app.
    val releaseKeystore = file("release.jks")
    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = "taalika-store"
                keyAlias = "taalika"
                keyPassword = "taalika-store"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the secret (e.g. a fork) fall back to the debug key so the build still works.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
