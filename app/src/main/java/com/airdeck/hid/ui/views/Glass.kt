package com.airdeck.hid.ui.views

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

// Cache the surface and rim shaders until the view changes size.
internal fun glassSurface(w: Int, h: Int, fill: Paint, rim: Paint) {
    if (w <= 0 || h <= 0) return
    val x = w * 0.36f
    val y = h.toFloat()
    fill.shader = LinearGradient(0f, 0f, x, y,
        intArrayOf(0x88262626.toInt(), 0xAB111111.toInt(), 0xC00C0C0C.toInt(), 0xB01B1B1B.toInt()),
        floatArrayOf(0f, .36f, .72f, 1f), Shader.TileMode.CLAMP)
    rim.shader = LinearGradient(0f, 0f, x, y,
        intArrayOf(0x70FFFFFF, 0x23FFFFFF, 0x12FFFFFF, 0x48FFFFFF),
        null, Shader.TileMode.CLAMP)
}
