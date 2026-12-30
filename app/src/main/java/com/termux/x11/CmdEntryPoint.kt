package com.termux.x11

import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Surface

class CmdEntryPoint {
    companion object {
        init {
            System.loadLibrary("Xlorie")
        }

        @JvmStatic
        fun main(args: Array<String>) {
            Looper.prepareMainLooper()
            CmdEntryPoint().start(args)
            Looper.loop()
        }
    }

    external fun start(args: Array<String>): Boolean
    external fun getXConnection(): ParcelFileDescriptor?
    external fun windowChanged(surface: Surface?)
    external fun cursorWindowChanged(surface: Surface?)
    external fun getLogcatOutput(): ParcelFileDescriptor?
    external fun reportFatalError(error: String?)
    external fun connected(): Boolean
}
