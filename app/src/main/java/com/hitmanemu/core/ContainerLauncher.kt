package com.hitmanemu.core

import android.content.Context
import java.io.File

class ContainerLauncher(private val context: Context) {

    init {
        System.loadLibrary("hitman_native")
    }

    external fun nativeStartPulseAudio(pulseBin: String, confPath: String, libDir: String, runtimeDir: String): Int
    external fun nativeStartXServer(apkPath: String, nativeLibDir: String, tmpDir: String): Int
    external fun nativeLaunchGame(execPath: String, args: Array<String>, envVars: Array<String>, workDir: String): Int
    external fun nativeReadLogChunk(): String
    external fun nativeKillAll()

    fun startDisplayServer() {
        val apkPath = context.packageCodePath
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }.absolutePath
        nativeStartXServer(apkPath, nativeLibDir, tmpDir)
    }

    fun launchHitman(gameDir: File, profile: GraphicsProfile, installer: EngineInstaller) {
        val rootfs = installer.rootfsDir
        val prefix = installer.prefixDir
        val tmp    = installer.tmpDir
        val nativeLibDir = context.applicationInfo.nativeLibraryDir

        // تجهيز ملفات D3D8 وإعدادات اللعبة
        installer.applyGraphicsStack(profile)
        HitmanConfigPatcher.prepareGameAndWine(gameDir, prefix, profile)

        // 1. تشغيل خادم الصوت PulseAudio
        val pulseBin = findExecutable(rootfs, "pulseaudio") ?: File(rootfs, "usr/bin/pulseaudio").absolutePath
        val pulseConf = File(rootfs, "etc/pulse/hitman.pa").absolutePath
        val pulseLibPath = "$nativeLibDir:${rootfs.absolutePath}/usr/lib"
        nativeStartPulseAudio(pulseBin, pulseConf, pulseLibPath, tmp.absolutePath)

        // 2. تحديد ملف Wine و Wrapper الخاص بـ Mali-G57
        val wineBin = findExecutable(File(rootfs, "opt/proton"), "wine")
            ?: File(rootfs, "opt/proton/bin/wine").absolutePath

        val wrapperDir = when (profile.wrapper) {
            VulkanWrapper.LEEGAO -> File(rootfs, "usr/lib/wrap_leegao")
            VulkanWrapper.GAMENATIVE -> File(rootfs, "usr/lib/wrap_gamenative")
        }
        val wrapperSo = wrapperDir.walkTopDown().firstOrNull { it.name.endsWith(".so") }?.absolutePath
            ?: File(wrapperDir, "libvulkan_wrapper.so").absolutePath

        val fexDllDir = File(rootfs, "opt/fexcore").absolutePath
        val layersDir = File(rootfs, "usr/lib/vulkan-layers").absolutePath

        val env = arrayOf(
            "HOME=${prefix.absolutePath}",
            "WINEPREFIX=${prefix.absolutePath}",
            "WINELOADER=$wineBin",
            "WINEESYNC=1",
            "WINEFSYNC=0",
            "DISPLAY=:0",
            "TMPDIR=${tmp.absolutePath}",
            "XDG_RUNTIME_DIR=${tmp.absolutePath}",
            "PULSE_SERVER=unix:${tmp.absolutePath}/pulse.sock",
            "LD_LIBRARY_PATH=${rootfs.absolutePath}/usr/lib:${rootfs.absolutePath}/opt/proton/lib:$fexDllDir:$nativeLibDir",

            // إعدادات ARM64EC + FEXCore-2605 لأعلى استقرار على Helio G99 (تم تعديل TSO و Multiblock لمنع الشاشة السوداء)
            "HODLL=libwow64fex.dll",
            "FEX_TSOENABLED=1",
            "FEX_MULTIBLOCK=0",
            "FEX_MAXINST=2000",

            // إعدادات Mali-G57 Vulkan Wrapper + Leegao BCn + Hooks
            "VK_ICD_FILENAMES=$wrapperSo",
            "VK_LAYER_PATH=$layersDir",
            "ENABLE_BCN_COMPUTE=1",
            "ADRENOTOOLS_HOOK_LIB_DIR=$nativeLibDir",
            "ADRENOTOOLS_GPU_CARDS_PATH=${rootfs.absolutePath}/usr/share/gpu_cards.json",

            // إعدادات D8VK / DXVK-Sarek ومحدد الفريمات وقراءة الـ FPS
            "WINEDLLOVERRIDES=d3d8=n,b;d3d9=n,b;dxgi=n,b;dsound=n,b",
            "DXVK_ASYNC=1",
            "DXVK_STATE_CACHE=1",
            "DXVK_STATE_CACHE_PATH=${tmp.absolutePath}",
            "DXVK_FRAME_RATE=${profile.fpsCap}",
            "DXVK_HUD=fps",
            "DXVK_LOG_LEVEL=info"
        )

        val exePath = File(gameDir, "HitmanContracts.exe").absolutePath
        val args = arrayOf(wineBin, exePath)

        nativeLaunchGame(wineBin, args, env, gameDir.absolutePath)
    }

    private fun findExecutable(base: File, name: String): String? =
        base.walkTopDown().firstOrNull { it.isFile && it.name == name }?.absolutePath
}
