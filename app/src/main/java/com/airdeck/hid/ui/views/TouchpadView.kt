package com.airdeck.hid.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.airdeck.hid.R
import com.airdeck.hid.hid.HidKeyCodes
import com.airdeck.hid.hid.PointerAccumulator
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Low-latency precision multi-touch trackpad surface.
 *
 * Gestures:
 * - 1-finger drag: Pointer movement with sensitivity + optional velocity acceleration
 * - Right-edge 1-finger drag (optional): Vertical scroll
 * - 1-finger tap: Left click
 * - Double-tap & hold: Drag lock (Left button held until finger lifts)
 * - 2-finger drag: Smooth 2D scroll (vertical + horizontal AC Pan)
 * - 2-finger tap: Right click
 * - 3-finger tap: Middle click
 * - 3-finger swipe (Left / Right / Up / Down): OS preset navigation/workspace gesture
 */
class TouchpadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class SwipeDirection {
        LEFT, RIGHT, UP, DOWN
    }

    interface TouchpadListener {
        fun onMove(dx: Int, dy: Int)
        fun onScroll(vWheel: Int, hWheel: Int)
        fun onLeftButtonChanged(pressed: Boolean)
        fun onClick(buttonMask: Int)
        fun onThreeFingerSwipe(direction: SwipeDirection)
    }

    var listener: TouchpadListener? = null
    var sensitivity: Float = 1.35f
    var accelerationEnabled: Boolean = true
    var scrollSpeed: Float = 1.2f
    var naturalScroll: Boolean = true
    var tapToClick: Boolean = true
    var edgeScrollEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    var hapticFeedbackEnabledSetting: Boolean = true
    var hintLabel: String = context.getString(R.string.pad_hint)
        set(value) {
            field = value
            invalidate()
        }

    private val accumulator = PointerAccumulator()
    private val density = resources.displayMetrics.density

    private val tapSlopPx = 12f * density
    private val swipeThresholdPx = 56f * density
    private val edgeStripWidthPx = 28f * density
    private val tapTimeoutMs = 210L
    private val dragTapWindowMs = 240L

    private enum class GestureMode {
        IDLE,
        ONE_FINGER,
        EDGE_SCROLL,
        TAP_DRAG,
        TWO_FINGER,
        THREE_FINGER,
        THREE_FINGER_SWIPED
    }

    private var mode = GestureMode.IDLE
    private var maxPointerCount = 0
    private var downTimeMs = 0L
    private var lastTapUpTimeMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    private var primaryStartX = 0f
    private var primaryStartY = 0f
    private var primaryLastX = 0f
    private var primaryLastY = 0f
    private var primaryMoved = false

    private var multiStartX = 0f
    private var multiStartY = 0f
    private var multiLastX = 0f
    private var multiLastY = 0f
    private var multiMoved = false

    private var scrollAxisLock: Int = 0 // 0 = undecided, 1 = vertical, 2 = horizontal
    private var scrollTravelX = 0f
    private var scrollTravelY = 0f

    // Visual state
    private data class TouchPoint(val x: Float, val y: Float)
    private val activeVisualPoints = mutableListOf<TouchPoint>()
    private var hudText: String? = null
    private var hudExpiresAtMs = 0L

    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.trackpad_surface)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_subtle)
        style = Paint.Style.STROKE
        strokeWidth = 0.65f * density
    }
    private val dragBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x20FFFFFF
        style = Paint.Style.FILL
    }
    private val edgeTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x14A3A3A3
        style = Paint.Style.FILL
    }
    private val edgeDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2EA3A3A3
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val touchRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88A3A3A3.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val touchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x20A3A3A3
        style = Paint.Style.FILL
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }
    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC252525.toInt()
        style = Paint.Style.FILL
    }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        textSize = 12.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val cornerRadius = 16f * density
    private val boundsRect = RectF()
    private val hudRect = RectF()

    init {
        isClickable = true
        isFocusable = false
    }

    fun resetTouchState() {
        if (mode == GestureMode.TAP_DRAG) {
            listener?.onLeftButtonChanged(false)
        }
        mode = GestureMode.IDLE
        maxPointerCount = 0
        scrollAxisLock = 0
        accumulator.reset()
        activeVisualPoints.clear()
        invalidate()
    }

    private val scrollClip = android.graphics.Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glassSurface(w, h, surfacePaint, borderPaint)
        boundsRect.set(density, density, w - density, h - density)
        scrollClip.rewind()
        scrollClip.addRoundRect(boundsRect, cornerRadius, cornerRadius, android.graphics.Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = 1f * density
        canvas.drawRoundRect(boundsRect, cornerRadius, cornerRadius, surfacePaint)

        // Subtle micro-dot matrix
        val step = 26f * density
        val startX = step * 0.8f
        val startY = step * 0.8f
        val maxX = if (edgeScrollEnabled) w - edgeStripWidthPx - 6f * density else w - 8f * density
        var y = startY
        while (y < h - 8f * density) {
            var x = startX
            while (x < maxX) {
                canvas.drawCircle(x, y, 0.75f * density, dotPaint)
                x += step
            }
            y += step
        }

        // Right-edge scroll strip
        if (edgeScrollEnabled && w > edgeStripWidthPx * 3f) {
            val stripLeft = w - edgeStripWidthPx
            canvas.save()
            canvas.clipPath(scrollClip)
            canvas.drawRect(stripLeft, pad, w - pad, h - pad, edgeTrackPaint)
            canvas.drawLine(stripLeft, 12f * density, stripLeft, h - 12f * density, edgeDividerPaint)

            // Subtle scroll tick marks
            val centerX = stripLeft + edgeStripWidthPx * 0.5f
            val tickStep = 14f * density
            var ty = 24f * density
            while (ty < h - 24f * density) {
                canvas.drawLine(centerX - 4f * density, ty, centerX + 4f * density, ty, edgeDividerPaint)
                ty += tickStep
            }
            canvas.restore()
        }

        // Border highlight when dragging
        canvas.drawRoundRect(
            boundsRect,
            cornerRadius,
            cornerRadius,
            if (mode == GestureMode.TAP_DRAG) dragBorderPaint else borderPaint
        )

        // Resting hint label at bottom
        if (activeVisualPoints.isEmpty()) {
            canvas.drawText(hintLabel, w * 0.5f, h - 12f * density, hintPaint)
        }

        // Active touch rings
        val ringRadius = 22f * density
        for (pt in activeVisualPoints) {
            canvas.drawCircle(pt.x, pt.y, ringRadius, touchFillPaint)
            canvas.drawCircle(pt.x, pt.y, ringRadius, touchRingPaint)
        }

        // Transient gesture HUD pill
        val now = SystemClock.uptimeMillis()
        val label = hudText
        if (label != null && now < hudExpiresAtMs) {
            val textWidth = hudTextPaint.measureText(label)
            val pillW = textWidth + 28f * density
            val pillH = 28f * density
            val cx = w * 0.5f
            val top = 12f * density
            hudRect.set(cx - pillW * 0.5f, top, cx + pillW * 0.5f, top + pillH)
            canvas.drawRoundRect(hudRect, pillH * 0.5f, pillH * 0.5f, hudBgPaint)
            val textY = top + pillH * 0.5f - (hudTextPaint.descent() + hudTextPaint.ascent()) * 0.5f
            canvas.drawText(label, cx, textY, hudTextPaint)
            postInvalidateOnAnimation()
        } else if (hudText != null && now >= hudExpiresAtMs) {
            hudText = null
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        updateVisualPoints(event)

        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                accumulator.reset()
                downTimeMs = now
                maxPointerCount = 1
                primaryStartX = event.x
                primaryStartY = event.y
                primaryLastX = event.x
                primaryLastY = event.y
                primaryMoved = false
                scrollAxisLock = 0
                scrollTravelX = 0f
                scrollTravelY = 0f

                val inDoubleTapDragWindow = tapToClick &&
                    (now - lastTapUpTimeMs) <= dragTapWindowMs &&
                    hypot(event.x - lastTapX, event.y - lastTapY) < 42f * density

                mode = when {
                    inDoubleTapDragWindow -> {
                        listener?.onLeftButtonChanged(true)
                        triggerHaptic()
                        showHud(context.getString(R.string.dragging))
                        GestureMode.TAP_DRAG
                    }
                    edgeScrollEnabled && event.x >= (width - edgeStripWidthPx) -> {
                        GestureMode.EDGE_SCROLL
                    }
                    else -> GestureMode.ONE_FINGER
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val count = event.pointerCount
                if (count > maxPointerCount) {
                    maxPointerCount = count
                }
                if (mode == GestureMode.TAP_DRAG) {
                    listener?.onLeftButtonChanged(false)
                }
                accumulator.reset()
                scrollAxisLock = 0
                scrollTravelX = 0f
                scrollTravelY = 0f

                val (cx, cy) = pointerCentroid(event)
                multiStartX = cx
                multiStartY = cy
                multiLastX = cx
                multiLastY = cy
                multiMoved = false

                mode = when {
                    count == 2 -> GestureMode.TWO_FINGER
                    count >= 3 -> GestureMode.THREE_FINGER
                    else -> mode
                }
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    GestureMode.ONE_FINGER, GestureMode.TAP_DRAG -> {
                        val dx = event.x - primaryLastX
                        val dy = event.y - primaryLastY
                        primaryLastX = event.x
                        primaryLastY = event.y

                        if (!primaryMoved && hypot(event.x - primaryStartX, event.y - primaryStartY) > tapSlopPx) {
                            primaryMoved = true
                        }
                        dispatchMove(dx, dy)
                    }

                    GestureMode.EDGE_SCROLL -> {
                        val dy = event.y - primaryLastY
                        primaryLastX = event.x
                        primaryLastY = event.y
                        if (!primaryMoved && abs(event.y - primaryStartY) > tapSlopPx) {
                            primaryMoved = true
                        }
                        val delta = accumulator.accumulateScroll(
                            rawDx = 0f,
                            rawDy = dy,
                            scrollSpeed = scrollSpeed,
                            naturalScroll = naturalScroll,
                            pixelsPerNotch = 22f * density
                        )
                        if (delta != null && delta.y != 0) {
                            listener?.onScroll(delta.y, 0)
                        }
                    }

                    GestureMode.TWO_FINGER -> {
                        if (event.pointerCount >= 2) {
                            val (cx, cy) = pointerCentroid(event)
                            val dx = cx - multiLastX
                            val dy = cy - multiLastY
                            multiLastX = cx
                            multiLastY = cy

                            if (!multiMoved && hypot(cx - multiStartX, cy - multiStartY) > tapSlopPx) {
                                multiMoved = true
                            }

                            // Light axis-assist so vertical scrolling doesn't jitter sideways
                            scrollTravelX += abs(dx)
                            scrollTravelY += abs(dy)
                            if (scrollAxisLock == 0 && (scrollTravelX > 18f * density || scrollTravelY > 18f * density)) {
                                scrollAxisLock = when {
                                    scrollTravelY > scrollTravelX * 1.6f -> 1
                                    scrollTravelX > scrollTravelY * 1.6f -> 2
                                    else -> 3 // free 2D pan
                                }
                            }
                            val effectiveDx = if (scrollAxisLock == 1) 0f else dx
                            val effectiveDy = if (scrollAxisLock == 2) 0f else dy

                            val delta = accumulator.accumulateScroll(
                                rawDx = effectiveDx,
                                rawDy = effectiveDy,
                                scrollSpeed = scrollSpeed,
                                naturalScroll = naturalScroll,
                                pixelsPerNotch = 24f * density
                            )
                            if (delta != null) {
                                listener?.onScroll(delta.y, delta.x)
                            }
                        }
                    }

                    GestureMode.THREE_FINGER -> {
                        if (event.pointerCount >= 3) {
                            val (cx, cy) = pointerCentroid(event)
                            val totalDx = cx - multiStartX
                            val totalDy = cy - multiStartY
                            if (hypot(totalDx, totalDy) >= swipeThresholdPx) {
                                val dir = if (abs(totalDx) >= abs(totalDy)) {
                                    if (totalDx > 0f) SwipeDirection.RIGHT else SwipeDirection.LEFT
                                } else {
                                    if (totalDy > 0f) SwipeDirection.DOWN else SwipeDirection.UP
                                }
                                mode = GestureMode.THREE_FINGER_SWIPED
                                multiMoved = true
                                triggerHaptic()
                                showHud(
                                    when (dir) {
                                        SwipeDirection.LEFT -> context.getString(R.string.swipe_left)
                                        SwipeDirection.RIGHT -> context.getString(R.string.swipe_right)
                                        SwipeDirection.UP -> context.getString(R.string.swipe_up)
                                        SwipeDirection.DOWN -> context.getString(R.string.swipe_down)
                                    }
                                )
                                listener?.onThreeFingerSwipe(dir)
                            }
                        }
                    }

                    else -> Unit
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // If user transitions from 2 fingers back to 1, don't accidentally move cursor until lift
                if (event.pointerCount - 1 == 1 && mode == GestureMode.TWO_FINGER) {
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    primaryLastX = event.getX(remainingIdx)
                    primaryLastY = event.getY(remainingIdx)
                }
            }

            MotionEvent.ACTION_UP -> {
                val duration = now - downTimeMs
                when (mode) {
                    GestureMode.TAP_DRAG -> {
                        listener?.onLeftButtonChanged(false)
                        showHud(context.getString(R.string.drag_end))
                    }
                    GestureMode.ONE_FINGER, GestureMode.EDGE_SCROLL -> {
                        if (tapToClick && !primaryMoved && duration <= tapTimeoutMs && maxPointerCount == 1) {
                            listener?.onClick(HidKeyCodes.MOUSE_LEFT)
                            triggerHaptic()
                            showHud(context.getString(R.string.mouse_left))
                            lastTapUpTimeMs = now
                            lastTapX = event.x
                            lastTapY = event.y
                        }
                    }
                    GestureMode.TWO_FINGER -> {
                        if (!multiMoved && duration <= tapTimeoutMs + 60L && maxPointerCount == 2) {
                            listener?.onClick(HidKeyCodes.MOUSE_RIGHT)
                            triggerHaptic()
                            showHud(context.getString(R.string.mouse_right))
                        }
                    }
                    GestureMode.THREE_FINGER -> {
                        if (!multiMoved && duration <= tapTimeoutMs + 80L && maxPointerCount == 3) {
                            listener?.onClick(HidKeyCodes.MOUSE_MIDDLE)
                            triggerHaptic()
                            showHud(context.getString(R.string.mouse_middle))
                        }
                    }
                    else -> Unit
                }
                mode = GestureMode.IDLE
                maxPointerCount = 0
                accumulator.reset()
                activeVisualPoints.clear()
            }

            MotionEvent.ACTION_CANCEL -> {
                resetTouchState()
            }
        }

        invalidate()
        return true
    }

    private fun dispatchMove(rawDx: Float, rawDy: Float) {
        val steps = accumulator.accumulateMove(
            rawDx = rawDx,
            rawDy = rawDy,
            sensitivity = sensitivity,
            accelerationEnabled = accelerationEnabled
        )
        for (step in steps) {
            listener?.onMove(step.x, step.y)
        }
    }

    private fun pointerCentroid(event: MotionEvent): Pair<Float, Float> {
        var sx = 0f
        var sy = 0f
        val count = event.pointerCount
        for (i in 0 until count) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        return (sx / count) to (sy / count)
    }

    private fun updateVisualPoints(event: MotionEvent) {
        activeVisualPoints.clear()
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            return
        }
        val upIdx = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        for (i in 0 until event.pointerCount) {
            if (i != upIdx) {
                activeVisualPoints.add(TouchPoint(event.getX(i), event.getY(i)))
            }
        }
    }

    private fun showHud(text: String) {
        hudText = text
        hudExpiresAtMs = SystemClock.uptimeMillis() + 650L
    }

    private fun triggerHaptic() {
        if (hapticFeedbackEnabledSetting) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }
}
