plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.alan0ford.transferface"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.alan0ford.transferface"
        minSdk = 31          // Android 12: "Nearby devices" is a permission of its own
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// No libraries: only the Android framework.
