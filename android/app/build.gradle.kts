plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.offlinelisten.booktts"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.offlinelisten.booktts"
        minSdk = 26
        targetSdk = 34
        versionCode = 38
        versionName = "1.10.10"

        ndk {
            // 只保留 ARM 架构。神经语音的原生库每个架构都要 20MB 以上，
            // x86/x86_64 只有模拟器用得上，装进 APK 太占地方。
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("offlinelisten.keystore")
            storePassword = "offlinelisten"
            keyAlias = "offlinelisten"
            keyPassword = "offlinelisten"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// 内置神经语音的运行时（AAR）里有 Java 类 + JNI 库 + onnxruntime，
// 是第三方二进制，不进 git 仓库（52 MB）。用 tools/fetch-neural-assets.ps1 取回，
// 声学模型也一样。缺了它时给一句清楚的提示，而不是一堆看不懂的依赖错误。
val sherpaAar = file("libs/sherpa-onnx-2.0.3.aar")
if (!sherpaAar.exists()) {
    throw GradleException(
        "缺少 libs/sherpa-onnx-2.0.3.aar（内置神经语音的运行时）。" +
            "请先运行 tools/fetch-neural-assets.ps1，从 sherpa-onnx 官方发布取回它和声学模型。"
    )
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.media:media:1.7.0")

    // PDF 解析：成熟库，正确处理中文 ToUnicode CMap
    // 注意 Maven 坐标 groupId 是 com.tom-roush（连字符），Java 包名才是 com.tom_roush.*（下划线）
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // 内置神经语音（离线）：sherpa-onnx 的 Android 运行时。
    // 这是「真正的男声」的来源 —— 手机系统引擎基本只带女声。
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))

    testImplementation("junit:junit:4.13.2")
}
