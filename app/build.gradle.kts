plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.technologic.glow3d"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.technologic.glow3d"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
        // only real phone CPUs -> much smaller APK
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // fixed signature so every new version installs over the old one
    signingConfigs {
        create("technologic") {
            storeFile = file("glow3d.jks")
            storePassword = "technologic3d"
            keyAlias = "glow3d"
            keyPassword = "technologic3d"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("technologic")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("technologic")
        }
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
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    // Person / subject cut-out (on device)
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
}
