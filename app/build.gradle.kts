plugins {
    id("com.android.application")
}

android {
    namespace = "com.banshpallabs.ekant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.banshpallabs.ekant"
        minSdk = 26
        targetSdk = 36
        // CI builds number themselves from the workflow run, so every Play upload has a higher
        // versionCode than the last one (Play rejects a repeated versionCode).
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = if (run != null) 1000 + run else 4
        versionName = if (run != null) "2.2.$run" else "2.2.0"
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

    // AdMob: debug builds always use Google's test ads (clicking your own live ads can get the
    // AdMob account suspended); release builds use the real Ekant ad units.
    buildTypes {
        debug {
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "AD_APP_OPEN", "\"ca-app-pub-3940256099942544/9257395921\"")
            buildConfigField("String", "AD_INTERSTITIAL", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "AD_REWARDED", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "AD_BANNER", "\"ca-app-pub-3940256099942544/9214589741\"")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-4835398145264970~4800822846"
            buildConfigField("String", "AD_APP_OPEN", "\"ca-app-pub-4835398145264970/9082848638\"")
            buildConfigField("String", "AD_INTERSTITIAL", "\"ca-app-pub-4835398145264970/7769766962\"")
            buildConfigField("String", "AD_REWARDED", "\"ca-app-pub-4835398145264970/9286862768\"")
            buildConfigField("String", "AD_BANNER", "\"ca-app-pub-4835398145264970/5054818769\"")
        }
    }

    buildFeatures {
        buildConfig = true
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

// The UI is plain Android framework views. The only libraries are for ads and the
// privacy-consent form that ads need in the EEA/UK.
dependencies {
    implementation("com.google.android.gms:play-services-ads:25.5.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
}
