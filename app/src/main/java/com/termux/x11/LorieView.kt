package com.termux.x11

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.Keep
import com.hitmanemu.input.X11InputSink

class LorieView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback, X11InputSink {

    companion object {
        init {
            System.loadLibrary("Xlorie")
        }
    }

    object CriticalNativeProbe {
        @JvmStatic
        external fun probe(ptr: Long): Boolean

        @JvmStatic
        external fun connected(ptr: Long): Boolean

        @JvmStatic
        external fun requestConnection(ptr: Long): Boolean
    }

    private external fun nativeInit(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun setViewport(handle: Long, x: Int, y: Int, w: Int, h: Int, sw: Int, sh: Int, flags: Int)
    private external fun setRendererZoom(handle: Long, zoom: Int)
    private external fun setZoomAnchor(handle: Long, a: Float, b: Float, c: Float, d: Float)
    private external fun clearZoomAnchor(handle: Long)
    private external fun setFollowCursorPan(handle: Long, follow: Boolean)
    private external fun getCursorPosition(handle: Long): Long
    private external fun sendSync(handle: Long, sync: Int)
    private external fun setFiltering(handle: Long, mode: Int)
    private external fun connect(handle: Long, fd: Int)
    private external fun connected(handle: Long): Boolean
    private external fun startLogcat(handle: Long, fd: Int)
    private external fun setClipboardSyncEnabled(handle: Long, enabled: Boolean, own: Boolean)
    private external fun sendClipboardAnnounce(handle: Long)
    private external fun sendClipboardEvent(handle: Long, data: ByteArray?)
    private external fun sendWindowChange(handle: Long, width: Int, height: Int, dpi: Int, name: String?)
    private external fun sendMouseEvent(handle: Long, x: Float, y: Float, whichButton: Int, buttonDown: Boolean, relative: Boolean)
    private external fun sendTouchEvent(handle: Long, action: Int, id: Int, x: Int, y: Int)
    private external fun sendStylusEvent(handle: Long, x: Float, y: Float, p: Int, tx: Int, ty: Int, o: Int, b: Int, e: Boolean, m: Boolean)
    private external fun requestStylusEnabled(handle: Long, enabled: Boolean)
    private external fun sendLockKeysState(handle: Long, state: Int)
    private external fun sendKeyEvent(handle: Long, scanCode: Int, keyCode: Int, keyDown: Boolean): Boolean
    private external fun sendTextEvent(handle: Long, text: ByteArray?)
    private external fun requestConnection(handle: Long): Boolean
    private external fun getLastInputTimestamp(): Long
    private external fun markUserActivity()
    private external fun getCursorState(handle: Long, out: IntArray?): Boolean
    private external fun getServerUid(handle: Long): Int

    private var nativeHandle: Long = 0L
    private var targetWidth = 960
    private var targetHeight = 544

    var onSurfaceReady: ((Surface?) -> Unit)? = null

    @Keep
    fun clientConnectedStateChanged(): Unit {}

    @Keep
    fun serverHeartbeat(uptimeMillis: Long): Unit {}

    @Keep
    fun resetIme(): Unit {}

    @Keep
    fun setRendererViewport(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        a: Float,
        b: Float,
        c: Float,
        d: Float
    ): Unit {}

    init {
        setBackgroundColor(Color.BLACK)
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        nativeHandle = nativeInit()
    }

    fun connectToFd(fd: Int) {
        if (nativeHandle != 0L && fd >= 0) {
            connect(nativeHandle, fd)
        }
    }

    fun setTargetResolution(w: Int, h: Int) {
        targetWidth = w
        targetHeight = h
        holder.setFixedSize(w, h)
        if (nativeHandle != 0L) {
            sendWindowChange(nativeHandle, w, h, 160, "Hitman: Contracts")
        }
        if (holder.surface.isValid) {
            onSurfaceReady?.invoke(holder.surface)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        holder.setFixedSize(targetWidth, targetHeight)
        onSurfaceReady?.invoke(holder.surface)
        if (nativeHandle != 0L) {
            sendWindowChange(nativeHandle, targetWidth, targetHeight, 160, "Hitman: Contracts")
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        onSurfaceReady?.invoke(holder.surface)
        if (nativeHandle != 0L) {
            setViewport(nativeHandle, 0, 0, width, height, targetWidth, targetHeight, 0)
            sendWindowChange(nativeHandle, targetWidth, targetHeight, 160, "Hitman: Contracts")
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        onSurfaceReady?.invoke(null)
    }

    override fun onDetachedFromWindow() {
        if (nativeHandle != 0L) {
            nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
        super.onDetachedFromWindow()
    }

    override fun sendKey(androidKeyCode: Int, pressed: Boolean) {
        if (nativeHandle != 0L) {
            sendKeyEvent(nativeHandle, 0, androidKeyCode, pressed)
        }
    }

    override fun sendMouseMove(dx: Int, dy: Int) {
        if (nativeHandle != 0L) {
            sendMouseEvent(nativeHandle, dx.toFloat(), dy.toFloat(), 0, false, true)
        }
    }

    override fun sendMouseButton(button: Int, pressed: Boolean) {
        if (nativeHandle != 0L) {
            sendMouseEvent(nativeHandle, 0f, 0f, button, pressed, true)
        }
    }
}
