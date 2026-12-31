import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun localOrEnv(key: String): String =
    localProps.getProperty(key)?.trim().takeUnless { it.isNullOrBlank() }
        ?: System.getenv(key)?.trim().orEmpty()

fun String.escapeBuildConfig(): String =
    replace("\\", "\\\\").replace("\"", "\\\"")

val releaseKeystorePath = localOrEnv("SHUHUI_KEYSTORE_PATH")
val releaseKeystorePassword = localOrEnv("SHUHUI_KEYSTORE_PASSWORD")
val releaseKeyAlias = localOrEnv("SHUHUI_KEY_ALIAS")
val releaseKeyPassword = localOrEnv("SHUHUI_KEY_PASSWORD")
val hasReleaseSigning = releaseKeystorePath.isNotEmpty() &&
    file(releaseKeystorePath).exists() &&
    releaseKeystorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

android {
    namespace = "com.shuhui.reader"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.shuhui.reader"
        minSdk = 33
        targetSdk = 36
        versionCode = 158
        versionName = "1.4.08"

        buildConfigField(
            "String",
            "SHUHUI_BUILTIN_PRIMARY_KEY",
            "\"${localOrEnv("SHUHUI_BUILTIN_PRIMARY_KEY").escapeBuildConfig()}\""
        )
        buildConfigField(
            "String",
            "SHUHUI_BUILTIN_BACKUP_KEY",
            "\"${localOrEnv("SHUHUI_BUILTIN_BACKUP_KEY").escapeBuildConfig()}\""
        )

        ndk {
            abiFilters += "arm64-v8a"
        }

        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isCrunchPngs = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        jvmToolchain(21)
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "META-INF/versions/**"
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3:1.5.0-alpha24")
    implementation("androidx.graphics:graphics-shapes:1.1.0")

    // 真我 GT7 Pro / Compose 2026.06.01 实机验证无冲突液态玻璃与连续曲率库
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.3")
    implementation("top.yukonga.miuix.kmp:miuix-squircle-android:0.9.3")

    // 网络、HTML/EPUB/FB2 解析、文件与内嵌浏览器
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.jsoup:jsoup:1.22.2")
    implementation("androidx.documentfile:documentfile:1.0.0")
    implementation("androidx.webkit:webkit:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // 端侧离线推理运行库（仅 2MB，模型按需下载，关闭开关零占用）
    implementation(files("libs/llama-android-v0.1.1.aar"))
    // Sherpa-ONNX 高品质离线听书引擎（Apache-2.0，仅 arm64-v8a，模型按需下载约 71MB）
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
}
