package com.termux.x11

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.hitmanemu.input.X11InputSink

class LorieView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback, X11InputSink {

    companion object {
        init {
            System.loadLibrary("Xlorie")
        }

        @JvmStatic
        external fun connect(fd: Int)

        @JvmStatic
        external fun requestConnection()
    }

    init {
        setBackgroundColor(Color.BLACK)
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    external fun windowChanged(surface: Surface?, width: Int, height: Int, dpi: Int)
    external fun sendMouseEvent(x: Float, y: Float, whichButton: Int, buttonDown: Boolean, relative: Boolean)
    external fun sendTouchEvent(action: Int, id: Int, x: Int, y: Int)
    external fun sendKeyEvent(scanCode: Int, keyCode: Int, keyDown: Boolean): Boolean
    external fun sendTextEvent(text: ByteArray?)

    private var targetWidth = 960
    private var targetHeight = 544

    fun setTargetResolution(w: Int, h: Int) {
        targetWidth = w
        targetHeight = h
        holder.setFixedSize(w, h)
        if (holder.surface.isValid) {
            windowChanged(holder.surface, w, h, 160)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        holder.setFixedSize(targetWidth, targetHeight)
        windowChanged(holder.surface, targetWidth, targetHeight, 160)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        windowChanged(holder.surface, targetWidth, targetHeight, 160)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        windowChanged(null, 0, 0, 0)
    }

    override fun sendKey(androidKeyCode: Int, pressed: Boolean) {
        sendKeyEvent(0, androidKeyCode, pressed)
    }

    override fun sendMouseMove(dx: Int, dy: Int) {
        sendMouseEvent(dx.toFloat(), dy.toFloat(), 0, false, true)
    }

    override fun sendMouseButton(button: Int, pressed: Boolean) {
        sendMouseEvent(0f, 0f, button, pressed, true)
    }
}
