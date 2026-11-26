plugins {
    id("com.android.application") version "9.4.1" apply false
    // AGP 9 の内蔵 Kotlin (2.2.10) に合わせた Compose コンパイラ
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
