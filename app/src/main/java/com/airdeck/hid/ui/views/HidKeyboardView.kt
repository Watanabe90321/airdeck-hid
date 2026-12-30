package com.airdeck.hid.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.util.SparseArray
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.airdeck.hid.R
import com.airdeck.hid.data.HostOsPreset
import com.airdeck.hid.hid.HidKeyCodes
import kotlin.math.min

/**
 * Custom zero-latency multi-touch hardware keyboard view rendered directly on Canvas.
 * Supports simultaneous key chords, sticky/locked modifiers, Fn media layer,
 * dynamic OS keycap labels, host CapsLock LED indicator, and key auto-repeat.
 */
class HidKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class LayoutDensity {
        FULL,
        COMPACT
    }

    interface KeyboardListener {
        fun onKeyChanged(keyCode: Int, pressed: Boolean)
        fun onModifierMaskChanged(modifierMask: Int)
        fun onConsumerKey(usageCode: Int)
    }

    private enum class KeyKind {
        NORMAL,
        MODIFIER,
        FN,
        CONSUMER
    }

    private enum class ModifierLatch {
        OFF,
        STICKY,
        LOCKED
    }

    private data class KeySpec(
        val label: String,
        val shiftLabel: String? = null,
        val fnLabel: String? = null,
        val code: Int,
        val fnConsumerCode: Int? = null,
        val fnKeyCode: Int? = null,
        val kind: KeyKind = KeyKind.NORMAL,
        val widthWeight: Float = 1.0f,
        val repeatable: Boolean = false,
        val isAccent: Boolean = false,
        val isCapsKey: Boolean = false
    )

    private data class KeyRect(
        val spec: KeySpec,
        val rect: RectF
    )

    private data class ActiveTouch(
        val keyIndex: Int,
        val downTimeMs: Long,
        val sentKeyCode: Int? = null,
        var usedWithOtherKey: Boolean = false
    )

    var listener: KeyboardListener? = null

    var layoutDensity: LayoutDensity = LayoutDensity.FULL
        set(value) {
            if (field != value) {
                field = value
                releaseAllKeys()
                rebuildKeyModels()
                layoutKeys()
                invalidate()
            }
        }

    var hostOsPreset: HostOsPreset = HostOsPreset.WINDOWS
        set(value) {
            if (field != value) {
                field = value
                rebuildKeyModels()
                layoutKeys()
                invalidate()
            }
        }

    var capsLockLedOn: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var hapticFeedbackEnabledSetting: Boolean = true

    var maxVerticalStretchRatio: Float = 1.0f
        set(value) {
            val clamped = value.coerceAtLeast(1.0f)
            if (field != clamped) {
                field = clamped
                layoutKeys()
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val rows = mutableListOf<List<KeySpec>>()
    private var cutouts: List<Rect> = emptyList()
    private val windowPosition = IntArray(2)

    fun setCutouts(bounds: List<Rect>) {
        if (cutouts == bounds) return
        cutouts = bounds.map { Rect(it) }
        invalidate()
    }

    private val keyRects = mutableListOf<KeyRect>()
    private val deckFrameRect = RectF()
    private var keyCornerRadius = 8f * density

    // Active touch pointers mapped by pointerId
    private val activeTouches = SparseArray<ActiveTouch>()
    private val pressedKeyCounts = HashMap<Int, Int>()

    // Modifier tracking
    private val modifierLatches = HashMap<Int, ModifierLatch>()
    private var heldModifiersMask = 0
    private var lastEffectiveModMask = 0
    private var fnActive = false

    // Auto-repeat support for single repeatable key
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatingKeyCode: Int? = null
    private var repeatingConsumerCode: Int? = null
    private val repeatRunnable = object : Runnable {
        override fun run() {
            val kc = repeatingKeyCode
            val cc = repeatingConsumerCode
            if (kc != null) {
                listener?.onKeyChanged(kc, false)
                listener?.onKeyChanged(kc, true)
                repeatHandler.postDelayed(this, REPEAT_INTERVAL_MS)
            } else if (cc != null) {
                listener?.onConsumerKey(cc)
                repeatHandler.postDelayed(this, REPEAT_INTERVAL_MS + 35L)
            }
        }
    }

    // Paints
    private val lightLegend = context.getColor(R.color.text_primary)
    private val dimLegend = context.getColor(R.color.text_secondary)
    private val darkLegend = context.getColor(R.color.bg_obsidian)
    private val deckFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.trackpad_surface)
        style = Paint.Style.FILL
    }
    private val deckBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_subtle)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val keyPaintNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.key_bg)
        style = Paint.Style.FILL
    }
    private val keyPaintFunc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.key_func_bg)
        style = Paint.Style.FILL
    }
    private val keyPaintPressed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.key_pressed_bg)
        style = Paint.Style.FILL
    }
    private val keyPaintSticky = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
        style = Paint.Style.FILL
    }
    private val keyPaintLocked = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x77555555.toInt()
        style = Paint.Style.FILL
    }
    private val keyPaintAccent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.key_accent_bg)
        style = Paint.Style.FILL
    }
    private val keyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_subtle)
        style = Paint.Style.STROKE
        strokeWidth = 0.5f * density
    }
    private val keyActiveBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val textPaintPrimary = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_primary)
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val textPaintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textAlign = Paint.Align.RIGHT
    }
    private val ledPaintOn = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val ledHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44B8B8B8
        style = Paint.Style.FILL
    }
    private val ledPaintOff = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF303030.toInt()
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        isFocusable = false
        rebuildKeyModels()
    }

    fun releaseAllKeys() {
        stopRepeat()
        val releasedCodes = HashSet<Int>()
        for (i in 0 until activeTouches.size()) {
            val touch = activeTouches.valueAt(i)
            val sentCode = touch.sentKeyCode
            if (sentCode != null && releasedCodes.add(sentCode)) {
                listener?.onKeyChanged(sentCode, false)
            }
        }
        activeTouches.clear()
        pressedKeyCounts.clear()
        heldModifiersMask = 0
        modifierLatches.clear()
        emitEffectiveModifierMask()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glassSurface(w, h, deckFillPaint, deckBorderPaint)
        layoutKeys()
    }

    private fun layoutKeys() {
        keyRects.clear()
        deckFrameRect.setEmpty()
        if (width <= 0 || height <= 0 || rows.isEmpty()) return

        val grid = KeyboardGridGeometry.computeSquareKeyGrid(
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat(),
            rowKeyWeights = rows.map { row -> row.map { it.widthWeight } },
            density = density,
            maxVerticalStretchRatio = maxVerticalStretchRatio
        )
        deckFrameRect.set(
            grid.deckFrame.left,
            grid.deckFrame.top,
            grid.deckFrame.right,
            grid.deckFrame.bottom
        )
        keyCornerRadius = grid.cornerRadius * 1.22f
        for (r in rows.indices) {
            val rowSpecs = rows[r]
            val rowRects = grid.keyRects[r]
            for (c in rowSpecs.indices) {
                val g = rowRects[c]
                keyRects.add(KeyRect(rowSpecs[c], RectF(g.left, g.top, g.right, g.bottom)))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (!deckFrameRect.isEmpty) {
            val chassisRadius = 14f * density
            canvas.drawRoundRect(deckFrameRect, chassisRadius, chassisRadius, deckFillPaint)
            canvas.drawRoundRect(deckFrameRect, chassisRadius, chassisRadius, deckBorderPaint)
        }

        val effectiveMod = effectiveModifierMask()
        val shiftActive = (effectiveMod and (HidKeyCodes.MOD_LEFT_SHIFT or HidKeyCodes.MOD_RIGHT_SHIFT)) != 0
        val letterUpper = shiftActive xor capsLockLedOn
        if (cutouts.isNotEmpty()) getLocationInWindow(windowPosition)
        val corner = keyCornerRadius

        for (i in keyRects.indices) {
            val item = keyRects[i]
            val spec = item.spec
            val rect = item.rect
            val isPressed = (pressedKeyCounts[i] ?: 0) > 0

            val latch = if (spec.kind == KeyKind.MODIFIER) {
                modifierLatches[spec.code] ?: ModifierLatch.OFF
            } else {
                ModifierLatch.OFF
            }
            val isFnHighlighted = spec.kind == KeyKind.FN && fnActive
            val isCapsActive = spec.isCapsKey && capsLockLedOn

            val fillPaint = when {
                isPressed -> keyPaintPressed
                latch == ModifierLatch.LOCKED || isFnHighlighted -> keyPaintLocked
                latch == ModifierLatch.STICKY || isCapsActive -> keyPaintSticky
                spec.isAccent -> keyPaintAccent
                spec.kind != KeyKind.NORMAL || spec.label.length > 1 -> keyPaintFunc
                else -> keyPaintNormal
            }

            canvas.drawRoundRect(rect, corner, corner, fillPaint)
            val border = if (isPressed || latch != ModifierLatch.OFF || isFnHighlighted || isCapsActive) {
                keyActiveBorderPaint
            } else {
                keyBorderPaint
            }
            canvas.drawRoundRect(rect, corner, corner, border)

            // Determine displayed label
            val mainLabel = when {
                fnActive && spec.fnLabel != null -> spec.fnLabel
                shiftActive && spec.shiftLabel != null -> spec.shiftLabel
                letterUpper && spec.label.length == 1 && spec.label[0] in 'a'..'z' ->
                    spec.label.uppercase()
                !letterUpper && spec.label.length == 1 && spec.label[0] in 'A'..'Z' ->
                    spec.label.lowercase()
                else -> spec.label
            }

            val baseTextSize = min(rect.height() * 0.36f, rect.width() * 0.42f)
                .coerceIn(9.5f * density, 16f * density)
            val fittedSize = if (mainLabel.length >= 4) {
                min(baseTextSize, rect.width() / (mainLabel.length * 0.72f)).coerceAtLeast(8.5f * density)
            } else {
                baseTextSize
            }
            textPaintPrimary.color = if (isPressed) darkLegend else lightLegend
            textPaintSub.color = if (isPressed) darkLegend else dimLegend
            textPaintPrimary.textSize = fittedSize

            // Shift only the legend where a physical hole overlaps the key.
            // Keep key widths, spacing and multi-touch hit targets unchanged.
            var visibleLeft = rect.left
            var visibleRight = rect.right
            for (hole in cutouts) {
                val top = hole.top - windowPosition[1]
                val bottom = hole.bottom - windowPosition[1]
                if (top >= rect.bottom || bottom <= rect.top) continue
                val left = hole.left - windowPosition[0]
                val right = hole.right - windowPosition[0]
                if (right <= rect.left || left >= rect.right) continue
                if (left <= rect.left) visibleLeft = right + 2f * density
                if (right >= rect.right) visibleRight = left - 2f * density
            }
            if (visibleRight <= visibleLeft) {
                visibleLeft = rect.left
                visibleRight = rect.right
            } else if (visibleLeft != rect.left || visibleRight != rect.right) {
                val room = (visibleRight - visibleLeft) * 0.90f
                val labelWidth = textPaintPrimary.measureText(mainLabel)
                if (labelWidth > room) textPaintPrimary.textSize *= room / labelWidth
            }
            val cx = (visibleLeft + visibleRight) * 0.5f
            val cy = rect.centerY() - (textPaintPrimary.descent() + textPaintPrimary.ascent()) * 0.5f
            canvas.drawText(mainLabel, cx, cy, textPaintPrimary)

            // Secondary shifted hint in top-right corner
            if (!fnActive && spec.shiftLabel != null && rect.height() >= 30f * density) {
                textPaintSub.textSize = (fittedSize * 0.68f).coerceIn(7.5f * density, 10.5f * density)
                canvas.drawText(
                    spec.shiftLabel,
                    visibleRight - 4.5f * density,
                    rect.top + textPaintSub.textSize + 2.5f * density,
                    textPaintSub
                )
            }

            // Live host CapsLock LED dot
            if (spec.isCapsKey) {
                val dotRadius = 3.5f * density
                val dotX = visibleRight - 7.5f * density
                val dotY = rect.top + 7.5f * density
                if (capsLockLedOn) {
                    canvas.drawCircle(dotX, dotY, dotRadius * 1.9f, ledHaloPaint)
                }
                canvas.drawCircle(
                    dotX,
                    dotY,
                    dotRadius,
                    if (capsLockLedOn) ledPaintOn else ledPaintOff
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val now = SystemClock.uptimeMillis()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (activeTouches.size() > 0) {
                    releaseAllActiveTouchesPreservingLocks()
                }
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val keyIdx = findKeyAt(event.getX(idx), event.getY(idx))
                if (keyIdx >= 0) {
                    handleKeyDown(pointerId, keyIdx, now)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val keyIdx = findKeyAt(event.getX(idx), event.getY(idx))
                if (keyIdx >= 0) {
                    handleKeyDown(pointerId, keyIdx, now)
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                handleKeyUp(pointerId, now)
            }

            MotionEvent.ACTION_UP -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                handleKeyUp(pointerId, now)
                if (activeTouches.size() > 0) {
                    releaseAllActiveTouchesPreservingLocks()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                releaseAllKeys()
            }
        }

        invalidate()
        return true
    }

    private fun handleKeyDown(pointerId: Int, keyIdx: Int, nowMs: Long) {
        if (activeTouches.get(pointerId) != null) {
            handleKeyUp(pointerId, nowMs)
        }
        val spec = keyRects[keyIdx].spec
        triggerHaptic()

        when (spec.kind) {
            KeyKind.FN -> {
                activeTouches.put(pointerId, ActiveTouch(keyIdx, nowMs))
                pressedKeyCounts[keyIdx] = (pressedKeyCounts[keyIdx] ?: 0) + 1
                // Toggled on release so user can also hold Fn + F-key cleanly
                markOtherModifiersUsed()
            }

            KeyKind.MODIFIER -> {
                activeTouches.put(pointerId, ActiveTouch(keyIdx, nowMs))
                pressedKeyCounts[keyIdx] = (pressedKeyCounts[keyIdx] ?: 0) + 1
                heldModifiersMask = heldModifiersMask or spec.code
                emitEffectiveModifierMask()
            }

            KeyKind.CONSUMER -> {
                activeTouches.put(pointerId, ActiveTouch(keyIdx, nowMs))
                pressedKeyCounts[keyIdx] = (pressedKeyCounts[keyIdx] ?: 0) + 1
                markOtherModifiersUsed()
                listener?.onConsumerKey(spec.code)
                if (spec.repeatable) {
                    startRepeat(keyCode = null, consumerCode = spec.code)
                }
            }

            KeyKind.NORMAL -> {
                markOtherModifiersUsed()
                if (fnActive && spec.fnConsumerCode != null) {
                    activeTouches.put(pointerId, ActiveTouch(keyIdx, nowMs))
                    pressedKeyCounts[keyIdx] = (pressedKeyCounts[keyIdx] ?: 0) + 1
                    listener?.onConsumerKey(spec.fnConsumerCode)
                    if (spec.repeatable) {
                        startRepeat(keyCode = null, consumerCode = spec.fnConsumerCode)
                    }
                } else {
                    val actualCode = if (fnActive && spec.fnKeyCode != null) spec.fnKeyCode else spec.code
                    activeTouches.put(pointerId, ActiveTouch(keyIdx, nowMs, sentKeyCode = actualCode))
                    pressedKeyCounts[keyIdx] = (pressedKeyCounts[keyIdx] ?: 0) + 1
                    listener?.onKeyChanged(actualCode, true)
                    if (spec.repeatable) {
                        startRepeat(keyCode = actualCode, consumerCode = null)
                    }
                }
            }
        }
    }

    private fun handleKeyUp(pointerId: Int, nowMs: Long) {
        val touch = activeTouches.get(pointerId) ?: return
        activeTouches.remove(pointerId)

        val currentCount = (pressedKeyCounts[touch.keyIndex] ?: 1) - 1
        if (currentCount <= 0) {
            pressedKeyCounts.remove(touch.keyIndex)
        } else {
            pressedKeyCounts[touch.keyIndex] = currentCount
        }

        val spec = keyRects[touch.keyIndex].spec
        stopRepeat()

        when (spec.kind) {
            KeyKind.FN -> {
                fnActive = !fnActive
            }

            KeyKind.MODIFIER -> {
                // Recompute heldModifiersMask from remaining active modifier touches
                recomputeHeldModifiers()
                val duration = nowMs - touch.downTimeMs
                if (!touch.usedWithOtherKey && duration <= 320L) {
                    val prev = modifierLatches[spec.code] ?: ModifierLatch.OFF
                    modifierLatches[spec.code] = when (prev) {
                        ModifierLatch.OFF -> ModifierLatch.STICKY
                        ModifierLatch.STICKY -> ModifierLatch.LOCKED
                        ModifierLatch.LOCKED -> ModifierLatch.OFF
                    }
                }
                emitEffectiveModifierMask()
            }

            KeyKind.CONSUMER -> Unit

            KeyKind.NORMAL -> {
                val sentCode = touch.sentKeyCode
                if (sentCode != null && !hasActiveTouchForKeyCode(sentCode)) {
                    listener?.onKeyChanged(sentCode, false)
                }
                clearStickyModifiers()
            }
        }
    }

    private fun hasActiveTouchForKeyCode(keyCode: Int): Boolean {
        for (i in 0 until activeTouches.size()) {
            if (activeTouches.valueAt(i).sentKeyCode == keyCode) return true
        }
        return false
    }

    private fun releaseAllActiveTouchesPreservingLocks() {
        stopRepeat()
        val releasedCodes = HashSet<Int>()
        for (i in 0 until activeTouches.size()) {
            val sentCode = activeTouches.valueAt(i).sentKeyCode
            if (sentCode != null && releasedCodes.add(sentCode)) {
                listener?.onKeyChanged(sentCode, false)
            }
        }
        activeTouches.clear()
        pressedKeyCounts.clear()
        heldModifiersMask = 0
        emitEffectiveModifierMask()
    }

    private fun markOtherModifiersUsed() {
        for (i in 0 until activeTouches.size()) {
            val t = activeTouches.valueAt(i)
            val s = keyRects.getOrNull(t.keyIndex)?.spec ?: continue
            if (s.kind == KeyKind.MODIFIER) {
                t.usedWithOtherKey = true
            }
        }
    }

    private fun recomputeHeldModifiers() {
        var mask = 0
        for (i in 0 until activeTouches.size()) {
            val t = activeTouches.valueAt(i)
            val s = keyRects.getOrNull(t.keyIndex)?.spec ?: continue
            if (s.kind == KeyKind.MODIFIER) {
                mask = mask or s.code
            }
        }
        heldModifiersMask = mask
    }

    private fun clearStickyModifiers() {
        var changed = false
        val it = modifierLatches.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value == ModifierLatch.STICKY) {
                it.remove()
                changed = true
            }
        }
        if (changed) {
            emitEffectiveModifierMask()
        }
    }

    private fun effectiveModifierMask(): Int {
        var mask = heldModifiersMask
        for ((code, latch) in modifierLatches) {
            if (latch != ModifierLatch.OFF) {
                mask = mask or code
            }
        }
        return mask
    }

    private fun emitEffectiveModifierMask() {
        val effective = effectiveModifierMask()
        if (effective != lastEffectiveModMask) {
            lastEffectiveModMask = effective
            listener?.onModifierMaskChanged(effective)
        }
    }

    private fun startRepeat(keyCode: Int?, consumerCode: Int?) {
        stopRepeat()
        repeatingKeyCode = keyCode
        repeatingConsumerCode = consumerCode
        repeatHandler.postDelayed(repeatRunnable, REPEAT_INITIAL_DELAY_MS)
    }

    private fun stopRepeat() {
        repeatHandler.removeCallbacks(repeatRunnable)
        repeatingKeyCode = null
        repeatingConsumerCode = null
    }

    private fun findKeyAt(x: Float, y: Float): Int {
        for (i in keyRects.indices) {
            if (keyRects[i].rect.contains(x, y)) {
                return i
            }
        }
        return -1
    }

    private fun triggerHaptic() {
        if (hapticFeedbackEnabledSetting) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun osGuiLabel(): String = when (hostOsPreset) {
        HostOsPreset.MACOS -> "⌘"
        HostOsPreset.LINUX -> "Super"
        HostOsPreset.WINDOWS -> "Win"
    }

    private fun osAltLabel(): String = when (hostOsPreset) {
        HostOsPreset.MACOS -> "⌥"
        else -> "Alt"
    }

    private fun rebuildKeyModels() {
        rows.clear()
        val guiLabel = osGuiLabel()
        val altLabel = osAltLabel()

        if (layoutDensity == LayoutDensity.FULL) {
            // Standard Desktop 75% ANSI layout (16.0 units wide, bottom-leftmost is Ctrl, inverted-T arrows)
            // Row 0: Esc + F1..F12 (Fn: Media/Nav) + PrtSc + Del (sum = 16.0)
            rows.add(
                listOf(
                    KeySpec(context.getString(R.string.rail_esc), code = HidKeyCodes.KEY_ESC, widthWeight = 1.2f),
                    KeySpec("F1", fnLabel = "Vol-", code = HidKeyCodes.KEY_F1, fnConsumerCode = HidKeyCodes.CONSUMER_VOL_DOWN, repeatable = true),
                    KeySpec("F2", fnLabel = "Mute", code = HidKeyCodes.KEY_F2, fnConsumerCode = HidKeyCodes.CONSUMER_MUTE),
                    KeySpec("F3", fnLabel = "Vol+", code = HidKeyCodes.KEY_F3, fnConsumerCode = HidKeyCodes.CONSUMER_VOL_UP, repeatable = true),
                    KeySpec("F4", fnLabel = "Prev", code = HidKeyCodes.KEY_F4, fnConsumerCode = HidKeyCodes.CONSUMER_PREV_TRACK),
                    KeySpec("F5", fnLabel = "Play", code = HidKeyCodes.KEY_F5, fnConsumerCode = HidKeyCodes.CONSUMER_PLAY_PAUSE),
                    KeySpec("F6", fnLabel = "Next", code = HidKeyCodes.KEY_F6, fnConsumerCode = HidKeyCodes.CONSUMER_NEXT_TRACK),
                    KeySpec("F7", fnLabel = "Bri-", code = HidKeyCodes.KEY_F7, fnConsumerCode = HidKeyCodes.CONSUMER_BRIGHTNESS_DOWN),
                    KeySpec("F8", fnLabel = "Bri+", code = HidKeyCodes.KEY_F8, fnConsumerCode = HidKeyCodes.CONSUMER_BRIGHTNESS_UP),
                    KeySpec("F9", fnLabel = "Home", code = HidKeyCodes.KEY_F9, fnKeyCode = HidKeyCodes.KEY_HOME),
                    KeySpec("F10", fnLabel = "PgUp", code = HidKeyCodes.KEY_F10, fnKeyCode = HidKeyCodes.KEY_PAGE_UP),
                    KeySpec("F11", fnLabel = "PgDn", code = HidKeyCodes.KEY_F11, fnKeyCode = HidKeyCodes.KEY_PAGE_DOWN),
                    KeySpec("F12", fnLabel = "End", code = HidKeyCodes.KEY_F12, fnKeyCode = HidKeyCodes.KEY_END),
                    KeySpec("PrtSc", fnLabel = "Ins", code = HidKeyCodes.KEY_PRINT_SCREEN, fnKeyCode = HidKeyCodes.KEY_INSERT, widthWeight = 1.3f),
                    KeySpec("Del", code = HidKeyCodes.KEY_DELETE, widthWeight = 1.5f, repeatable = true)
                )
            )

            // Row 1: Numbers + Backspace + Home (sum = 16.0)
            rows.add(
                listOf(
                    KeySpec("`", shiftLabel = "~", code = HidKeyCodes.KEY_GRAVE),
                    KeySpec("1", shiftLabel = "!", code = HidKeyCodes.KEY_1),
                    KeySpec("2", shiftLabel = "@", code = HidKeyCodes.KEY_2),
                    KeySpec("3", shiftLabel = "#", code = HidKeyCodes.KEY_3),
                    KeySpec("4", shiftLabel = "$", code = HidKeyCodes.KEY_4),
                    KeySpec("5", shiftLabel = "%", code = HidKeyCodes.KEY_5),
                    KeySpec("6", shiftLabel = "^", code = HidKeyCodes.KEY_6),
                    KeySpec("7", shiftLabel = "&", code = HidKeyCodes.KEY_7),
                    KeySpec("8", shiftLabel = "*", code = HidKeyCodes.KEY_8),
                    KeySpec("9", shiftLabel = "(", code = HidKeyCodes.KEY_9),
                    KeySpec("0", shiftLabel = ")", code = HidKeyCodes.KEY_0),
                    KeySpec("-", shiftLabel = "_", code = HidKeyCodes.KEY_MINUS),
                    KeySpec("=", shiftLabel = "+", code = HidKeyCodes.KEY_EQUAL),
                    KeySpec("⌫", code = HidKeyCodes.KEY_BACKSPACE, widthWeight = 2.0f, repeatable = true),
                    KeySpec("Home", code = HidKeyCodes.KEY_HOME, widthWeight = 1.0f)
                )
            )

            // Row 2: QWERTY + PgUp (sum = 16.0)
            rows.add(
                listOf(
                    KeySpec("Tab", code = HidKeyCodes.KEY_TAB, widthWeight = 1.5f),
                    KeySpec("Q", code = HidKeyCodes.KEY_Q),
                    KeySpec("W", code = HidKeyCodes.KEY_W),
                    KeySpec("E", code = HidKeyCodes.KEY_E),
                    KeySpec("R", code = HidKeyCodes.KEY_R),
                    KeySpec("T", code = HidKeyCodes.KEY_T),
                    KeySpec("Y", code = HidKeyCodes.KEY_Y),
                    KeySpec("U", code = HidKeyCodes.KEY_U),
                    KeySpec("I", code = HidKeyCodes.KEY_I),
                    KeySpec("O", code = HidKeyCodes.KEY_O),
                    KeySpec("P", code = HidKeyCodes.KEY_P),
                    KeySpec("[", shiftLabel = "{", code = HidKeyCodes.KEY_LEFT_BRACE),
                    KeySpec("]", shiftLabel = "}", code = HidKeyCodes.KEY_RIGHT_BRACE),
                    KeySpec("\\", shiftLabel = "|", code = HidKeyCodes.KEY_BACKSLASH, widthWeight = 1.5f),
                    KeySpec("PgUp", code = HidKeyCodes.KEY_PAGE_UP, widthWeight = 1.0f)
                )
            )

            // Row 3: ASDF + PgDn (sum = 16.0)
            rows.add(
                listOf(
                    KeySpec("Caps", code = HidKeyCodes.KEY_CAPS_LOCK, widthWeight = 1.75f, isCapsKey = true),
                    KeySpec("A", code = HidKeyCodes.KEY_A),
                    KeySpec("S", code = HidKeyCodes.KEY_S),
                    KeySpec("D", code = HidKeyCodes.KEY_D),
                    KeySpec("F", code = HidKeyCodes.KEY_F),
                    KeySpec("G", code = HidKeyCodes.KEY_G),
                    KeySpec("H", code = HidKeyCodes.KEY_H),
                    KeySpec("J", code = HidKeyCodes.KEY_J),
                    KeySpec("K", code = HidKeyCodes.KEY_K),
                    KeySpec("L", code = HidKeyCodes.KEY_L),
                    KeySpec(";", shiftLabel = ":", code = HidKeyCodes.KEY_SEMICOLON),
                    KeySpec("'", shiftLabel = "\"", code = HidKeyCodes.KEY_APOSTROPHE),
                    KeySpec("Enter", code = HidKeyCodes.KEY_ENTER, widthWeight = 2.25f, isAccent = true),
                    KeySpec("PgDn", code = HidKeyCodes.KEY_PAGE_DOWN, widthWeight = 1.0f)
                )
            )

            // Row 4: ZXCV + Right Shift + Up + End (sum = 16.0)
            rows.add(
                listOf(
                    KeySpec("Shift", code = HidKeyCodes.MOD_LEFT_SHIFT, kind = KeyKind.MODIFIER, widthWeight = 2.25f),
                    KeySpec("Z", code = HidKeyCodes.KEY_Z),
                    KeySpec("X", code = HidKeyCodes.KEY_X),
                    KeySpec("C", code = HidKeyCodes.KEY_C),
                    KeySpec("V", code = HidKeyCodes.KEY_V),
                    KeySpec("B", code = HidKeyCodes.KEY_B),
                    KeySpec("N", code = HidKeyCodes.KEY_N),
                    KeySpec("M", code = HidKeyCodes.KEY_M),
                    KeySpec(",", shiftLabel = "<", code = HidKeyCodes.KEY_COMMA),
                    KeySpec(".", shiftLabel = ">", code = HidKeyCodes.KEY_PERIOD),
                    KeySpec("/", shiftLabel = "?", code = HidKeyCodes.KEY_SLASH),
                    KeySpec("Shift", code = HidKeyCodes.MOD_RIGHT_SHIFT, kind = KeyKind.MODIFIER, widthWeight = 1.75f),
                    KeySpec("↑", code = HidKeyCodes.KEY_UP, widthWeight = 1.0f, repeatable = true),
                    KeySpec("End", code = HidKeyCodes.KEY_END, widthWeight = 1.0f)
                )
            )

            // Row 5: Bottom bar (sum = 16.0)
            if (hostOsPreset == HostOsPreset.MACOS) {
                // macOS Apple layout: Fn | Ctrl | Option | Command | Space | Command | Option | Arrows
                rows.add(
                    listOf(
                        KeySpec("Fn", code = -1, kind = KeyKind.FN, widthWeight = 1.1f),
                        KeySpec("Ctrl", code = HidKeyCodes.MOD_LEFT_CTRL, kind = KeyKind.MODIFIER, widthWeight = 1.2f),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_LEFT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.2f),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_LEFT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.35f),
                        KeySpec("Space", code = HidKeyCodes.KEY_SPACE, widthWeight = 5.95f, repeatable = true),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_RIGHT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.1f),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_RIGHT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.1f),
                        KeySpec("←", code = HidKeyCodes.KEY_LEFT, widthWeight = 1.0f, repeatable = true),
                        KeySpec("↓", code = HidKeyCodes.KEY_DOWN, widthWeight = 1.0f, repeatable = true),
                        KeySpec("→", code = HidKeyCodes.KEY_RIGHT, widthWeight = 1.0f, repeatable = true)
                    )
                )
            } else {
                // Desktop ANSI layout: Ctrl at bottom-leftmost, inverted-T arrows aligned under Up
                rows.add(
                    listOf(
                        KeySpec("Ctrl", code = HidKeyCodes.MOD_LEFT_CTRL, kind = KeyKind.MODIFIER, widthWeight = 1.35f),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_LEFT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.25f),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_LEFT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.25f),
                        KeySpec("Space", code = HidKeyCodes.KEY_SPACE, widthWeight = 6.15f, repeatable = true),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_RIGHT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.0f),
                        KeySpec("Fn", code = -1, kind = KeyKind.FN, widthWeight = 1.0f),
                        KeySpec("Ctrl", code = HidKeyCodes.MOD_RIGHT_CTRL, kind = KeyKind.MODIFIER, widthWeight = 1.0f),
                        KeySpec("←", code = HidKeyCodes.KEY_LEFT, widthWeight = 1.0f, repeatable = true),
                        KeySpec("↓", code = HidKeyCodes.KEY_DOWN, widthWeight = 1.0f, repeatable = true),
                        KeySpec("→", code = HidKeyCodes.KEY_RIGHT, widthWeight = 1.0f, repeatable = true)
                    )
                )
            }
        } else {
            // COMPACT 5-row layout for narrow portrait / Split mode (every row sums to 14.5)
            rows.add(
                listOf(
                    KeySpec(context.getString(R.string.rail_esc), code = HidKeyCodes.KEY_ESC, widthWeight = 1.0f),
                    KeySpec("1", shiftLabel = "!", code = HidKeyCodes.KEY_1),
                    KeySpec("2", shiftLabel = "@", code = HidKeyCodes.KEY_2),
                    KeySpec("3", shiftLabel = "#", code = HidKeyCodes.KEY_3),
                    KeySpec("4", shiftLabel = "$", code = HidKeyCodes.KEY_4),
                    KeySpec("5", shiftLabel = "%", code = HidKeyCodes.KEY_5),
                    KeySpec("6", shiftLabel = "^", code = HidKeyCodes.KEY_6),
                    KeySpec("7", shiftLabel = "&", code = HidKeyCodes.KEY_7),
                    KeySpec("8", shiftLabel = "*", code = HidKeyCodes.KEY_8),
                    KeySpec("9", shiftLabel = "(", code = HidKeyCodes.KEY_9),
                    KeySpec("0", shiftLabel = ")", code = HidKeyCodes.KEY_0),
                    KeySpec("-", shiftLabel = "_", code = HidKeyCodes.KEY_MINUS, widthWeight = 0.9f),
                    KeySpec("=", shiftLabel = "+", code = HidKeyCodes.KEY_EQUAL, widthWeight = 0.9f),
                    KeySpec("⌫", code = HidKeyCodes.KEY_BACKSPACE, widthWeight = 1.7f, repeatable = true)
                )
            )

            rows.add(
                listOf(
                    KeySpec("Tab", code = HidKeyCodes.KEY_TAB, widthWeight = 1.4f),
                    KeySpec("Q", code = HidKeyCodes.KEY_Q),
                    KeySpec("W", code = HidKeyCodes.KEY_W),
                    KeySpec("E", code = HidKeyCodes.KEY_E),
                    KeySpec("R", code = HidKeyCodes.KEY_R),
                    KeySpec("T", code = HidKeyCodes.KEY_T),
                    KeySpec("Y", code = HidKeyCodes.KEY_Y),
                    KeySpec("U", code = HidKeyCodes.KEY_U),
                    KeySpec("I", code = HidKeyCodes.KEY_I),
                    KeySpec("O", code = HidKeyCodes.KEY_O),
                    KeySpec("P", code = HidKeyCodes.KEY_P),
                    KeySpec("[", shiftLabel = "{", code = HidKeyCodes.KEY_LEFT_BRACE),
                    KeySpec("]", shiftLabel = "}", code = HidKeyCodes.KEY_RIGHT_BRACE),
                    KeySpec("\\", shiftLabel = "|", code = HidKeyCodes.KEY_BACKSLASH, widthWeight = 1.1f)
                )
            )

            rows.add(
                listOf(
                    KeySpec("Caps", code = HidKeyCodes.KEY_CAPS_LOCK, widthWeight = 1.65f, isCapsKey = true),
                    KeySpec("A", code = HidKeyCodes.KEY_A),
                    KeySpec("S", code = HidKeyCodes.KEY_S),
                    KeySpec("D", code = HidKeyCodes.KEY_D),
                    KeySpec("F", code = HidKeyCodes.KEY_F),
                    KeySpec("G", code = HidKeyCodes.KEY_G),
                    KeySpec("H", code = HidKeyCodes.KEY_H),
                    KeySpec("J", code = HidKeyCodes.KEY_J),
                    KeySpec("K", code = HidKeyCodes.KEY_K),
                    KeySpec("L", code = HidKeyCodes.KEY_L),
                    KeySpec(";", shiftLabel = ":", code = HidKeyCodes.KEY_SEMICOLON),
                    KeySpec("'", shiftLabel = "\"", code = HidKeyCodes.KEY_APOSTROPHE),
                    KeySpec("Enter", code = HidKeyCodes.KEY_ENTER, widthWeight = 1.85f, isAccent = true)
                )
            )

            rows.add(
                listOf(
                    KeySpec("Shift", code = HidKeyCodes.MOD_LEFT_SHIFT, kind = KeyKind.MODIFIER, widthWeight = 1.95f),
                    KeySpec("Z", code = HidKeyCodes.KEY_Z),
                    KeySpec("X", code = HidKeyCodes.KEY_X),
                    KeySpec("C", code = HidKeyCodes.KEY_C),
                    KeySpec("V", code = HidKeyCodes.KEY_V),
                    KeySpec("B", code = HidKeyCodes.KEY_B),
                    KeySpec("N", code = HidKeyCodes.KEY_N),
                    KeySpec("M", code = HidKeyCodes.KEY_M),
                    KeySpec(",", shiftLabel = "<", code = HidKeyCodes.KEY_COMMA, widthWeight = 0.95f),
                    KeySpec(".", shiftLabel = ">", code = HidKeyCodes.KEY_PERIOD, widthWeight = 0.95f),
                    KeySpec("/", shiftLabel = "?", code = HidKeyCodes.KEY_SLASH, widthWeight = 0.95f),
                    KeySpec("↑", code = HidKeyCodes.KEY_UP, repeatable = true),
                    KeySpec("Del", code = HidKeyCodes.KEY_DELETE, widthWeight = 1.7f, repeatable = true)
                )
            )

            if (hostOsPreset == HostOsPreset.MACOS) {
                // COMPACT macOS bottom row (sum = 14.5): Fn | Ctrl | Option | Command | ` | Space | Command | Arrows
                rows.add(
                    listOf(
                        KeySpec("Fn", code = -1, kind = KeyKind.FN, widthWeight = 1.1f),
                        KeySpec("Ctrl", code = HidKeyCodes.MOD_LEFT_CTRL, kind = KeyKind.MODIFIER, widthWeight = 1.15f),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_LEFT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.15f),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_LEFT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.25f),
                        KeySpec("`", shiftLabel = "~", code = HidKeyCodes.KEY_GRAVE, widthWeight = 0.95f),
                        KeySpec("Space", code = HidKeyCodes.KEY_SPACE, widthWeight = 4.85f, repeatable = true),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_RIGHT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.05f),
                        KeySpec("←", code = HidKeyCodes.KEY_LEFT, repeatable = true),
                        KeySpec("↓", code = HidKeyCodes.KEY_DOWN, repeatable = true),
                        KeySpec("→", code = HidKeyCodes.KEY_RIGHT, repeatable = true)
                    )
                )
            } else {
                // COMPACT Win/Linux bottom row (sum = 14.5): Ctrl | Win | Alt | ` | Space | Fn | Arrows
                rows.add(
                    listOf(
                        KeySpec("Ctrl", code = HidKeyCodes.MOD_LEFT_CTRL, kind = KeyKind.MODIFIER, widthWeight = 1.25f),
                        KeySpec(guiLabel, code = HidKeyCodes.MOD_LEFT_GUI, kind = KeyKind.MODIFIER, widthWeight = 1.15f),
                        KeySpec(altLabel, code = HidKeyCodes.MOD_LEFT_ALT, kind = KeyKind.MODIFIER, widthWeight = 1.15f),
                        KeySpec("`", shiftLabel = "~", code = HidKeyCodes.KEY_GRAVE, widthWeight = 0.95f),
                        KeySpec("Space", code = HidKeyCodes.KEY_SPACE, widthWeight = 5.9f, repeatable = true),
                        KeySpec("Fn", code = -1, kind = KeyKind.FN, widthWeight = 1.1f),
                        KeySpec("←", code = HidKeyCodes.KEY_LEFT, repeatable = true),
                        KeySpec("↓", code = HidKeyCodes.KEY_DOWN, repeatable = true),
                        KeySpec("→", code = HidKeyCodes.KEY_RIGHT, repeatable = true)
                    )
                )
            }
        }
    }

    companion object {
        private const val REPEAT_INITIAL_DELAY_MS = 380L
        private const val REPEAT_INTERVAL_MS = 55L
    }
}
