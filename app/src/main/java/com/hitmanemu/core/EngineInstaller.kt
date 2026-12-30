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
import java.io.FileOutputStream

class EngineInstaller(private val context: Context) {

    val rootfsDir = File(context.filesDir, "rootfs")
    val prefixDir = File(context.filesDir, "wineprefix")
    val tmpDir    = File(context.filesDir, "tmp")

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
        File(tmpDir, ".X11-unix").mkdirs()

        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
        val system32 = File(prefixDir, "drive_c/windows/system32")

        val packages = listOf(
            "engine/imagefs.txz" to rootfsDir,
            "engine/proton-9.0-arm64ec.txz" to File(rootfsDir, "opt/proton"),
            "engine/proton-9.0-arm64ec_container_pattern.tzst" to prefixDir,
            "engine/fexcore-2605.tzst" to File(rootfsDir, "opt/fexcore"),
            "engine/extra_libs.tzst" to File(rootfsDir, "usr/lib"),
            "engine/wrapper-leegao.tzst" to File(rootfsDir, "usr/lib/wrap_leegao"),
            "engine/wrapper-gamenative.tzst" to File(rootfsDir, "usr/lib/wrap_gamenative"),
            "engine/leegao_bcn.tzst" to File(rootfsDir, "usr/lib/vulkan-layers"),
            "engine/d8vk-1.0.tzst" to File(rootfsDir, "opt/d8vk"),
            "engine/dxvk-1.11.1-sarek.tzst" to File(rootfsDir, "opt/dxvk_sarek"),
            "engine/direct3d.tzst" to syswow64,
            "engine/ddraw.tzst" to syswow64,
            "engine/directsound.tzst" to syswow64,
            "engine/vcrun2010.tzst" to syswow64
        )

        packages.forEachIndexed { index, (assetPath, destDir) ->
            val pct = ((index * 95) / packages.size)
            onProgress("تثبيت ${File(assetPath).name}...", pct)
            destDir.mkdirs()
            extractTarAsset(assetPath, destDir)
        }

        // نسخ ملف تعريفات gpu_cards.json
        runCatching {
            context.assets.open("engine/gpu_cards.json").use { input ->
                File(rootfsDir, "usr/share/gpu_cards.json").apply {
                    parentFile?.mkdirs()
                    FileOutputStream(this).use { input.copyTo(it) }
                }
            }
        }

        // تهيئة ملف PulseAudio للعمل بدون Shm على Android AAudio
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

        // إنشاء system32 للنسخ عند الحاجة
        system32.mkdirs()
        markerFile.writeText("ready")
        onProgress("اكتمل إعداد المحرك", 100)
    }

    fun applyGraphicsStack(profile: GraphicsProfile) {
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        val srcDir = when (profile.d3d8Driver) {
            D3d8Driver.D8VK -> File(rootfsDir, "opt/d8vk")
            D3d8Driver.DXVK_SAREK -> File(rootfsDir, "opt/dxvk_sarek")
        }

        // نسخ ملفات d3d8.dll و d3d9.dll و dxgi.dll من المحول المختار إلى syswow64
        srcDir.walkTopDown().filter { it.isFile && it.extension.equals("dll", true) }.forEach { dll ->
            dll.copyTo(File(syswow64, dll.name), overwrite = true)
        }
    }

    private fun extractTarAsset(assetPath: String, destDir: File) {
        context.assets.open(assetPath).use { raw ->
            val buffered = BufferedInputStream(raw, 65536)
            val stream = when {
                assetPath.endsWith(".tzst") -> ZstdInputStream(buffered)
                assetPath.endsWith(".txz")  -> XZInputStream(buffered)
                else -> buffered
            }

            TarArchiveInputStream(stream).use { tar ->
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
}
