import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val bundleAssetsOffline = false
val releaseDownloadBase = "https://github.com/mohamedsamir8655-debug/Vip-drivers/releases/download/MUhamad.samir"

android {
    namespace = "com.hitmanemu"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hitmanemu.contracts"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0-G99"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-O3", "-Wall")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    signingConfigs {
        getByName("debug") {
            val ks = file("debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += listOf("txz", "tzst", "json", "so")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("com.github.luben:zstd-jni:1.5.6-6@aar")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}

val requiredNativeLibs = listOf(
    "libmain_hook.so",
    "libhook_impl.so",
    "libfile_redirect_hook.so",
    "libpatchelf.so",
    "libpulse.so",
    "libpulseaudio.so",
    "libpulsecommon-13.0.so",
    "libpulsecore-13.0.so",
    "libsndfile.so",
    "libltdl.so"
)

val officialTermuxX11Url =
    "https://github.com/termux/termux-x11/releases/download/v1.03.06/termux-x11-default-release.apk"

val requiredEnginePackages = listOf(
    "imagefs.txz",
    "proton-9.0-arm64ec.txz",
    "proton-9.0-arm64ec_container_pattern.tzst",
    "fexcore-2605.tzst",
    "d8vk-1.0.tzst",
    "dxvk-1.11.1-sarek.tzst",
    "wrapper-leegao.tzst",
    "wrapper-gamenative.tzst",
    "leegao_bcn.tzst",
    "extra_libs.tzst",
    "gpu_cards.json",
    "direct3d.tzst",
    "directsound.tzst",
    "ddraw.tzst",
    "vcrun2010.tzst"
)

fun downloadReleaseFile(fileName: String, destDir: File) {
    val outFile = File(destDir, fileName)
    if (outFile.exists() && outFile.length() > 0) return

    val fileUrl = "$releaseDownloadBase/$fileName"
    println("Fetching from Vip-drivers: $fileUrl")

    val conn = (URL(fileUrl).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 20000
        readTimeout = 60000
        setRequestProperty("User-Agent", "HitmanEmu-GradleFetcher/1.0")
    }

    if (conn.responseCode !in 200..299) {
        throw GradleException("فشل تحميل $fileName (HTTP ${conn.responseCode}).")
    }

    conn.inputStream.use { input ->
        outFile.outputStream().use { output -> input.copyTo(output, 65536) }
    }
}

fun syncOfficialLorieLibrary(jniDir: File) {
    val output = File(jniDir, "libXlorie.so")
    if (output.exists() && output.length() > 0) return

    val apkFile = File(rootProject.layout.buildDirectory.get().asFile, "termux-x11-v1.03.06.apk")
    apkFile.parentFile?.mkdirs()

    if (!apkFile.exists() || apkFile.length() == 0L) {
        println("Fetching official Termux:X11: $officialTermuxX11Url")
        val conn = (URL(officialTermuxX11Url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("User-Agent", "HitmanEmu-GradleFetcher/1.0")
        }
        if (conn.responseCode !in 200..299) {
            throw GradleException("فشل تحميل Termux:X11 الرسمي (HTTP ${conn.responseCode}).")
        }
        conn.inputStream.use { input ->
            apkFile.outputStream().use { outputStream ->
                input.copyTo(outputStream, 65536)
            }
        }
    }

    ZipInputStream(apkFile.inputStream().buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.name == "lib/arm64-v8a/libXlorie.so") {
                output.outputStream().use { outputStream ->
                    zip.copyTo(outputStream, 65536)
                }
                if (output.length() == 0L) {
                    throw GradleException("مكتبة libXlorie.so الرسمية فارغة.")
                }
                return
            }
        }
    }
    throw GradleException("لم توجد lib/arm64-v8a/libXlorie.so داخل Termux:X11 v1.03.06.")
}

tasks.register("syncVipDriversRelease") {
    doLast {
        val jniDir = file("src/main/jniLibs/arm64-v8a").apply { mkdirs() }
        requiredNativeLibs.forEach { downloadReleaseFile(it, jniDir) }
        syncOfficialLorieLibrary(jniDir)

        if (bundleAssetsOffline) {
            val assetsDir = file("src/main/assets/engine").apply { mkdirs() }
            requiredEnginePackages.forEach { downloadReleaseFile(it, assetsDir) }
        }
    }
}

tasks.named("preBuild") {
    dependsOn("syncVipDriversRelease")
}
