plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.xiaolu.netdisk"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.xiaolu.netdisk"
        minSdk = 24
        targetSdk = 34
        versionCode = 7
        versionName = "2.0.5"
    }

    buildFeatures { buildConfig = true }

    ndk { abiFilters += "arm64-v8a" }

    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 无第三方依赖：TDLib 原生库在 jniLibs，Java 接口在源码 org.drinkless.tdlib
}
