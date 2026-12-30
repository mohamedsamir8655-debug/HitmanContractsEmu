package com.hitmanemu.ui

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
        setupPanel = findViewById(R.id.setupPanel)
        tvStatus = findViewById(R.id.tvStatus)
        progressInstall = findViewById(R.id.progressInstall)
        btnLaunch = findViewById(R.id.btnLaunchGame)
        btnSelectFolder = findViewById(R.id.btnSelectGameFolder)

        val overlayContainer = findViewById<FrameLayout>(R.id.overlayContainer)
        overlayView = HitmanOverlayView(this, null)
        overlayContainer.addView(overlayView)

        showLastCrashIfPresent()

        installer = EngineInstaller(this)
        launcher = ContainerLauncher(this)

        loadPreferences()
        requestStorageIfNeeded()

        btnSelectFolder.setOnClickListener { folderPicker.launch(null) }
        btnLaunch.setOnClickListener { startFullPipeline() }
        findViewById<ImageButton>(R.id.btnQuickSettings).setOnClickListener { showSettingsDialog() }

        updateReadyStatus()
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

    private fun showLastCrashIfPresent() {
        val prefs = getSharedPreferences("emu_prefs", MODE_PRIVATE)
        val lastCrash = prefs.getString("last_crash", null) ?: return
        prefs.edit().remove("last_crash").apply()
        AlertDialog.Builder(this)
            .setTitle("تقرير الخطأ السابق")
            .setMessage(lastCrash.take(1800))
            .setPositiveButton("إغلاق", null)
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

        lifecycleScope.launch {
            try {
                installer.installIfNeeded { msg, pct ->
                    runOnUiThread {
                        tvStatus.text = msg
                        progressInstall.progress = pct
                    }
                }

                // 1. تهيئة بيئة وتشغيل خادم X11 (CmdEntryPoint) داخل التطبيق
                runCatching {
                    Os.setenv("TMPDIR", installer.tmpDir.absolutePath, true)
                    Os.setenv("XKB_CONFIG_ROOT", installer.tmpDir.absolutePath, true)
                }

                if (cmdEntry == null) {
                    val server = CmdEntryPoint()
                    cmdEntry = server
                    Thread {
                        server.start(arrayOf(":0", "-ac", "-nolock"))
                    }.apply {
                        name = "XlorieServerThread"
                        isDaemon = true
                        start()
                    }
                    delay(500)
                }

                // 2. إنشاء LorieView وربطه بـ Surface وبمقبس الاتصال getXConnection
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

                // ربط LorieView مع خادم X11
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

                setupPanel.visibility = View.GONE
                isGameRunning = true
                startTelemetryLoop()
            } catch (e: Throwable) {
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
