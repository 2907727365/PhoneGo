import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "com.phoneagent.app"
    compileSdk = 34

    // arm64 only: bundled Python runtime and helper are built for arm64-v8a.
    lint {
        disable += "ChromeOsAbiSupport"
    }

    defaultConfig {
        applicationId = "com.phoneagent.app"
        minSdk = 29 // Android 10
        targetSdk = 34
        versionCode = 11
        versionName = "0.4.7"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("release") {
            val props = rootProject.file("keystore.properties")
            if (props.exists()) {
                val values = Properties().apply { props.inputStream().use { load(it) } }
                storeFile = rootProject.file(values.getProperty("storeFile", "phonego-release.jks"))
                storePassword = values.getProperty("storePassword")
                keyAlias = values.getProperty("keyAlias", "phonego")
                keyPassword = values.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    kotlinOptions { jvmTarget = "17" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

chaquopy {
    defaultConfig {
        val localPython = rootProject.file("local.properties").let { props ->
            if (props.exists()) Properties().apply { props.inputStream().use { load(it) } }
                .getProperty("python.path") else null
        }
        buildPython(localPython ?: System.getenv("BUILD_PYTHON") ?: "python3")
        pip {
            install("requests")
            install("PyYAML")
            install("spake2")
            install("cryptography")
        }
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.11.0")
}
