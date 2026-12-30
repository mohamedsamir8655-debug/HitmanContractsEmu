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

                lorieView.setTargetResolution(profile.resolution.width, profile.resolution.height)
                overlayView.resText = "${profile.resolution.width}x${profile.resolution.height}"
                overlayView.controlsVisible = profile.showTouchControls

                withContext(Dispatchers.IO) {
                    launcher.startDisplayServer()
                    delay(650)
                    launcher.launchHitman(gameDir, profile, installer)
                }

                setupPanel.visibility = View.GONE
                isGameRunning = true
                startTelemetryLoop()
            } catch (e: Exception) {
                tvStatus.text = "خطأ أثناء التهيئة: ${e.message}"
                btnLaunch.isEnabled = true
                btnSelectFolder.isEnabled = true
                progressInstall.visibility = View.GONE
            }
        }
    }
