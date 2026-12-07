plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dk80.tool"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dk80.tool"
        minSdk = 26
        targetSdk = 34
        versionCode = 29
        versionName = "1.0.29"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // APK 输出命名：DK80_Tool_v<versionName>.apk
    applicationVariants.configureEach {
        for (output in outputs) {
            (output as com.android.build.gradle.internal.api.ApkVariantOutputImpl).outputFileName =
                "DK80_Tool_v${versionName}.apk"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    /* BOM 必须与 material3 配套：旧 BOM(2024.01.00) 的 animation-core 1.5 缺少
     * KeyframesSpecConfig.at() 新签名，新版 material3 的 CircularProgressIndicator
     * 运行时调它直接 NoSuchMethodError 闪退（弹窗标题转圈动画触发的崩溃） */
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.6")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
