plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "local.lpssend" // Kotlin package of the sources (internal); the app identity is applicationId
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.andreavivoda.lps.send"
        minSdk = 23
        targetSdk = 36
        versionCode = 4
        versionName = "1.0.0"
    }

    // Release signing: the key never lives in the repository. It is read from environment variables
    // (GitHub Actions secrets, or set by hand for a local release build). Without them assembleRelease
    // produces an unsigned APK.
    val keystoreFile = System.getenv("LPS_KEYSTORE_FILE")
    signingConfigs {
        if (!keystoreFile.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("LPS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LPS_KEY_ALIAS")
                keyPassword = System.getenv("LPS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // a test build installs next to the real app (its own settings), named "LPS Send test"
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
        }
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // QR code reader of the built-in scanner (Apache License 2.0): pure Java, no Google services needed
    implementation("com.google.zxing:core:3.5.3")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
