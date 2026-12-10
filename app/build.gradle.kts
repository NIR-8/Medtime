plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.nir8.medtime"
    compileSdk = 35
    signingConfigs {
        create("stableDebug") {
            storeFile = file("$projectDir/signing/medtime-debug.jks")
            storePassword = System.getenv("MEDTIME_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("MEDTIME_KEY_ALIAS") ?: ""
            keyPassword = System.getenv("MEDTIME_KEY_PASSWORD") ?: ""
        }
    }
    defaultConfig {
        applicationId = "com.nir8.medtime"
        minSdk = 23
        targetSdk = 35
        versionCode = 10
        versionName = "1.5.4"
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("stableDebug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.exifinterface:exifinterface:1.3.7")
}
