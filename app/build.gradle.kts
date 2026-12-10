plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.nir8.medtime"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nir8.medtime"
        minSdk = 23
        targetSdk = 35
        versionCode = 5
        versionName = "1.4.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}