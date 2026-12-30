plugins {
    id("com.android.application")
}

android {
    namespace = "com.shield.afr"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.trueframerate"
        minSdk = 30
        targetSdk = 30
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The GitHub build passes the signing key in; local builds without one still work.
    val keyFile = System.getenv("TRUEFRAMERATE_KEYSTORE")
    signingConfigs {
        if (keyFile != null) {
            create("release") {
                storeFile = file(keyFile)
                storePassword = System.getenv("TRUEFRAMERATE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TRUEFRAMERATE_KEY_ALIAS")
                keyPassword = System.getenv("TRUEFRAMERATE_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keyFile != null) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = false
        buildConfig = true
    }

    lint {
        // Lint refuses to build releases for old targets, but the Shield itself runs Android 11.
        disable += "ExpiredTargetSdkVersion"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.recyclerview:recyclerview:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.6.4")

    testImplementation("junit:junit:4.13.2")
}
