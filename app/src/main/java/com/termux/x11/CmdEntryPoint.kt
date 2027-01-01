package com.termux.x11

import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Surface
import androidx.annotation.Keep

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

    @Keep
    private fun sendBroadcast() {
        // This app connects to its X server directly and has no external broadcast receiver.
    }

    @Keep
    private fun sendBroadcastDelayed() {
        // This app connects to its X server directly and has no external broadcast receiver.
    }

    @Keep
    private fun setDocumentTag(tag: String?) {
        // Document tags are only used by Termux:X11's external broadcast integration.
    }
}
