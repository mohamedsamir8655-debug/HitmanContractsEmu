package com.hitmanemu.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.system.Os
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.hitmanemu.R
import com.hitmanemu.core.ContainerLauncher
import com.hitmanemu.core.D3d8Driver
import com.hitmanemu.core.EngineInstaller
import com.hitmanemu.core.GraphicsProfile
import com.hitmanemu.core.ResolutionPreset
import com.hitmanemu.core.VulkanWrapper
import com.hitmanemu.input.HitmanOverlayView
import com.termux.x11.CmdEntryPoint
import com.termux.x11.LorieView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class GameActivity : AppCompatActivity() {

    private lateinit var displayContainer: FrameLayout
    private lateinit var overlayContainer: FrameLayout
    private var lorieView: LorieView? = null
    private var cmdEntry: CmdEntryPoint? = null
    private lateinit var overlayView: HitmanOverlayView
    private lateinit var setupPanel: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var progressInstall: ProgressBar
    private lateinit var btnLaunch: Button
    private lateinit var btnSelectFolder: Button

    private lateinit var installer: EngineInstaller
    private lateinit var launcher: ContainerLauncher

    private var profile = GraphicsProfile()
    private var gameDir: File = File("/sdcard/HitmanContracts")
    private var isGameRunning = false

    private val traceFile: File by lazy { File(filesDir, "boot_trace.txt") }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val resolved = resolveTreePath(uri)
            if (resolved != null && File(resolved, "HitmanContracts.exe").exists()) {
                gameDir = resolved
                getSharedPreferences("emu_prefs", MODE_PRIVATE).edit()
                    .putString("game_dir", gameDir.absolutePath).apply()
                tvStatus.text = "تم العثور على اللعبة: ${gameDir.absolutePath}"
            } else {
                tvStatus.text = "المجلد لا يحتوي على HitmanContracts.exe!"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashCatcher()
        super.onCreate(savedInstanceState)
        enableImmersiveFullscreen()
        setContentView(R.layout.activity_game)

        displayContainer = findViewById(R.id.displayContainer)
        overlayContainer = findViewById(R.id.overlayContainer)
        setupPanel = findViewById(R.id.setupPanel)
        tvStatus = findViewById(R.id.tvStatus)
        progressInstall = findViewById(R.id.progressInstall)
        btnLaunch = findViewById(R.id.btnLaunchGame)
        btnSelectFolder = findViewById(R.id.btnSelectGameFolder)

        overlayView = HitmanOverlayView(this, null)
        overlayContainer.addView(overlayView)
        overlayContainer.visibility = View.GONE

        installer = EngineInstaller(this)
        launcher = ContainerLauncher(this)

        showLastCrashOrNativeAbortIfPresent()

        loadPreferences()
        requestStorageIfNeeded()

        btnSelectFolder.setOnClickListener { folderPicker.launch(null) }
        btnLaunch.setOnClickListener { startFullPipeline() }
        findViewById<ImageButton>(R.id.btnQuickSettings).setOnClickListener { showSettingsDialog() }

        updateReadyStatus()
    }

    private fun traceStep(step: String) {
        runCatching { traceFile.appendText("$step\n") }
    }

    private fun installCrashCatcher() {
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val trace = Log.getStackTraceString(throwable)
            getSharedPreferences("emu_prefs", MODE_PRIVATE)
                .edit()
                .putString("last_crash", trace)
                .commit()
            prevHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun showLastCrashOrNativeAbortIfPresent() {
        val prefs = getSharedPreferences("emu_prefs", MODE_PRIVATE)
        val javaCrash = prefs.getString("last_crash", null)
        if (javaCrash != null) prefs.edit().remove("last_crash").apply()

        val incompleteNativeTrace = if (traceFile.exists()) {
            val content = traceFile.readText()
            traceFile.delete()
            if (!content.contains("STEP_7_RUNNING")) content else null
        } else null

        if (javaCrash == null && incompleteNativeTrace == null) return

        val logcatSnippet = runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "brief", "-t", "500"))
            val allLines = proc.inputStream.bufferedReader().readLines()

            val crashStart = allLines.indexOfLast {
                it.contains("Fatal signal") || it.contains("Abort message")
            }
            val debugBlock = if (crashStart != -1) {
                allLines.subList(maxOf(0, crashStart - 4), minOf(allLines.size, crashStart + 35))
            } else {
                emptyList()
            }

            val xlorieLines = allLines.filter { line ->
                line.contains("Xlorie", true) || line.contains("Lorie", true) ||
                    line.contains("xkb", true) || line.contains("CmdEntryPoint", true) ||
                    line.contains("HitmanNative", true) || line.contains("JNI", true)
            }.takeLast(15)

            val parts = mutableListOf<String>()
            if (xlorieLines.isNotEmpty()) {
                parts.add("--- XServer / Lorie ---")
                parts.addAll(xlorieLines)
            }
            if (debugBlock.isNotEmpty()) {
                parts.add("--- Native Crash (#00+) ---")
                parts.addAll(debugBlock)
            } else {
                parts.addAll(
                    allLines.filter {
                        it.contains("E/") || it.contains("F/") || it.contains("DEBUG")
                    }.takeLast(30)
                )
            }
            parts.joinToString("\n")
        }.getOrDefault("")

        val report = buildString {
            if (incompleteNativeTrace != null) {
                appendLine("=== آخر خطوة قبل الإغلاق ===")
                appendLine(incompleteNativeTrace.trim())
                appendLine()
            }
            if (javaCrash != null) {
                appendLine("=== خطأ Kotlin/Java ===")
                appendLine(javaCrash.take(1000))
                appendLine()
            }
            if (logcatSnippet.isNotEmpty()) {
                appendLine("=== سجل النظام (Logcat) ===")
                appendLine(logcatSnippet)
            }
        }

        AlertDialog.Builder(this)
            .setTitle("تقرير سبب الإغلاق")
            .setMessage(report)
            .setPositiveButton("نسخ التقرير") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("CrashReport", report))
                Toast.makeText(this, "تم نسخ التقرير", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun autoDetectGameDirectory(): File? {
        val candidates = listOf(
            "/sdcard/HitmanContracts",
            "/sdcard/Games/HitmanContracts",
            "/sdcard/Download/HitmanContracts",
            "/sdcard/Download/Hitman Contracts",
            "/sdcard/Hitman - Contracts"
        )
        return candidates.map { File(it) }.firstOrNull { File(it, "HitmanContracts.exe").exists() }
    }

    private fun updateReadyStatus() {
        val exeExists = File(gameDir, "HitmanContracts.exe").exists()
        tvStatus.text = if (exeExists) {
            "اللعبة جاهزة في: ${gameDir.absolutePath} (${profile.resolution.label})"
        } else {
            "يرجى تحديد مجلد اللعبة الذي يحتوي على HitmanContracts.exe"
        }
    }

    private fun startFullPipeline() {
        if (!File(gameDir, "HitmanContracts.exe").exists()) {
            tvStatus.text = "ملف HitmanContracts.exe غير موجود في ${gameDir.absolutePath}"
            return
        }

        btnLaunch.isEnabled = false
        btnSelectFolder.isEnabled = false
        progressInstall.visibility = View.VISIBLE
        traceFile.delete()
        traceStep("STEP_1_INSTALL_START")

        lifecycleScope.launch {
            try {
                installer.installIfNeeded { msg, pct ->
                    runOnUiThread {
                        tvStatus.text = msg
                        progressInstall.progress = pct
                    }
                }
                traceStep("STEP_2_ENGINE_READY")

                // البحث عن مجلد xkb الحقيقي داخل rootfs
                val xkbDir = withContext(Dispatchers.IO) {
                    installer.rootfsDir.walkTopDown()
                        .firstOrNull { it.isDirectory && it.name == "xkb" && File(it, "rules").exists() }
                        ?.absolutePath ?: File(installer.rootfsDir, "usr/share/X11/xkb").absolutePath
                }

                // تجهيز مجلد TMPDIR وصلاحياته قبل تشغيل XServer
                withContext(Dispatchers.IO) {
                    runCatching {
                        installer.tmpDir.mkdirs()
                        installer.tmpDir.setReadable(true, false)
                        installer.tmpDir.setWritable(true, false)
                        installer.tmpDir.setExecutable(true, false)
                        File(installer.tmpDir, ".X0-lock").delete()
                        File(installer.tmpDir, ".X11-unix/X0").delete()
                    }
                }

                runCatching {
                    Os.setenv("TMPDIR", installer.tmpDir.absolutePath, true)
                    Os.setenv("XKB_CONFIG_ROOT", xkbDir, true)
                    Os.setenv("TERMUX_X11_DEBUG", "1", true)
                }

                traceStep("STEP_3_LOAD_CMD_ENTRYPOINT (xkb=$xkbDir)")
                if (cmdEntry == null) {
                    val server = CmdEntryPoint()
                    cmdEntry = server
                    traceStep("STEP_4_START_XSERVER_THREAD")
                    Thread {
                        runCatching {
                            server.start(arrayOf(":0", "-ac", "-nolock"))
                        }.onFailure { err ->
                            traceStep("XSERVER_THREAD_EXCEPTION: ${Log.getStackTraceString(err)}")
                        }
                    }.apply {
                        name = "XlorieServerThread"
                        isDaemon = true
                        start()
                    }
                    delay(600)
                }

                if (isFinishing || isDestroyed) return@launch

                traceStep("STEP_5_INIT_LORIE_VIEW")
                if (lorieView == null) {
                    val view = LorieView(this@GameActivity).apply {
                        onSurfaceReady = { surface -> cmdEntry?.windowChanged(surface) }
                    }
                    displayContainer.addView(view)
                    lorieView = view
                    overlayView.inputSink = view
                }

                lorieView?.setTargetResolution(profile.resolution.width, profile.resolution.height)
                overlayView.resText = "${profile.resolution.width}x${profile.resolution.height}"
                overlayView.controlsVisible = profile.showTouchControls

                traceStep("STEP_6_CONNECT_AND_LAUNCH_GAME")
                val connected = withContext(Dispatchers.IO) {
                    var ok = false
                    for (attempt in 0 until 20) {
                        val pfd = cmdEntry?.getXConnection()
                        if (pfd != null) {
                            withContext(Dispatchers.Main) {
                                lorieView?.connectToFd(pfd.detachFd())
                            }
                            ok = true
                            break
                        }
                        delay(150)
                    }
                    if (ok) {
                        launcher.launchHitman(gameDir, profile, installer)
                    }
                    ok
                }

                if (!connected) {
                    traceStep("STEP_6_XSERVER_TIMEOUT")
                    tvStatus.text = "تعذر الاتصال بخادم العرض XServer"
                    btnLaunch.isEnabled = true
                    btnSelectFolder.isEnabled = true
                    progressInstall.visibility = View.GONE
                    return@launch
                }

                traceStep("STEP_7_RUNNING")
                setupPanel.visibility = View.GONE
                overlayContainer.visibility = View.VISIBLE
                isGameRunning = true
                startTelemetryLoop()
            } catch (e: Throwable) {
                traceStep("STEP_EXCEPTION: ${Log.getStackTraceString(e)}")
                tvStatus.text = "خطأ أثناء التهيئة: ${e.message}"
                btnLaunch.isEnabled = true
                btnSelectFolder.isEnabled = true
                progressInstall.visibility = View.GONE
            }
        }
    }

    private fun startTelemetryLoop() {
        val fpsRegex = Regex("FPS:\\s*(\\d+)")
        lifecycleScope.launch(Dispatchers.IO) {
            while (isActive && isGameRunning) {
                val chunk = launcher.nativeReadLogChunk()
                if (chunk.isNotEmpty()) {
                    val match = fpsRegex.findAll(chunk).lastOrNull()
                    if (match != null) {
                        val fps = match.groupValues[1]
                        withContext(Dispatchers.Main) {
                            overlayView.fpsText = "FPS: $fps"
                            overlayView.invalidate()
                        }
                    }
                }
                delay(250)
            }
        }
    }

    private fun showSettingsDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_settings, null)
        val spRes = dialogView.findViewById<Spinner>(R.id.spResolution)
        val spFps = dialogView.findViewById<Spinner>(R.id.spFpsCap)
        val spD3d = dialogView.findViewById<Spinner>(R.id.spD3dDriver)
        val spWrap = dialogView.findViewById<Spinner>(R.id.spWrapper)
        val cbShadows = dialogView.findViewById<CheckBox>(R.id.cbShadows)
        val cbControls = dialogView.findViewById<CheckBox>(R.id.cbShowControls)

        val resOptions = ResolutionPreset.entries
        val fpsOptions = listOf(30, 45, 60)
        val d3dOptions = D3d8Driver.entries
        val wrapOptions = VulkanWrapper.entries

        spRes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resOptions.map { it.label })
        spFps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, fpsOptions.map { "$it FPS" })
        spD3d.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, d3dOptions.map { it.label })
        spWrap.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, wrapOptions.map { it.label })

        spRes.setSelection(resOptions.indexOf(profile.resolution))
        spFps.setSelection(fpsOptions.indexOf(profile.fpsCap).coerceAtLeast(0))
        spD3d.setSelection(d3dOptions.indexOf(profile.d3d8Driver))
        spWrap.setSelection(wrapOptions.indexOf(profile.wrapper))
        cbShadows.isChecked = profile.shadowDetail > 0
        cbControls.isChecked = profile.showTouchControls

        AlertDialog.Builder(this)
            .setTitle("إعدادات محرك Hitman (Helio G99)")
            .setView(dialogView)
            .setPositiveButton("حفظ وتطبيق") { _, _ ->
                profile = GraphicsProfile(
                    resolution = resOptions[spRes.selectedItemPosition],
                    fpsCap = fpsOptions[spFps.selectedItemPosition],
                    d3d8Driver = d3dOptions[spD3d.selectedItemPosition],
                    wrapper = wrapOptions[spWrap.selectedItemPosition],
                    shadowDetail = if (cbShadows.isChecked) 1 else 0,
                    showTouchControls = cbControls.isChecked
                )
                savePreferences()
                overlayView.controlsVisible = profile.showTouchControls
                overlayView.resText = "${profile.resolution.width}x${profile.resolution.height}"

                if (isGameRunning) {
                    launcher.nativeKillAll()
                    isGameRunning = false
                    startFullPipeline()
                } else {
                    updateReadyStatus()
                }
            }
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("إيقاف اللعبة") { _, _ ->
                launcher.nativeKillAll()
                isGameRunning = false
                overlayContainer.visibility = View.GONE
                setupPanel.visibility = View.VISIBLE
                btnLaunch.isEnabled = true
                btnSelectFolder.isEnabled = true
                progressInstall.visibility = View.GONE
            }
            .show()
    }

    private fun savePreferences() {
        getSharedPreferences("emu_prefs", MODE_PRIVATE).edit()
            .putInt("res_ord", profile.resolution.ordinal)
            .putInt("fps_cap", profile.fpsCap)
            .putInt("d3d_ord", profile.d3d8Driver.ordinal)
            .putInt("wrap_ord", profile.wrapper.ordinal)
            .putInt("shadows", profile.shadowDetail)
            .putBoolean("touch_ui", profile.showTouchControls)
            .apply()
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences("emu_prefs", MODE_PRIVATE)
        val savedPath = prefs.getString("game_dir", null)
        if (savedPath != null && File(savedPath, "HitmanContracts.exe").exists()) {
            gameDir = File(savedPath)
        } else {
            autoDetectGameDirectory()?.let { detected ->
                gameDir = detected
                prefs.edit().putString("game_dir", detected.absolutePath).apply()
            }
        }

        profile = GraphicsProfile(
            resolution = ResolutionPreset.entries[prefs.getInt("res_ord", ResolutionPreset.BALANCED_544P.ordinal)],
            fpsCap = prefs.getInt("fps_cap", 45),
            d3d8Driver = D3d8Driver.entries[prefs.getInt("d3d_ord", D3d8Driver.D8VK.ordinal)],
            wrapper = VulkanWrapper.entries[prefs.getInt("wrap_ord", VulkanWrapper.LEEGAO.ordinal)],
            shadowDetail = prefs.getInt("shadows", 1),
            showTouchControls = prefs.getBoolean("touch_ui", true)
        )
    }

    private fun requestStorageIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse(        }

                traceStep("STEP_5_INIT_LORIE_VIEW")
                if (lorieView == null) {
                    val view = LorieView(this@GameActivity).apply {
                        onSurfaceReady = { surface -> cmdEntry?.windowChanged(surface) }
                    }
                    displayContainer.addView(view)
                    lorieView = view
                    overlayView.inputSink = view
                }

                lorieView?.setTargetResolution(profile.resolution.width, profile.resolution.height)
                overlayView.resText = "${profile.resolution.width}x${profile.resolution.height}"
                overlayView.controlsVisible = profile.showTouchControls

                traceStep("STEP_6_CONNECT_AND_LAUNCH_GAME")
                withContext(Dispatchers.IO) {
                    for (attempt in 0 until 12) {
                        val pfd = cmdEntry?.getXConnection()
                        if (pfd != null) {
                            withContext(Dispatchers.Main) {
                                lorieView?.connectToFd(pfd.detachFd())
                            }
                            break
                        }
                        delay(150)
                    }
                    launcher.launchHitman(gameDir, profile, installer)
                }

                traceStep("STEP_7_RUNNING")
                setupPanel.visibility = View.GONE
                overlayContainer.visibility = View.VISIBLE
                isGameRunning = true
                startTelemetryLoop()
            } catch (e: Throwable) {
                traceStep("STEP_EXCEPTION: ${Log.getStackTraceString(e)}")
                tvStatus.text = "خطأ أثناء التهيئة: ${e.message}"
                btnLaunch.isEnabled = true
                btnSelectFolder.isEnabled = true
                progressInstall.visibility = View.GONE
            }
        }
    }

    private fun startTelemetryLoop() {
        val fpsRegex = Regex("FPS:\\s*(\\d+)")
        lifecycleScope.launch(Dispatchers.IO) {
            while (isActive && isGameRunning) {
                val chunk = launcher.nativeReadLogChunk()
                if (chunk.isNotEmpty()) {
                    val match = fpsRegex.findAll(chunk).lastOrNull()
                    if (match != null) {
                        val fps = match.groupValues[1]
                        withContext(Dispatchers.Main) {
                            overlayView.fpsText = "FPS: $fps"
                            overlayView.invalidate()
                        }
                    }
                }
                delay(250)
            }
        }
    }

    private fun showSettingsDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_settings, null)
        val spRes = dialogView.findViewById<Spinner>(R.id.spResolution)
        val spFps = dialogView.findViewById<Spinner>(R.id.spFpsCap)
        val spD3d = dialogView.findViewById<Spinner>(R.id.spD3dDriver)
        val spWrap = dialogView.findViewById<Spinner>(R.id.spWrapper)
        val cbShadows = dialogView.findViewById<CheckBox>(R.id.cbShadows)
        val cbControls = dialogView.findViewById<CheckBox>(R.id.cbShowControls)

        val resOptions = ResolutionPreset.entries
        val fpsOptions = listOf(30, 45, 60)
        val d3dOptions = D3d8Driver.entries
        val wrapOptions = VulkanWrapper.entries

        spRes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resOptions.map { it.label })
        spFps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, fpsOptions.map { "$it FPS" })
        spD3d.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, d3dOptions.map { it.label })
        spWrap.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, wrapOptions.map { it.label })

        spRes.setSelection(resOptions.indexOf(profile.resolution))
        spFps.setSelection(fpsOptions.indexOf(profile.fpsCap).coerceAtLeast(0))
        spD3d.setSelection(d3dOptions.indexOf(profile.d3d8Driver))
        spWrap.setSelection(wrapOptions.indexOf(profile.wrapper))
        cbShadows.isChecked = profile.shadowDetail > 0
        cbControls.isChecked = profile.showTouchControls

        AlertDialog.Builder(this)
            .setTitle("إعدادات محرك Hitman (Helio G99)")
            .setView(dialogView)
            .setPositiveButton("حفظ وتطبيق") { _, _ ->
                profile = GraphicsProfile(
                    resolution = resOptions[spRes.selectedItemPosition],
                    fpsCap = fpsOptions[spFps.selectedItemPosition],
                    d3d8Driver = d3dOptions[spD3d.selectedItemPosition],
                    wrapper = wrapOptions[spWrap.selectedItemPosition],
                    shadowDetail = if (cbShadows.isChecked) 1 else 0,
                    showTouchControls = cbControls.isChecked
                )
                savePreferences()
                overlayView.controlsVisible = profile.showTouchControls
                overlayView.resText = "${profile.resolution.width}x${profile.resolution.height}"

                if (isGameRunning) {
                    launcher.nativeKillAll()
                    isGameRunning = false
                    startFullPipeline()
                } else {
                    updateReadyStatus()
                }
            }
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("إيقاف اللعبة") { _, _ ->
                launcher.nativeKillAll()
                isGameRunning = false
                overlayContainer.visibility = View.GONE
                setupPanel.visibility = View.VISIBLE
                btnLaunch.isEnabled = true
                btnSelectFolder.isEnabled = true
                progressInstall.visibility = View.GONE
            }
            .show()
    }

    private fun savePreferences() {
        getSharedPreferences("emu_prefs", MODE_PRIVATE).edit()
            .putInt("res_ord", profile.resolution.ordinal)
            .putInt("fps_cap", profile.fpsCap)
            .putInt("d3d_ord", profile.d3d8Driver.ordinal)
            .putInt("wrap_ord", profile.wrapper.ordinal)
            .putInt("shadows", profile.shadowDetail)
            .putBoolean("touch_ui", profile.showTouchControls)
            .apply()
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences("emu_prefs", MODE_PRIVATE)
        val savedPath = prefs.getString("game_dir", null)
        if (savedPath != null && File(savedPath, "HitmanContracts.exe").exists()) {
            gameDir = File(savedPath)
        } else {
            autoDetectGameDirectory()?.let { detected ->
                gameDir = detected
                prefs.edit().putString("game_dir", detected.absolutePath).apply()
            }
        }

        profile = GraphicsProfile(
            resolution = ResolutionPreset.entries[prefs.getInt("res_ord", ResolutionPreset.BALANCED_544P.ordinal)],
            fpsCap = prefs.getInt("fps_cap", 45),
            d3d8Driver = D3d8Driver.entries[prefs.getInt("d3d_ord", D3d8Driver.D8VK.ordinal)],
            wrapper = VulkanWrapper.entries[prefs.getInt("wrap_ord", VulkanWrapper.LEEGAO.ordinal)],
            shadowDetail = prefs.getInt("shadows", 1),
            showTouchControls = prefs.getBoolean("touch_ui", true)
        )
    }

    private fun requestStorageIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(intent) }
        }
    }

    private fun resolveTreePath(uri: Uri): File? {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val split = docId.split(":")
        return if (split.size >= 2 && split[0].equals("primary", true)) {
            File(Environment.getExternalStorageDirectory(), split[1])
        } else null
    }

    private fun enableImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onDestroy() {
        isGameRunning = false
        launcher.nativeKillAll()
        super.onDestroy()
    }
}
