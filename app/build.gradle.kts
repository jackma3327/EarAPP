plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.yscoco.yssound.local"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yscoco.yssound.local"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    flavorDimensions += "permissionMode"
    productFlavors {
        create("local") {
            dimension = "permissionMode"
            versionNameSuffix = "-bt-minimal"
            buildConfigField("boolean", "ENABLE_BLUETOOTH_LINK", "true")
        }
        create("zeroPermission") {
            dimension = "permissionMode"
            versionNameSuffix = "-zero-permission"
            buildConfigField("boolean", "ENABLE_BLUETOOTH_LINK", "false")
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 使用 debug 签名，保证 GitHub Actions 产出的 release APK 可直接安装。
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// 零第三方依赖：仅使用 Android Framework API，避免引入任何隐式 Provider / Service / 网络库。
dependencies {
}
