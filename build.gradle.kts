plugins {
    id("com.android.application") version "9.3.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

val pluginVersion: String =
    Regex(""""version"\s*:\s*"([^"]+)"""").find(rootProject.file("manifest.json").readText())?.groupValues?.get(1)
        ?: error("manifest.json has no version")

val pluginVersionCode: Int =
    pluginVersion.split(".", "-", "+").take(3).map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        .let { (it.getOrElse(0) { 0 } * 10000) + (it.getOrElse(1) { 0 } * 100) + it.getOrElse(2) { 0 } }

android {
    namespace = "com.forge.github"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.forge.github.plugin"
        minSdk = 26
        targetSdk = 37
        versionCode = pluginVersionCode
        versionName = pluginVersion
    }

    buildFeatures { compose = true }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            proguardFiles(file("proguard-rules.pro"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    compileOnly(files("libs/sdk.jar"))

    compileOnly(platform("androidx.compose:compose-bom:2025.12.00"))
    compileOnly("androidx.compose.ui:ui")
    compileOnly("androidx.compose.ui:ui-graphics")
    compileOnly("androidx.compose.foundation:foundation")
    compileOnly("androidx.compose.material3:material3")
    compileOnly("androidx.compose.material:material-icons-core:1.7.8")
    compileOnly("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    compileOnly("androidx.core:core-ktx:1.17.0")

    compileOnly("androidx.appcompat:appcompat:1.7.1")
    compileOnly("androidx.activity:activity:1.12.0")
    compileOnly("androidx.activity:activity-compose:1.12.0")
    compileOnly("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    compileOnly("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")

    compileOnly("com.mikepenz:multiplatform-markdown-renderer:0.45.0")
    compileOnly("com.mikepenz:multiplatform-markdown-renderer-m3:0.45.0")
    compileOnly("io.coil-kt:coil-compose:2.7.0")
    compileOnly("io.coil-kt:coil-svg:2.7.0")
    compileOnly("com.squareup.okhttp3:okhttp:5.3.2")
    compileOnly("org.eclipse.jgit:org.eclipse.jgit:6.2.0.202206071550-r")
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
