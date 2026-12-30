package com.hitmanemu.core

enum class ResolutionPreset(val label: String, val width: Int, val height: Int) {
    PERF_360P("640x360 (أقصى أداء)", 640, 360),
    PERF_450P("800x450 (سلس 60FPS)", 800, 450),
    BALANCED_544P("960x544 (متوازن G99)", 960, 544),
    QUALITY_720P("1280x720 (HD جودة)", 1280, 720)
}

enum class D3d8Driver(val label: String) {
    D8VK("D8VK 1.0 (سريع لـ Hitman)"),
    DXVK_SAREK("DXVK 1.11.1 Sarek (مخصص Mali)")
}

enum class VulkanWrapper(val label: String, val archiveName: String) {
    LEEGAO("Wrapper Leegao + BCn (موصى به)", "wrapper-leegao.tzst"),
    GAMENATIVE("Wrapper GameNative", "wrapper-gamenative.tzst")
}

data class GraphicsProfile(
    val resolution: ResolutionPreset = ResolutionPreset.BALANCED_544P,
    val fpsCap: Int = 45,
    val d3d8Driver: D3d8Driver = D3d8Driver.D8VK,
    val wrapper: VulkanWrapper = VulkanWrapper.LEEGAO,
    val shadowDetail: Int = 1,
    val showTouchControls: Boolean = true
)
