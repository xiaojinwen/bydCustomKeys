import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名沿用手工链时代的 freeflow debug.keystore（pass android），保证车机上覆盖安装不断签。
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.xiaojw.dpadavc"
    // compose-bom 2026.03.01 要求 compileSdk 36
    compileSdk = 36

    defaultConfig {
        applicationId = "com.xiaojw.bydCustomKeys"
        minSdk = 26
        targetSdk = 33
        versionCode = 50
        versionName = "3.3.10"
    }

    signingConfigs {
        if (keystoreProps["storeFile"] != null) {
            create("release") {
                storeFile = file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreProps["storeFile"] != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            if (keystoreProps["storeFile"] != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    applicationVariants.all {
        outputs.all {
            (this as? com.android.build.gradle.internal.api.BaseVariantOutputImpl)
                ?.outputFileName = "DpadAvc.apk"
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // ★ v3.2.0：UI 层换用 miuix 组件库（与记忆小窗同款，HyperOS 风格），不再依赖 material3
    implementation("top.yukonga.miuix.kmp:miuix:0.8.8")
    implementation("androidx.compose.material:material-ripple")
    implementation("androidx.activity:activity-compose:1.12.4")
    // 服务层（无障碍/按键路由/车控/指令引擎）保留 Java，与 UI 层混编
    implementation("androidx.core:core:1.13.1")
}
