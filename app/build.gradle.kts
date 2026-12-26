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
        versionCode = 5
        versionName = "1.4.0"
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

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")

    testImplementation("junit:junit:4.13.2")
}

// Fetches the models once, at build time. The app itself has no internet access.
val downloadModels by tasks.registering {
    val assets = layout.projectDirectory.dir("src/main/assets").asFile
    // file name, URL, exact size
    val models = listOf(
        Triple(
            "selfie_multiclass_256x256.tflite", // Apache-2.0
            "https://huggingface.co/litert-community/MediaPipe-ImageSegmenter-Selfie-Multiclass" +
                "/resolve/main/selfie_multiclass_256x256.tflite",
            16_371_837L
        ),
        Triple(
            "realesr-general-x4v3.onnx", // BSD-3-Clause, Real-ESRGAN by Xintao Wang
            "https://huggingface.co/gagni/real-esrgan-general-x4v3-onnx" +
                "/resolve/main/realesr-general-x4v3.onnx",
            4_876_654L
        )
    )
    outputs.files(models.map { File(assets, it.first) })
    doLast {
        assets.mkdirs()
        models.forEach { (name, url, size) ->
            val target = File(assets, name)
            if (target.length() != size) {
                URI(url).toURL().openStream().use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
            check(target.length() == size) { "Model download incomplete or changed: $url" }
        }
    }
}
tasks.named("preBuild") { dependsOn(downloadModels) }
