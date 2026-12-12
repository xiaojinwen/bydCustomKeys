// v3.0.0：UI 层重构为 Kotlin + Jetpack Compose，构建链从手工 aapt2/javac 迁移到 Gradle。
// 版本对齐 E:/project/memory-freeform 的工具链（AGP 8.13.2 / Kotlin 2.3.20 /
// compose-bom 2026.03.01），保证本机离线缓存全部命中。
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
}
