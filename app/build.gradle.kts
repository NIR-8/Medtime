plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val releaseDate = java.time.LocalDate.now(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
android {
    buildFeatures { buildConfig = true }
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
        buildConfigField("String", "RELEASE_DATE", "\"$releaseDate\"")
        applicationId = "com.nir8.medtime"
        minSdk = 23
        targetSdk = 35
        versionCode = 1000 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "1.8.9"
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
    testImplementation("junit:junit:4.13.2")
}
