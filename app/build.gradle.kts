plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.urlaubsplaner.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.urlaubsplaner.app"
        minSdk = 26
        targetSdk = 35
        // Auf GitHub zählt jeder Build hoch, damit Android neue APKs als Update erkennt.
        val buildNummer = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = buildNummer
        versionName = "0.1.$buildNummer"
    }

    // Fester Testschlüssel im Repo: Jede gebaute APK hat dieselbe Signatur,
    // sonst lehnt Android ein Update über die installierte Version ab.
    // Bewusst nur ein Debug-Schlüssel (Passwort "android"), kein Release-Schlüssel.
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
        compose = true
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
}
