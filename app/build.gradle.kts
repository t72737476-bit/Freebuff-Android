import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.rofscit.freebuff"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "app.rofscit.freebuff"
        minSdk = 26
        // targetSdk 28 disengaja: eksekusi binary proot dari nativeLibraryDir
        // terbukti di target ini; aplikasi sideload, bukan Play Store.
        targetSdk = 28
        versionCode = 2
        versionName = "0.2.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    lint {
        // targetSdk 28 disengaja (sideload, eksekusi proot); bukan Play Store.
        disable += "ExpiredTargetSdkVersion"
    }
    packaging {
        jniLibs {
            // Native lib harus diekstrak ke nativeLibraryDir agar bisa dieksekusi (proot+loader).
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core-engine"))
    implementation(project(":core-files"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
}

// Binary di repo disimpan sebagai *.b64 di bundled-binaries/ (jalur push hanya UTF-8).
// Task ini men-decode-nya kembali sebelum build bila file aslinya belum ada.
val decodeBundledBinaries by tasks.registering {
    doLast {
        val bundledDir = File(rootDir, "bundled-binaries")
        if (bundledDir.isDirectory) bundledDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".b64") }
            .forEach { b64 ->
                val target = File(rootDir, b64.relativeTo(bundledDir).path.removeSuffix(".b64"))
                if (!target.exists() || target.lastModified() < b64.lastModified()) {
                    target.parentFile.mkdirs()
                    target.writeBytes(Base64.getMimeDecoder().decode(b64.readText()))
                }
            }
    }
}
tasks.named("preBuild") { dependsOn(decodeBundledBinaries) }
// Pastikan binary hasil decode ada sebelum resource/jniLibs di-merge.
tasks.matching {
    it.name.startsWith("merge") && (it.name.contains("Resources") ||
        it.name.contains("JniLibs") || it.name.contains("NativeLibs"))
}.configureEach { dependsOn(decodeBundledBinaries) }
