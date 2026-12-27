plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The offline baseline must still build with no research assets or ML dependencies.
// A partially copied deployment must never silently produce a mixed APK.
val modelPack = listOf("scam_nlp.onnx", "tokenizer.json", "qr_yolo.tflite")
    .map { file("src/main/assets/$it") }
val completePack = modelPack.all { it.isFile && it.length() > 0L }
check(completePack || modelPack.none { it.exists() }) { "Incomplete Android ML asset pack" }
val fieldModels = listOf("url_host.onnx", "qr_yolo.tflite").map { file("src/debug/assets/$it") }
val fieldPack = fieldModels.all { it.isFile && it.length() > 0 }
check(fieldPack || fieldModels.none { it.exists() }) { "Incomplete field pack" }
val hybridRuntime = fieldPack || completePack || providers.gradleProperty("uth.hybridRuntime").orNull == "true"
// Editorial images are not distributed with the public source snapshot.
val newsArt = listOf("bca_scenarios.jpg", "bca_masthead.webp")
    .map { file("src/main/res/drawable-nodpi/$it") }
val bundledNews = newsArt.all { it.isFile }
check(bundledNews || newsArt.none { it.exists() }) { "Incomplete editorial image pair" }
android {
    namespace = "com.uth.smsguard"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.uth.smsguard.zaloprotect.field"
        testInstrumentationRunner = "qa.uth.DeviceCheck"
        minSdk = 26
        targetSdk = 36
        versionCode = 19
        versionName = "1.9.0"
        buildConfigField("boolean", "BUNDLED_NEWS", bundledNews.toString())
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "FIELD_PACK", fieldPack.toString())
        }
        getByName("release") {
            buildConfigField("boolean", "FIELD_PACK", "false")
            isDebuggable = false
            isJniDebuggable = false
        }
    }
    buildFeatures { buildConfig = true }
    if (!bundledNews) sourceSets.getByName("main").res.srcDir("src/publicNews/res")
    androidResources { noCompress += listOf("onnx", "tflite", "json") }
    sourceSets.getByName("main").java.srcDir(
        if (hybridRuntime) "src/hybrid/java" else "src/baseline/java"
    )
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
// Keep the field build on its own version. Official updates must use the owner's key.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { output ->
            output.versionCode.set(providers.gradleProperty("uth.releaseCode").map { it.toInt() }.orElse(19))
            output.versionName.set(providers.gradleProperty("uth.releaseName").orElse("1.9.0"))
        }
    }
}
kotlin { jvmToolchain(17) }
// Test-only input: never add this directory to Android asset source sets.
val testAssets = providers.gradleProperty("uth.testAssets")
tasks.withType<Test>().configureEach {
    if (testAssets.isPresent) {
        val assetsDirectory = rootProject.file(testAssets.get())
        inputs.dir(assetsDirectory)
        systemProperty("uth.assets", assetsDirectory.absolutePath)
    }
}
dependencies {
    implementation("androidx.work:work-runtime:2.12.0")
    if (hybridRuntime) {
        implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
        implementation("com.google.ai.edge.litert:litert:1.4.1")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    }
    implementation(files("libs/zxing-core-3.5.3.jar"))
    implementation(files("libs/tesseract4android-4.9.0.aar"))
    testImplementation("junit:junit:4.13.2")
}
