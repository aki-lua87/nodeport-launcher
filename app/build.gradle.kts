plugins {
    id("com.android.application")
}

android {
    namespace = "net.akakitune87.consolelauncher"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "net.akakitune87.consolelauncher"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // 依存ゼロ。UI は assets/www の HTML/JS、ネイティブ側は素の Android API のみ。
}
