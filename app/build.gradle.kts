plugins {
    id("com.android.application")
}

android {
    namespace = "dev.banshpal.localmind"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.banshpal.localmind"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            // The bundled llama.cpp engine is built for 64-bit ARM phones only.
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Release signing: uses your keystore when LM_KEYSTORE is set (CI secrets), else the debug key.
    // A stable keystore matters: updates with a different key force an uninstall, which deletes
    // downloaded models.
    val ksPath = System.getenv("LM_KEYSTORE")
    signingConfigs {
        if (ksPath != null && file(ksPath).exists()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("LM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LM_KEY_ALIAS")
                keyPassword = System.getenv("LM_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Extract .so files to nativeLibraryDir: the engine executable must live on disk
            // there to be allowed to run (Android W^X policy).
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

// No dependencies: the UI is plain Android framework views.
