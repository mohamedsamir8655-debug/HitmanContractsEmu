package com.termux.x11

import android.os.Binder
import android.os.Parcel

class LorieBinder : Binder() {
    companion object {
        init {
            System.loadLibrary("Xlorie")
        }
    }

    external fun transactNative(code: Int, data: Parcel, reply: Parcel?): Boolean
}
