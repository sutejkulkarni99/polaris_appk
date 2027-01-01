plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.quietpanel.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.quietpanel.app"
        minSdk = 28
        targetSdk = 34
        versionCode = 23
        versionName = "4.7.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Fixed debug key in the repo so every CI build can update the installed app (no uninstall needed)
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // v2.2 on-device wake word "Polaris" + "stop/snooze" (Vosk, offline). The model is not in the app: panels get it from Polaris after linking.
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    // v4.5 speech engine for simple sentences on the device (sherpa-onnx 2.0.4, Apache 2.0). CI downloads the file, see the workflow.
    implementation(files("libs/sherpa-onnx.aar"))
}
