package com.hitmanemu.core

import android.content.Context
import android.system.Os
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class EngineInstaller(private val context: Context) {

    companion object {
        const val RELEASE_BASE_URL =
            "https://github.com/mohamedsamir8655-debug/Vip-drivers/releases/download/MUhamad.samir"
        const val LOCAL_DRIVERS_DIR = "/sdcard/HitmanDrivers"
    }

    val rootfsDir = File(context.filesDir, "rootfs")
    val prefixDir = File(context.filesDir, "wineprefix")
    val tmpDir    = File(context.filesDir, "tmp")
    private val dlCacheDir = File(context.filesDir, "dl_resume")

    private val markerFile = File(rootfsDir, ".hitman_engine_ready_v1")

    fun isInstalled(): Boolean = markerFile.exists()

    suspend fun installIfNeeded(onProgress: (String, Int) -> Unit) = withContext(Dispatchers.IO) {
        if (isInstalled()) {
            onProgress("المحرك جاهز", 100)
            return@withContext
        }

        rootfsDir.mkdirs()
        prefixDir.mkdirs()
        tmpDir.mkdirs()
        dlCacheDir.mkdirs()
        File(tmpDir, ".X11-unix").mkdirs()

        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
        val system32 = File(prefixDir, "drive_c/windows/system32")

        val packages = listOf(
            "imagefs.txz" to rootfsDir,
            "proton-9.0-arm64ec.txz" to File(rootfsDir, "opt/proton"),
            "proton-9.0-arm64ec_container_pattern.tzst" to prefixDir,
            "fexcore-2605.tzst" to File(rootfsDir, "opt/fexcore"),
            "extra_libs.tzst" to File(rootfsDir, "usr/lib"),
            "wrapper-leegao.tzst" to File(rootfsDir, "usr/lib/wrap_leegao"),
            "wrapper-gamenative.tzst" to File(rootfsDir, "usr/lib/wrap_gamenative"),
            "leegao_bcn.tzst" to File(rootfsDir, "usr/lib/vulkan-layers"),
            "d8vk-1.0.tzst" to File(rootfsDir, "opt/d8vk"),
            "dxvk-1.11.1-sarek.tzst" to File(rootfsDir, "opt/dxvk_sarek"),
            "direct3d.tzst" to syswow64,
            "ddraw.tzst" to syswow64,
            "directsound.tzst" to syswow64,
            "vcrun2010.tzst" to syswow64
        )

        val totalSteps = packages.size + 1
        packages.forEachIndexed { index, (fileName, destDir) ->
            val basePct = (index * 100) / totalSteps
            val stepSpan = 100 / totalSteps
            destDir.mkdirs()

            val bundledAsset = runCatching { context.assets.open("engine/$fileName") }.getOrNull()
            val localFile = File(LOCAL_DRIVERS_DIR, fileName)

            when {
                bundledAsset != null -> {
                    onProgress("فك حزمة $fileName...", basePct)
                    bundledAsset.use { extractTarStream(fileName, it, destDir) }
                }
                localFile.exists() && localFile.length() > 0 -> {
                    onProgress("تثبيت محلي $fileName...", basePct)
                    FileInputStream(localFile).use { extractTarStream(fileName, it, destDir) }
                }
                else -> {
                    val downloaded = File(dlCacheDir, fileName)
                    downloadWithResume(fileName, downloaded) { dlPct ->
                        onProgress("تحميل $fileName ($dlPct%)", basePct + (dlPct * stepSpan) / 200)
                    }
                    onProgress("تثبيت $fileName...", basePct + stepSpan / 2)
                    FileInputStream(downloaded).use { extractTarStream(fileName, it, destDir) }
                    downloaded.delete()
                }
            }
        }

        onProgress("تهيئة تعريفات GPU...", 96)
        val gpuTarget = File(rootfsDir, "usr/share/gpu_cards.json").apply { parentFile?.mkdirs() }
        val bundledJson = runCatching { context.assets.open("engine/gpu_cards.json") }.getOrNull()
        val localJson = File(LOCAL_DRIVERS_DIR, "gpu_cards.json")
        when {
            bundledJson != null -> bundledJson.use { input -> FileOutputStream(gpuTarget).use { input.copyTo(it) } }
            localJson.exists() -> localJson.copyTo(gpuTarget, overwrite = true)
            else -> downloadWithResume("gpu_cards.json", gpuTarget) {}
        }

        val pulseConf = File(rootfsDir, "etc/pulse/hitman.pa")
        pulseConf.parentFile?.mkdirs()
        pulseConf.writeText(
            """
            load-module module-native-protocol-unix auth-anonymous=1 socket=${tmpDir.absolutePath}/pulse.sock
            load-module module-aaudio-sink
            load-module module-null-sink sink_name=null_sink
            set-default-sink aaudio_sink
            """.trimIndent()
        )

        system32.mkdirs()
        dlCacheDir.deleteRecursively()
        markerFile.writeText("ready")
        onProgress("اكتمل إعداد المحرك", 100)
    }

    fun applyGraphicsStack(profile: GraphicsProfile) {
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        val srcDir = when (profile.d3d8Driver) {
            D3d8Driver.D8VK -> File(rootfsDir, "opt/d8vk")
            D3d8Driver.DXVK_SAREK -> File(rootfsDir, "opt/dxvk_sarek")
        }

        srcDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("dll", true) }
            .forEach { dll -> dll.copyTo(File(syswow64, dll.name), overwrite = true) }
    }

    private fun downloadWithResume(fileName: String, outFile: File, onPercent: (Int) -> Unit) {
        if (outFile.exists() && outFile.length() > 0) return

        val partFile = File(outFile.parentFile, "$fileName.part")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        val url = URL("$RELEASE_BASE_URL/$fileName")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 25000
            readTimeout = 60000
            setRequestProperty("User-Agent", "HitmanEmu-Android/1.0")
            if (existingBytes > 0) {
                setRequestProperty("Range", "bytes=$existingBytes-")
            }
        }

        val code = conn.responseCode
        val appendMode = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0)
        if (code !in 200..299 && code != HttpURLConnection.HTTP_PARTIAL) {
            throw IllegalStateException("تعذر تحميل $fileName (HTTP $code)")
        }

        val remaining = conn.contentLengthLong.coerceAtLeast(1L)
        val total = if (appendMode) existingBytes + remaining else remaining

        conn.inputStream.use { input ->
            FileOutputStream(partFile, appendMode).use { out ->
                val buf = ByteArray(32768)
                var copied = if (appendMode) existingBytes else 0L
                var lastReported = -1
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    copied += read
                    val pct = ((copied * 100) / total).toInt().coerceIn(0, 100)
                    if (pct != lastReported) {
                        lastReported = pct
                        onPercent(pct)
                    }
                }
            }
        }
        partFile.renameTo(outFile)
    }

    private fun extractTarStream(fileName: String, rawStream: java.io.InputStream, destDir: File) {
        val buffered = BufferedInputStream(rawStream, 65536)
        val decompressed = when {
            fileName.endsWith(".tzst") -> ZstdInputStream(buffered)
            fileName.endsWith(".txz")  -> XZInputStream(buffered)
            else -> buffered
        }

        TarArchiveInputStream(decompressed).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val clean = entry.name.removePrefix("./")
                if (clean.isNotEmpty() && !clean.contains("..")) {
                    val target = File(destDir, clean)
                    when {
                        entry.isDirectory -> target.mkdirs()
                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            if (target.exists()) target.delete()
                            runCatching { Os.symlink(entry.linkName, target.absolutePath) }
                        }
                        else -> {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out -> tar.copyTo(out, 32768) }
                            val isExec = (entry.mode and 0b001_000_000) != 0 ||
                                clean.endsWith(".so") || clean.contains("/bin/")
                            if (isExec) target.setExecutable(true, false)
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }
    }
}
