plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "net.akakitune87.consolelauncher"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "net.akakitune87.consolelauncher"
        minSdk = 33 // AGSL (RuntimeShader) は API 33+
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }

    // CI では Secrets から復元した開発 PC のデバッグ鍵を明示的に使う（PC から入れたものと同じ署名にして上書き更新できるように）
    System.getenv("CI_DEBUG_KEYSTORE")?.let { path ->
        signingConfigs.getByName("debug") {
            storeFile = file(path)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // ネイティブ UI（Compose + AGSL）。WebView 版 UI は assets/www のまま併存。
    val bom = platform("androidx.compose:compose-bom:2025.10.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.10.1")
}
