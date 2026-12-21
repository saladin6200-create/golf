plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.saladin.golfphone"
    compileSdk = 35

    defaultConfig {
        // same id and signing key as the watch app, so the two can talk to each other
        applicationId = "io.github.saladin.golfwatch"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
    }
    signingConfigs {
        create("fixed") {
            storeFile = file("../app/golfwatch.jks")
            storePassword = "golfwatch"
            keyAlias = "golfwatch"
            keyPassword = "golfwatch"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
}
