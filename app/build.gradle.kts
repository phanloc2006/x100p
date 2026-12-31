plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.x100p.camera"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.x100p.camera"
        minSdk = 30
        targetSdk = 35
        versionCode = 26
        versionName = "2.6"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
