package com.hitmanemu.input

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

private data class HitmanTouchButton(
    val label: String,
    var cx: Float,
    var cy: Float,
    val radius: Float,
    val keyCode: Int = 0,
    val mouseBtn: Int = 0,
    var pressed: Boolean = false,
    var pointerId: Int = -1
)

class HitmanOverlayView(
    context: Context,
    var inputSink: X11InputSink? = null
) : View(context) {

    var fpsText: String = "FPS: --"
    var resText: String = "960x544"
    var controlsVisible: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val buttons = mutableListOf<HitmanTouchButton>()
    private var stickPointerId = -1
    private val stickCenter = PointF()
    private val stickKnob = PointF()

    private var lookPointerId = -1
    private var lastLookX = 0f
    private var lastLookY = 0f
    private val sensitivity = 1.6f

    private var wDown = false
    private var aDown = false
    private var sDown = false
    private var dDown = false
    private var shiftDown = false

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 211, 47, 47)
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 100, 255, 100)
        textSize = 32f
        typeface = Typeface.MONOSPACE
        setShadowLayer(4f, 1f, 1f, Color.BLACK)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buttons.clear()
        buttons += HitmanTouchButton("FIRE",  w - 140f, h - 170f, 78f, mouseBtn = 1)
        buttons += HitmanTouchButton("AIM",   w - 315f, h - 135f, 64f, mouseBtn = 3)
        buttons += HitmanTouchButton("ACT",   w - 135f, h - 350f, 58f, keyCode = KeyEvent.KEYCODE_E)
        buttons += HitmanTouchButton("SNEAK", w - 295f, h - 300f, 56f, keyCode = KeyEvent.KEYCODE_CTRL_LEFT)
        buttons += HitmanTouchButton("REL",   w - 445f, h - 150f, 50f, keyCode = KeyEvent.KEYCODE_R)
        buttons += HitmanTouchButton("HOL",   w - 435f, h - 285f, 50f, keyCode = KeyEvent.KEYCODE_H)
        buttons += HitmanTouchButton("BIN",   w - 300f, h - 435f, 46f, keyCode = KeyEvent.KEYCODE_B)
        buttons += HitmanTouchButton("DROP",  w - 140f, h - 485f, 46f, keyCode = KeyEvent.KEYCODE_G)
        buttons += HitmanTouchButton("MAP",   120f, 130f, 46f, keyCode = KeyEvent.KEYCODE_M)
        buttons += HitmanTouchButton("INV",   235f, 130f, 46f, keyCode = KeyEvent.KEYCODE_I)
        buttons += HitmanTouchButton("ESC",   350f, 130f, 46f, keyCode = KeyEvent.KEYCODE_ESCAPE)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawText("$fpsText | $resText", 26f, 50f, hudPaint)

        if (!controlsVisible) return

        for (btn in buttons) {
            fillPaint.color = if (btn.pressed) Color.argb(150, 183, 28, 28) else Color.argb(85, 20, 20, 20)
            canvas.drawCircle(btn.cx, btn.cy, btn.radius, fillPaint)
            canvas.drawCircle(btn.cx, btn.cy, btn.radius, strokePaint)
            canvas.drawText(btn.label, btn.cx, btn.cy + 10f, textPaint)
        }

        if (stickPointerId != -1) {
            fillPaint.color = Color.argb(70, 255, 255, 255)
            canvas.drawCircle(stickCenter.x, stickCenter.y, 125f, strokePaint)
            canvas.drawCircle(stickKnob.x, stickKnob.y, 48f, fillPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        val x = event.getX(idx)
        val y = event.getY(idx)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val hit = if (controlsVisible) {
                    buttons.firstOrNull { hypot(x - it.cx, y - it.cy) <= it.radius * 1.15f }
                } else null

                if (hit != null) {
                    hit.pressed = true
                    hit.pointerId = pid
                    dispatchButton(hit, true)
                } else if (controlsVisible && x < width * 0.42f && stickPointerId == -1) {
                    stickPointerId = pid
                    stickCenter.set(x, y)
                    stickKnob.set(x, y)
                } else if (lookPointerId == -1) {
                    lookPointerId = pid
                    lastLookX = x
                    lastLookY = y
                }
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val movePid = event.getPointerId(i)
                    val px = event.getX(i)
                    val py = event.getY(i)
                    if (movePid == stickPointerId) {
                        updateStick(px, py)
                    } else if (movePid == lookPointerId) {
                        val dx = ((px - lastLookX) * sensitivity).toInt()
                        val dy = ((py - lastLookY) * sensitivity).toInt()
                        if (dx != 0 || dy != 0) {
                            inputSink?.sendMouseMove(dx, dy)
                            lastLookX = px
                            lastLookY = py
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                buttons.filter { it.pointerId == pid }.forEach {
                    it.pressed = false
                    it.pointerId = -1
                    dispatchButton(it, false)
                }
                if (pid == stickPointerId) {
                    stickPointerId = -1
                    releaseStickKeys()
                }
                if (pid == lookPointerId) {
                    lookPointerId = -1
                }
            }
        }
        invalidate()
        return true
    }

    private fun dispatchButton(btn: HitmanTouchButton, down: Boolean) {
        if (btn.mouseBtn != 0) {
            inputSink?.sendMouseButton(btn.mouseBtn, down)
        } else if (btn.keyCode != 0) {
            inputSink?.sendKey(btn.keyCode, down)
        }
    }

    private fun updateStick(px: Float, py: Float) {
        val dx = px - stickCenter.x
        val dy = py - stickCenter.y
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        val maxR = 125f

        if (dist > maxR) {
            stickKnob.set(stickCenter.x + dx / dist * maxR, stickCenter.y + dy / dist * maxR)
        } else {
            stickKnob.set(px, py)
        }

        val nx = dx / maxR
        val ny = dy / maxR
        setKeyState(KeyEvent.KEYCODE_W, ny < -0.22f, wDown) { wDown = it }
        setKeyState(KeyEvent.KEYCODE_S, ny > 0.22f, sDown)  { sDown = it }
        setKeyState(KeyEvent.KEYCODE_A, nx < -0.22f, aDown) { aDown = it }
        setKeyState(KeyEvent.KEYCODE_D, nx > 0.22f, dDown)  { dDown = it }
        setKeyState(KeyEvent.KEYCODE_SHIFT_LEFT, dist > maxR * 0.85f, shiftDown) { shiftDown = it }
    }

    private fun setKeyState(code: Int, desired: Boolean, current: Boolean, update: (Boolean) -> Unit) {
        if (desired != current) {
            update(desired)
            inputSink?.sendKey(code, desired)
        }
    }

    private fun releaseStickKeys() {
        setKeyState(KeyEvent.KEYCODE_W, false, wDown) { wDown = it }
        setKeyState(KeyEvent.KEYCODE_S, false, sDown) { sDown = it }
        setKeyState(KeyEvent.KEYCODE_A, false, aDown) { aDown = it }
        setKeyState(KeyEvent.KEYCODE_D, false, dDown) { dDown = it }
        setKeyState(KeyEvent.KEYCODE_SHIFT_LEFT, false, shiftDown) { shiftDown = it }
    }
}
