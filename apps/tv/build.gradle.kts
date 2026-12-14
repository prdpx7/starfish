plugins { id("com.android.application"); kotlin("android"); kotlin("plugin.compose"); kotlin("plugin.serialization") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
android {
    namespace = "dev.starfish.tv"
    sourceSets.getByName("androidTest") {
        java.srcDir(rootProject.file("tests/android-fixtures"))
        assets.srcDir(rootProject.file("tests/android-fixtures/assets"))
    }
    compileSdk = 36
    defaultConfig { applicationId = "dev.starfish.tv"; minSdk = 26; targetSdk = 35; versionCode = 3; versionName = "0.1.2"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    testOptions { unitTests.isIncludeAndroidResources = true }
    testBuildType = providers.gradleProperty("testBuildType").getOrElse("debug")
    buildFeatures { compose = true; buildConfig = true }
    // The app is in English; library strings in some 80 other languages would only fill the APK.
    androidResources { localeFilters += listOf("en") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // Release signing comes from the environment so no key material lives in the repository.
    // Without STARFISH_KEYSTORE the release APK is signed with the local debug key (for testing only).
    val keystore = providers.environmentVariable("STARFISH_KEYSTORE").orNull
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("STARFISH_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("STARFISH_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("STARFISH_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        getByName("release") { signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug") }
        create("profiling") {
            initWith(getByName("release"))
            isMinifyEnabled = false; isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        create("benchmark") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".benchmark"
            matchingFallbacks += listOf("debug")
        }
        release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt")) } }
    // The FFmpeg audio decoder is native code, built once per CPU type. Besides the universal APK, build one per
    // type so a TV downloads only its own (most TVs, even 64-bit ones, run armeabi-v7a apps).
    // Debug and test builds stay one APK, which the scripts and CI install by name.
    val releaseBuild = gradle.startParameter.taskNames.any { it.contains("Release") }
    splits { abi { isEnable = releaseBuild; reset(); include("armeabi-v7a", "arm64-v8a", "x86", "x86_64"); isUniversalApk = true } }
}
dependencies {
    implementation(project(":shared"))
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("io.ktor:ktor-client-okhttp:3.1.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // QR codes for links shown on the TV (pure Java encoder, no Android or camera parts).
    implementation("com.google.zxing:core:3.5.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("io.ktor:ktor-client-mock:3.1.3")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.05.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

tasks.withType<Test>().configureEach {
    System.getenv("STARFISH_TEST_JAVA")?.let { executable = it }
    maxHeapSize = "1024m"
    testLogging { events("started", "passed", "failed") }
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    systemProperty("starfish.screenshots", rootProject.layout.projectDirectory.dir("artifacts/native").asFile.absolutePath)
}
