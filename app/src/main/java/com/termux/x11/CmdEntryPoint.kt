package com.termux.x11

import android.annotation.SuppressLint
import android.os.Looper

class CmdEntryPoint {
    companion object {
        init {
            System.loadLibrary("Xlorie")
        }

        @JvmStatic
        external fun start(args: Array<String>): Boolean

        @SuppressLint("UnsafeDynamicallyLoadedCode")
        @JvmStatic
        fun main(args: Array<String>) {
            Looper.prepareMainLooper()
            start(args)
            Looper.loop()
        }
    }
}
