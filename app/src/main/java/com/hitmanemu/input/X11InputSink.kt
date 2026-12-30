package com.hitmanemu.input

interface X11InputSink {
    fun sendKey(androidKeyCode: Int, pressed: Boolean)
    fun sendMouseMove(dx: Int, dy: Int)
    fun sendMouseButton(button: Int, pressed: Boolean) // 1 = Left Click, 3 = Right Click
}
