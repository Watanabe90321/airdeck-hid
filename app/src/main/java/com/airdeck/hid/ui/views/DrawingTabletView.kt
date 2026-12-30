package com.airdeck.hid.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.airdeck.hid.R
import com.airdeck.hid.data.StylusButtonMode
import com.airdeck.hid.data.TabletAspectMode
import com.airdeck.hid.data.TabletRotation
import com.airdeck.hid.hid.PenReportBuilder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Samsung S Pen Digitizer surface supporting:
 * - Hover cursor tracking (ACTION_HOVER_ENTER / MOVE / EXIT with 35ms hover-to-down debounce)
 * - 4096-level tip pressure & optional tilt reporting
 * - Barrel button (BUTTON_STYLUS_PRIMARY) & Eraser mode
 * - Palm rejection (TOOL_TYPE_STYLUS / TOOL_TYPE_ERASER filtering)
 * - Aspect-ratio mapping (16:9, 16:10, or full canvas)
 */
class DrawingTabletView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface TabletListener {
        fun onPenState(
            inRange: Boolean,
            tipDown: Boolean,
            barrel: Boolean,
            eraser: Boolean,
            normX: Float,
            normY: Float,
            pressure: Float,
            xTiltDeg: Int,
            yTiltDeg: Int
        )

        fun onPenLeave()
    }

    var listener: TabletListener? = null
    var onActiveRectChanged: ((RectF) -> Unit)? = null

    var aspectMode: TabletAspectMode = TabletAspectMode.RATIO_16_9
        set(value) {
            if (field != value) {
                field = value
                computeActiveRect()
                invalidate()
            }
        }

    var rotationMode: TabletRotation = TabletRotation.DEG_0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var stylusOnly: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var showStrokePreview: Boolean = true
        set(value) {
            field = value
            if (!value) trailPoints.clear()
            invalidate()
        }

    var tiltEnabled: Boolean = true

    var stylusButtonMode: StylusButtonMode = StylusButtonMode.ERASER

    var eraserToggleActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val outerRect = RectF()
    private val activeRect = RectF()
    private val lastNotifiedActiveRect = RectF()
    private val cornerRadius = 16f * density

    // Leave debounce prevents Windows Ink cursor flicker between HOVER_EXIT and ACTION_DOWN
    private val leaveHandler = Handler(Looper.getMainLooper())
    private val leaveRunnable = Runnable { emitPenLeave() }

    private var penInRange = false
    private var penTipDown = false
    private var penBarrel = false
    private var penEraser = false
    private var penX = 0f
    private var penY = 0f
    private var penPressure = 0f
    private var lastMoveDispatchMs = 0L
    private var lastDispatchedFlags = -1

    private data class TrailSegment(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val pressure: Float,
        val eraser: Boolean,
        val timeMs: Long
    )

    private val trailPoints = ArrayDeque<TrailSegment>(128)
    private var prevTouchX = 0f
    private var prevTouchY = 0f
    private var hasPrevTouch = false

    // Tablet surface
    private val outerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.trackpad_surface)
        style = Paint.Style.FILL
    }
    private val activeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.trackpad_surface)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_subtle)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val cornerMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x16909090
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
    }
    private val cursorRadius = 3.5f * density
    private val cursorOpening = Path()
    private val cursorRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
    }
    private val eraserCursorPaint = Paint(cursorRingPaint).apply {
        color = ContextCompat.getColor(context, R.color.accent_soft)
    }
    private val trailBounds = RectF()
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        // Replace the previous segment at joins instead of adding their opacity.
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xBF252525.toInt()
        style = Paint.Style.FILL
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = 11f * density
        textAlign = Paint.Align.RIGHT
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = 11.5f * density
        textAlign = Paint.Align.CENTER
    }
    private val badgeRect = RectF()

    init {
        isClickable = true
        isFocusable = false
    }

    fun getActiveRectCopy(): RectF = RectF(activeRect)

    fun resetPenState() {
        leaveHandler.removeCallbacks(leaveRunnable)
        hasPrevTouch = false
        trailPoints.clear()
        emitPenLeave()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glassSurface(w, h, activeBgPaint, borderPaint)
        computeActiveRect()
    }

    private fun computeActiveRect() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = 2f * density
        outerRect.set(pad, pad, w - pad, h - pad)

        val availW = outerRect.width()
        val availH = outerRect.height()
        val targetRatio = aspectMode.ratio

        if (targetRatio == null || availW <= 0f || availH <= 0f) {
            activeRect.set(outerRect)
        } else {
            val viewRatio = availW / availH
            val drawW: Float
            val drawH: Float
            if (viewRatio > targetRatio) {
                drawH = availH
                drawW = drawH * targetRatio
            } else {
                drawW = availW
                drawH = drawW / targetRatio
            }
            val left = outerRect.centerX() - drawW * 0.5f
            val top = outerRect.centerY() - drawH * 0.5f
            activeRect.set(left, top, left + drawW, top + drawH)
        }

        if (activeRect != lastNotifiedActiveRect) {
            lastNotifiedActiveRect.set(activeRect)
            onActiveRectChanged?.invoke(RectF(activeRect))
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRoundRect(outerRect, cornerRadius, cornerRadius, outerBgPaint)
        canvas.drawRoundRect(activeRect, cornerRadius, cornerRadius, activeBgPaint)

        // Faint 3x3 composition grid
        val thirdW = activeRect.width() / 3f
        val thirdH = activeRect.height() / 3f
        for (i in 1..2) {
            val gx = activeRect.left + thirdW * i
            val gy = activeRect.top + thirdH * i
            canvas.drawLine(gx, activeRect.top + 8f * density, gx, activeRect.bottom - 8f * density, gridPaint)
            canvas.drawLine(activeRect.left + 8f * density, gy, activeRect.right - 8f * density, gy, gridPaint)
        }

        // Border & subtle corner registration marks
        canvas.drawRoundRect(activeRect, cornerRadius, cornerRadius, borderPaint)
        drawCornerMarks(canvas, activeRect)

        val cx = penX.coerceIn(activeRect.left, activeRect.right)
        val cy = penY.coerceIn(activeRect.top, activeRect.bottom)

        // Fading local stroke preview
        val now = SystemClock.uptimeMillis()
        if (showStrokePreview && trailPoints.isNotEmpty()) {
            while (trailPoints.isNotEmpty() && now - trailPoints.first().timeMs > TRAIL_LIFETIME_MS) {
                trailPoints.removeFirst()
            }
            if (trailPoints.isNotEmpty()) {
                // Keep the pen tip clear even when the stroke ends inside the ring.
                val checkpoint = canvas.save()
                if (penInRange) {
                    cursorOpening.rewind()
                    cursorOpening.addCircle(cx, cy, cursorRadius, Path.Direction.CW)
                    canvas.clipOutPath(cursorOpening)
                }
                drawTrail(canvas, now)
                canvas.restoreToCount(checkpoint)
                postInvalidateOnAnimation()
            }
        }

        // Hover / Draw cursor indicator
        if (penInRange) {
            canvas.drawCircle(cx, cy, cursorRadius, if (penEraser) eraserCursorPaint else cursorRingPaint)
        } else {
            val palmLabel = if (stylusOnly) context.getString(R.string.pen_only) else context.getString(R.string.pen_both)
            canvas.drawText(
                context.getString(R.string.pen_hint, palmLabel),
                activeRect.centerX(),
                activeRect.bottom - 14f * density,
                hintPaint
            )
        }

        // Status badge (top-right inside active frame)
        val statusLabel = buildStatusBadgeText()
        val textW = badgeTextPaint.measureText(statusLabel)
        val padH = 10f * density
        val badgeH = 22f * density
        val right = activeRect.right - 10f * density
        val top = activeRect.top + 8f * density
        badgeRect.set(right - textW - padH * 2f, top, right, top + badgeH)
        canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, badgeBgPaint)
        val textY = top + badgeH * 0.5f - (badgeTextPaint.descent() + badgeTextPaint.ascent()) * 0.5f
        canvas.drawText(statusLabel, right - padH, textY, badgeTextPaint)
    }

    private fun drawTrail(canvas: Canvas, now: Long) {
        // Limit the isolated layer to the ink, including its widest anti-aliased edge.
        val start = trailPoints.first()
        trailBounds.set(start.x1, start.y1, start.x1, start.y1)
        for (seg in trailPoints) {
            trailBounds.union(seg.x1, seg.y1)
            trailBounds.union(seg.x2, seg.y2)
        }
        val margin = 2.1f * density + 2f
        trailBounds.inset(-margin, -margin)
        val checkpoint = canvas.saveLayer(trailBounds, null)
        for (seg in trailPoints) {
            val ageRatio = 1f - ((now - seg.timeMs).toFloat() / TRAIL_LIFETIME_MS).coerceIn(0f, 1f)
            strokePaint.color = if (seg.eraser) eraserCursorPaint.color else cursorRingPaint.color
            strokePaint.alpha = (ageRatio * 185f).roundToInt()
            strokePaint.strokeWidth = (1.2f + seg.pressure * 3f) * density
            canvas.drawLine(seg.x1, seg.y1, seg.x2, seg.y2, strokePaint)
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun drawCornerMarks(canvas: Canvas, rect: RectF) {
        val len = min(14f * density, min(rect.width(), rect.height()) * 0.1f)
        val inset = 2f * density
        val l = rect.left + inset
        val t = rect.top + inset
        val r = rect.right - inset
        val b = rect.bottom - inset

        canvas.drawLine(l, t + len, l, t, cornerMarkPaint)
        canvas.drawLine(l, t, l + len, t, cornerMarkPaint)

        canvas.drawLine(r - len, t, r, t, cornerMarkPaint)
        canvas.drawLine(r, t, r, t + len, cornerMarkPaint)

        canvas.drawLine(l, b - len, l, b, cornerMarkPaint)
        canvas.drawLine(l, b, l + len, b, cornerMarkPaint)

        canvas.drawLine(r - len, b, r, b, cornerMarkPaint)
        canvas.drawLine(r, b - len, r, b, cornerMarkPaint)
    }

    private fun buildStatusBadgeText(): String {
        val rotSuffix = if (rotationMode != TabletRotation.DEG_0) " · ${rotationMode.label}" else ""
        val suffix = "${aspectMode.displayLabel(context)}$rotSuffix"
        return when {
            !penInRange -> "${context.getString(R.string.idle_pen)} · $suffix"
            penTipDown && penEraser -> "${context.getString(R.string.tablet_eraser)} ${(penPressure * 100f).roundToInt()}% · $suffix"
            penTipDown -> "${context.getString(R.string.pressure)} ${(penPressure * 100f).roundToInt()}% · $suffix"
            penEraser -> "${context.getString(R.string.hover_erase)} · $suffix"
            penBarrel -> "${context.getString(R.string.hover_side)} · $suffix"
            else -> "${context.getString(R.string.hover)} · $suffix"
        }
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val idx = event.actionIndex
        if (!isStylusEvent(event, idx)) {
            return super.onHoverEvent(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                leaveHandler.removeCallbacks(leaveRunnable)
                dispatchFromMotionEvent(event, idx, tipDown = false)
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                // Delay slightly so hover-to-touch transition doesn't cause cursor flicker on Windows
                leaveHandler.removeCallbacks(leaveRunnable)
                leaveHandler.postDelayed(leaveRunnable, HOVER_EXIT_DEBOUNCE_MS)
            }
        }
        invalidate()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val idx = event.actionIndex

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isStylusEvent(event, 0)) {
                    return stylusOnly // Consume silently for palm rejection when stylusOnly is on
                }
                leaveHandler.removeCallbacks(leaveRunnable)
                prevTouchX = event.getX(0)
                prevTouchY = event.getY(0)
                hasPrevTouch = true
                dispatchFromMotionEvent(event, 0, tipDown = true)
            }

            MotionEvent.ACTION_MOVE -> {
                val stylusIdx = findStylusPointerIndex(event)
                if (stylusIdx < 0) return stylusOnly
                leaveHandler.removeCallbacks(leaveRunnable)

                val curX = event.getX(stylusIdx)
                val curY = event.getY(stylusIdx)
                if (showStrokePreview && hasPrevTouch && (curX != prevTouchX || curY != prevTouchY)) {
                    if (trailPoints.size >= MAX_TRAIL_SEGMENTS) {
                        trailPoints.removeFirst()
                    }
                    trailPoints.addLast(
                        TrailSegment(
                            x1 = prevTouchX,
                            y1 = prevTouchY,
                            x2 = curX,
                            y2 = curY,
                            pressure = event.getPressure(stylusIdx).coerceIn(0f, 1f),
                            eraser = isEraserActive(event, stylusIdx),
                            timeMs = SystemClock.uptimeMillis()
                        )
                    )
                }
                prevTouchX = curX
                prevTouchY = curY
                hasPrevTouch = true
                dispatchFromMotionEvent(event, stylusIdx, tipDown = true)
            }

            MotionEvent.ACTION_UP -> {
                if (!isStylusEvent(event, idx) && !penTipDown) {
                    return stylusOnly
                }
                hasPrevTouch = false
                if (isStylusEvent(event, idx)) {
                    // Lift tip while staying in-range (hover state); HOVER_EXIT will follow if pen moves away
                    dispatchFromMotionEvent(event, idx, tipDown = false)
                } else {
                    emitPenLeave()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                hasPrevTouch = false
                emitPenLeave()
            }
        }

        invalidate()
        return true
    }

    private fun dispatchFromMotionEvent(event: MotionEvent, pointerIndex: Int, tipDown: Boolean) {
        val rawX = event.getX(pointerIndex)
        val rawY = event.getY(pointerIndex)
        penX = rawX
        penY = rawY

        val w = activeRect.width().coerceAtLeast(1f)
        val h = activeRect.height().coerceAtLeast(1f)
        val normX = ((rawX - activeRect.left) / w).coerceIn(0f, 1f)
        val normY = ((rawY - activeRect.top) / h).coerceIn(0f, 1f)

        val pressure = if (tipDown) event.getPressure(pointerIndex).coerceIn(0f, 1f) else 0f
        val sideBtnPressed = isSideButtonPressed(event)
        val eraser = isEraserActive(event, pointerIndex, sideBtnPressed)
        val barrel = (stylusButtonMode == StylusButtonMode.BARREL) && sideBtnPressed

        val (xTiltDeg, yTiltDeg) = if (tiltEnabled) {
            val tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex)
            val orientRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex)
            val delta = PenReportBuilder.tiltToXYDegrees(tiltRad, orientRad)
            delta.x to delta.y
        } else {
            0 to 0
        }

        val flags = (if (tipDown) 1 else 0) or
            (if (barrel) 2 else 0) or
            (if (eraser) 4 else 0) or
            8 // inRange

        val now = SystemClock.uptimeMillis()
        val flagsChanged = flags != lastDispatchedFlags
        if (!flagsChanged && (now - lastMoveDispatchMs) < MOVE_THROTTLE_MS) {
            penInRange = true
            penTipDown = tipDown
            penBarrel = barrel
            penEraser = eraser
            penPressure = pressure
            return
        }

        lastDispatchedFlags = flags
        lastMoveDispatchMs = now
        penInRange = true
        penTipDown = tipDown
        penBarrel = barrel
        penEraser = eraser
        penPressure = pressure

        val (outX, outY) = PenReportBuilder.rotateNormalizedCoords(normX, normY, rotationMode.degrees)
        val rotatedTilt = PenReportBuilder.rotateTiltDegrees(xTiltDeg, yTiltDeg, rotationMode.degrees)

        listener?.onPenState(
            inRange = true,
            tipDown = tipDown,
            barrel = barrel,
            eraser = eraser,
            normX = outX,
            normY = outY,
            pressure = pressure,
            xTiltDeg = rotatedTilt.x,
            yTiltDeg = rotatedTilt.y
        )
    }

    private fun emitPenLeave() {
        val wasInRange = penInRange
        penInRange = false
        penTipDown = false
        penBarrel = false
        penEraser = false
        penPressure = 0f
        lastDispatchedFlags = 0
        if (wasInRange) {
            listener?.onPenLeave()
        }
        invalidate()
    }

    private fun isStylusEvent(event: MotionEvent, pointerIndex: Int): Boolean {
        if (!stylusOnly) return true
        val tool = event.getToolType(pointerIndex)
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun findStylusPointerIndex(event: MotionEvent): Int {
        if (!stylusOnly) return 0
        for (i in 0 until event.pointerCount) {
            val tool = event.getToolType(i)
            if (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER) {
                return i
            }
        }
        return -1
    }

    private fun isSideButtonPressed(event: MotionEvent): Boolean {
        val mask = MotionEvent.BUTTON_STYLUS_PRIMARY or
            MotionEvent.BUTTON_STYLUS_SECONDARY or
            MotionEvent.BUTTON_SECONDARY
        return (event.buttonState and mask) != 0
    }

    private fun isEraserActive(
        event: MotionEvent,
        pointerIndex: Int,
        sideBtnPressed: Boolean = isSideButtonPressed(event)
    ): Boolean {
        val toolIsEraser = event.getToolType(pointerIndex) == MotionEvent.TOOL_TYPE_ERASER
        val secStylusBtn = (event.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0
        val sideEraser = (stylusButtonMode == StylusButtonMode.ERASER) && sideBtnPressed
        return eraserToggleActive || toolIsEraser || secStylusBtn || sideEraser
    }

    companion object {
        private const val HOVER_EXIT_DEBOUNCE_MS = 35L
        private const val MOVE_THROTTLE_MS = 7L
        private const val TRAIL_LIFETIME_MS = 650L
        private const val MAX_TRAIL_SEGMENTS = 140

        /**
         * Computes single-column side rail bounds clipped strictly within [activeTop, activeBottom]
         * while allowing buttons to elongate vertically for comfortable tapping/holding.
         */
        data class SingleColumnRailMetrics(
            val topMarginPx: Int,
            val viewportHeightPx: Int,
            val buttonHeightPx: Int
        )

        fun computeSingleColumnRailMetrics(
            activeTop: Float,
            activeBottom: Float,
            buttonCount: Int,
            gapPx: Int,
            minButtonHeightPx: Int
        ): SingleColumnRailMetrics {
            val safeTop = kotlin.math.ceil(activeTop.toDouble()).toInt().coerceAtLeast(0)
            val safeBottom = kotlin.math.floor(activeBottom.toDouble()).toInt().coerceAtLeast(safeTop)
            val availHeight = (safeBottom - safeTop).coerceAtLeast(0)
            if (availHeight <= 0 || buttonCount <= 0) {
                return SingleColumnRailMetrics(safeTop, 0, minButtonHeightPx.coerceAtLeast(1))
            }
            val totalGaps = gapPx.coerceAtLeast(0) * (buttonCount - 1)
            val evenHeight = ((availHeight - totalGaps) / buttonCount).coerceAtLeast(1)
            val btnHeight = maxOf(minButtonHeightPx.coerceAtLeast(1), evenHeight)
            return SingleColumnRailMetrics(
                topMarginPx = safeTop,
                viewportHeightPx = availHeight,
                buttonHeightPx = btnHeight
            )
        }

        /**
         * Computes the side button deck's (topMargin, height) strictly bounded within
         * [activeTop, activeBottom] so buttons never extend past the drawing tablet's active area.
         */
        fun computeRailVerticalBounds(
            activeTop: Float,
            activeBottom: Float,
            maxHeightPx: Float
        ): Pair<Int, Int> {
            val safeTop = kotlin.math.ceil(activeTop.toDouble()).toInt().coerceAtLeast(0)
            val safeBottom = kotlin.math.floor(activeBottom.toDouble()).toInt().coerceAtLeast(safeTop)
            val availHeight = (safeBottom - safeTop).coerceAtLeast(0)
            if (availHeight <= 0) return safeTop to 0
            val maxH = maxHeightPx.toInt().coerceAtLeast(1)
            val targetHeight = minOf(availHeight, maxH)
            val top = safeTop + (availHeight - targetHeight) / 2
            return top to targetHeight
        }
    }
}
