plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 稳定签名：若提供了 keystore（GitHub Secrets 或本地 gradle.properties），
// debug 与 release 都使用同一把私钥，保证多次构建可直接覆盖升级。
// 未提供时退回 AGP 默认 debug keystore（每次 CI 运行都会生成新密钥，无法覆盖安装）。
val keystorePathProp = providers.gradleProperty("keystorePath").orNull
val keystorePasswordProp = providers.gradleProperty("keystorePassword").orNull
val keyAliasProp = providers.gradleProperty("keyAlias").orNull
val keyPasswordProp = providers.gradleProperty("keyPassword").orNull
val useStableSigning = !keystorePathProp.isNullOrBlank() &&
    !keystorePasswordProp.isNullOrBlank() &&
    !keyAliasProp.isNullOrBlank() &&
    !keyPasswordProp.isNullOrBlank()

android {
    namespace = "com.yscoco.yssound.local"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yscoco.yssound.local"
        minSdk = 23
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
    }

    signingConfigs {
        if (useStableSigning) {
            create("stable") {
                storeFile = file(keystorePathProp!!)
                storePassword = keystorePasswordProp
                keyAlias = keyAliasProp
                keyPassword = keyPasswordProp
            }
        }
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
        getByName("debug") {
            signingConfig = if (useStableSigning) {
                signingConfigs.getByName("stable")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (useStableSigning) {
                signingConfigs.getByName("stable")
            } else {
                signingConfigs.getByName("debug")
            }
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
