plugins {
    id("com.android.application")
}

android {
    namespace = "dev.bikenav.turnrelay"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.bikenav.turnrelay"
        minSdk = 31          // Android 12: the BLUETOOTH_CONNECT / BLUETOOTH_ADVERTISE permissions
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

// No AndroidX: plain framework classes keep the download small.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
