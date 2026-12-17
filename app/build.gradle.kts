import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val releaseDate = LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0).coerceAtLeast(0)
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
        versionCode = 1000 + buildNumber
        // Unique patch version per GitHub build so the release checker sees every published APK.
        versionName = "1.8.$buildNumber"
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
