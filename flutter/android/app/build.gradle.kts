import java.util.Properties

plugins {
    id("com.android.application")
    id("kotlin-android")
    id("dev.flutter.flutter-gradle-plugin")
}
val signingProperties = Properties().also { props ->
    rootProject.file("key.properties").takeIf { it.isFile }?.inputStream()?.use(props::load)
}
val preview = providers.gradleProperty("stemPreview").orNull == "true"

android {
    namespace = "com.github.sevagh.demucs_android"
    compileSdk = 36
    ndkVersion = "26.1.10909125"
    androidResources { noCompress += "bin" }
    defaultConfig {
        applicationId = "com.jhaa2k.stemstudio.flutter"
        minSdk = 26
        targetSdk = 36
        versionCode = flutter.versionCode
        versionName = flutter.versionName
        ndk {
            abiFilters += if (providers.gradleProperty("stemEmulator").orNull == "true") "x86_64" else "arm64-v8a"
        }
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = JavaVersion.VERSION_17.toString() }
    sourceSets.getByName("main").java.srcDirs("src/main/kotlin", "src/main/java")
    signingConfigs {
        if (signingProperties.isNotEmpty()) {
            create("owner") {
                storeFile = rootProject.file(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("owner") ?: if (preview) signingConfigs.getByName("debug") else null
            isMinifyEnabled = false // Keep verified native JNI class/method names for the preview.
            isShrinkResources = false
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}
flutter { source = "../.." }
