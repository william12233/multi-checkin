plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.chou.multicheckin"
    compileSdk = 34
    // versionCode 由 CI run number 帶入（見 .github/workflows/build.yml），確保每版遞增、可覆蓋安裝。
    val ciRun = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
    defaultConfig {
        applicationId = "com.chou.multicheckin"
        minSdk = 26
        targetSdk = 34
        versionCode = ciRun
        versionName = "0.1.$ciRun"
    }
    signingConfigs {
        // 固定簽章金鑰（app/keystore.p12）：CI 預設 debug keystore 每台 runner 都不同，
        // 會導致新版無法覆蓋安裝、必須解除安裝重登。debug/release 都用這把，永遠不換。
        create("stable") {
            storeFile = file("keystore.p12")
            storePassword = "multicheckin"
            keyAlias = "multicheckin"
            keyPassword = "multicheckin"
            storeType = "PKCS12"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("stable") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
