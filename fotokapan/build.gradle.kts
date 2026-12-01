plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.aldanmaz.fotokapan"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aldanmaz.fotokapan"
        minSdk = 29
        targetSdk = 36
        // Eski sürümün üzerine güncelleme için applicationId sabit kalmalı,
        // versionCode her yeni sürümde artmalı.
        versionCode = 2
        versionName = "1.1"
    }

    // Sabit imza: GitHub Actions her derlemede rastgele debug anahtarı üretir ve
    // bu, "eski sürümün üzerine yükleme"yi imza uyuşmazlığı ile engeller.
    // Bu yüzden her derleme aynı anahtarla imzalanır.
    signingConfigs {
        create("shared") {
            storeFile = rootProject.file("shared.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.01")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")

    // CameraX + servis yaşam döngüsü
    val cameraxVersion = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-video:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Google Drive yüklemesi için yetkilendirme (Google Identity Services)
    implementation("com.google.android.gms:play-services-auth:21.3.0")
}
