import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
}

// Optional release signing: create keystore.properties (never commit it). See README.
val keystore = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.rdxcam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rdxcam"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
        // Phones only; leaves out emulator libraries and shrinks the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures { viewBinding = true }
    androidResources { noCompress += "tflite" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val camera = "1.7.0"
    implementation("androidx.camera:camera-core:$camera")
    implementation("androidx.camera:camera-camera2:$camera")
    implementation("androidx.camera:camera-lifecycle:$camera")
    implementation("androidx.camera:camera-view:$camera")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.29")

    testImplementation("junit:junit:4.13.2")
}

// Fetches the Apache-2.0 segmentation model once, at build time. The app itself has no internet.
val downloadModel by tasks.registering {
    val target = layout.projectDirectory.file("src/main/assets/selfie_multiclass_256x256.tflite").asFile
    val url = "https://huggingface.co/litert-community/MediaPipe-ImageSegmenter-Selfie-Multiclass" +
        "/resolve/main/selfie_multiclass_256x256.tflite"
    outputs.file(target)
    onlyIf { !target.exists() || target.length() != 16_371_837L }
    doLast {
        target.parentFile.mkdirs()
        URI(url).toURL().openStream().use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        check(target.length() == 16_371_837L) { "Model download incomplete or changed: $url" }
    }
}
tasks.named("preBuild") { dependsOn(downloadModel) }
