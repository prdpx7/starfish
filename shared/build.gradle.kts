plugins { kotlin("multiplatform"); kotlin("plugin.serialization"); id("com.android.library") }
kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    jvm()
    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach { target ->
        target.binaries.framework {
            baseName = "StarfishCore"
            isStatic = true
            export("androidx.lifecycle:lifecycle-viewmodel:2.9.0")
        }
    }
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            api("androidx.lifecycle:lifecycle-viewmodel:2.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:atomicfu:0.27.0")
            implementation("org.kotlincrypto.hash:sha2:0.7.0")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            api("io.ktor:ktor-client-core:3.1.3")
            implementation("io.ktor:ktor-client-content-negotiation:3.1.3")
            implementation("io.ktor:ktor-serialization-kotlinx-json:3.1.3")
        }
        androidMain.dependencies {
            api("io.ktor:ktor-client-okhttp:3.1.3")
            api("io.coil-kt:coil-compose:2.7.0")
            api("androidx.media3:media3-exoplayer:1.11.1")
            api("androidx.media3:media3-exoplayer-hls:1.11.1")
            api("androidx.media3:media3-datasource-okhttp:1.11.1")
            api("androidx.media3:media3-session:1.11.1")
            // Jellyfin's FFmpeg audio decoder (GPL-3.0, the same one the official Jellyfin TV app ships): DTS,
            // DTS-HD, TrueHD and other formats the TV has no decoder for play on the TV itself, so the server
            // never converts audio.
            implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
        }
        androidInstrumentedTest.dependencies {
            implementation("androidx.test:runner:1.6.2")
            implementation("androidx.test.ext:junit:1.2.1")
            implementation("io.ktor:ktor-client-mock:3.1.3")
        }
        iosMain.dependencies { implementation("io.ktor:ktor-client-darwin:3.1.3") }
        commonTest.dependencies { implementation(kotlin("test")); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2"); implementation("io.ktor:ktor-client-mock:3.1.3") }
    }
}
android {
    namespace = "dev.starfish.core"
    testNamespace = "dev.starfish.core.test"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
