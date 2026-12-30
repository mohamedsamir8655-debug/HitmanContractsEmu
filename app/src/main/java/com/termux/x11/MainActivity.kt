package com.termux.x11

import androidx.appcompat.app.AppCompatActivity

open class MainActivity : AppCompatActivity() {
    companion object {
        init {
            System.loadLibrary("Xlorie")
        }
    }

    external fun nativeSetLaunchWindowingModeFreeform(options: Any?)
}
