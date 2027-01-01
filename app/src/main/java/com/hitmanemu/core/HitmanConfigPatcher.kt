package com.hitmanemu.core

import java.io.File

object HitmanConfigPatcher {

    fun prepareGameAndWine(gameDir: File, prefixDir: File, profile: GraphicsProfile) {
        // 1. إنشاء مجلد الحفظ لمنع تعطل الحفظ داخل المراحل
        File(gameDir, "Save").mkdirs()

        // 2. توليد HitmanContracts.ini مضبوط على Helio G99 / Mali-G57
        val iniFile = File(gameDir, "HitmanContracts.ini")
        iniFile.writeText(
            """
            DefaultScene=AllLevels\Logos.gms
            SoundDll SoundEngine.dll
            ScriptDll sdl_engine.dll
            scriptifdll scriptinterfaces.dll
            DrawDll RenderD3D.dll
            SoundRender Direct Sound (SW)
            Resolution ${profile.resolution.width}x${profile.resolution.height}
            ColorDepth 32
            Antialias 0
            StartUpperPos 0,0
            InvertMouse 0
            SpeechVolume 95
            MusicVolume 80
            SoundEffectsVolume 95
            AutoDumpName dump0000.jpg
            TextureResolution 0
            NumSoundBuffers 32
            UseEAX 0
            DrawDistance 1.000000
            Subtitles 1
            WeatherEffects 1
            DisablePolyLimit
            DisableBump 0
            GammaValue 1.000000
            LevelOfDetail 2
            ShadowDetail ${profile.shadowDetail}
            VibrationMode 0
            PostFilterLOD 0
            WeatherMultiplier 0.800000
            DisableTrilinearFiltering 1
            Anisotropy 1
            Window 0
            ForceWindowed 1
            NoLogo 0
            """.trimIndent()
        )

        // 3. حقن مفاتيح Wine Registry الأساسية لضبط الدقة والصوت واستقرار الماوس
        val userReg = File(prefixDir, "user.reg")
        if (userReg.exists()) {
            val content = userReg.readText()
            if (!content.contains("HitmanContractsMouseFix")) {
                userReg.appendText(
                    """
                    
                    [Software\\Wine\\DirectInput]
                    "MouseWarpOverride"="force"
                    "HitmanContractsMouseFix"="1"

                    [Software\\Wine\\DirectSound]
                    "DefaultBitsPerSample"="16"
                    "DefaultSampleRate"="44100"
                    "HardwareAcceleration"="Emulation"
                    """.trimIndent()
                )
            }
        }
    }
}
