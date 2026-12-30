package com.airdeck.hid.hid

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Kotlin state & report builders for HID Keyboard, Mouse, Consumer Control, and Pointer math.
 */
class KeyboardReportState {
    var modifierMask: Int = 0
        private set

    private val activeKeys = LinkedHashSet<Int>(6)

    fun setModifierMask(mask: Int): Boolean {
        val masked = mask and 0xFF
        if (modifierMask == masked) return false
        modifierMask = masked
        return true
    }

    fun setKeyPressed(keyCode: Int, pressed: Boolean): Boolean {
        if (keyCode <= 0 || keyCode > 0x65) return false
        return if (pressed) {
            if (activeKeys.contains(keyCode)) {
                false
            } else {
                if (activeKeys.size >= 6) {
                    val oldest = activeKeys.first()
                    activeKeys.remove(oldest)
                }
                activeKeys.add(keyCode)
            }
        } else {
            activeKeys.remove(keyCode)
        }
    }

    fun activeKeyCount(): Int = activeKeys.size

    fun clear(): Boolean {
        val changed = modifierMask != 0 || activeKeys.isNotEmpty()
        modifierMask = 0
        activeKeys.clear()
        return changed
    }

    fun buildReport(): ByteArray {
        val report = ByteArray(8)
        report[0] = modifierMask.toByte()
        report[1] = 0
        var index = 2
        for (key in activeKeys) {
            if (index >= 8) break
            report[index++] = key.toByte()
        }
        return report
    }
}

class MouseReportState {
    var buttonsMask: Int = 0
        private set

    fun setButton(buttonMask: Int, pressed: Boolean): Boolean {
        val updated = if (pressed) {
            buttonsMask or (buttonMask and 0x1F)
        } else {
            buttonsMask and (buttonMask and 0x1F).inv()
        }
        if (updated == buttonsMask) return false
        buttonsMask = updated
        return true
    }

    fun clearButtons(): Boolean {
        if (buttonsMask == 0) return false
        buttonsMask = 0
        return true
    }

    fun buildReport(dx: Int = 0, dy: Int = 0, vWheel: Int = 0, hWheel: Int = 0): ByteArray {
        return byteArrayOf(
            (buttonsMask and 0x1F).toByte(),
            clampByteDelta(dx).toByte(),
            clampByteDelta(dy).toByte(),
            clampByteDelta(vWheel).toByte(),
            clampByteDelta(hWheel).toByte()
        )
    }

    companion object {
        fun clampByteDelta(value: Int): Int = value.coerceIn(-127, 127)
    }
}

fun buildConsumerReport(usageCode: Int): ByteArray {
    return byteArrayOf(
        (usageCode and 0xFF).toByte(),
        ((usageCode ushr 8) and 0xFF).toByte()
    )
}

data class IntDelta(val x: Int, val y: Int)

/**
 * Accumulates sub-pixel pointer and scroll deltas with optional acceleration curve
 * and splits large displacements into <=127 HID-safe chunks.
 */
class PointerAccumulator {
    private var remX = 0f
    private var remY = 0f
    private var remScrollV = 0f
    private var remScrollH = 0f

    fun accumulateMove(
        rawDx: Float,
        rawDy: Float,
        sensitivity: Float,
        accelerationEnabled: Boolean
    ): List<IntDelta> {
        val speed = hypot(rawDx, rawDy)
        val gain = if (accelerationEnabled) {
            val boost = min(speed * 0.032f, 1.45f)
            sensitivity * (1.0f + boost)
        } else {
            sensitivity
        }

        remX += rawDx * gain
        remY += rawDy * gain

        val totalDx = remX.roundToInt()
        val totalDy = remY.roundToInt()
        remX -= totalDx
        remY -= totalDy

        if (totalDx == 0 && totalDy == 0) return emptyList()
        return splitIntoHidSteps(totalDx, totalDy)
    }

    fun accumulateScroll(
        rawDx: Float,
        rawDy: Float,
        scrollSpeed: Float,
        naturalScroll: Boolean,
        pixelsPerNotch: Float = 26f
    ): IntDelta? {
        val sign = if (naturalScroll) 1f else -1f
        // Positive HID Wheel scrolls up; dragging finger down (+rawDy) with naturalScroll moves content down (wheel up +).
        remScrollV += (rawDy / pixelsPerNotch) * scrollSpeed * sign
        // Positive AC Pan scrolls right; dragging finger left (-rawDx) with naturalScroll reveals right content (pan +).
        remScrollH += (-rawDx / pixelsPerNotch) * scrollSpeed * sign

        val vWheel = remScrollV.toInt()
        val hWheel = remScrollH.toInt()
        remScrollV -= vWheel
        remScrollH -= hWheel

        if (vWheel == 0 && hWheel == 0) return null
        return IntDelta(
            x = MouseReportState.clampByteDelta(hWheel),
            y = MouseReportState.clampByteDelta(vWheel)
        )
    }

    fun reset() {
        remX = 0f
        remY = 0f
        remScrollV = 0f
        remScrollH = 0f
    }

    companion object {
        fun splitIntoHidSteps(totalX: Int, totalY: Int): List<IntDelta> {
            val steps = mutableListOf<IntDelta>()
            var rx = totalX
            var ry = totalY
            while (rx != 0 || ry != 0) {
                val stepX = rx.coerceIn(-127, 127)
                val stepY = ry.coerceIn(-127, 127)
                steps.add(IntDelta(stepX, stepY))
                rx -= stepX
                ry -= stepY
                if (abs(rx) == 0 && abs(ry) == 0) break
            }
            return steps
        }
    }
}


/**
 * Pure Kotlin builder for 9-byte HID Digitizer Pen reports (Report ID 4).
 */
object PenReportBuilder {
    const val MAX_COORD: Int = 32767
    const val MAX_PRESSURE: Int = 4095
    const val MAX_TILT_DEG: Int = 90

    const val FLAG_TIP: Int = 0x01
    const val FLAG_BARREL: Int = 0x02
    const val FLAG_ERASER: Int = 0x04
    const val FLAG_INVERT: Int = 0x08
    const val FLAG_IN_RANGE: Int = 0x10

    fun buildOutOfRangeReport(): ByteArray = ByteArray(9)

    /**
     * Windows Ink ignores Invert/Eraser bit flips while In-Range remains 1.
     * Emit an Out-Of-Range frame first, then Hover with the new Invert flag,
     * and finally Tip/Eraser Down if currently touching the screen.
     */
    fun buildInvertTransitionReports(
        tipDown: Boolean,
        barrel: Boolean,
        eraser: Boolean,
        normX: Float,
        normY: Float,
        pressure: Float,
        xTiltDeg: Int = 0,
        yTiltDeg: Int = 0
    ): List<ByteArray> {
        val reports = ArrayList<ByteArray>(3)
        reports.add(buildOutOfRangeReport())
        reports.add(
            buildPenReport(
                inRange = true,
                tipDown = false,
                barrel = barrel,
                eraser = eraser,
                normX = normX,
                normY = normY,
                pressure = 0f,
                xTiltDeg = xTiltDeg,
                yTiltDeg = yTiltDeg
            )
        )
        if (tipDown) {
            reports.add(
                buildPenReport(
                    inRange = true,
                    tipDown = true,
                    barrel = barrel,
                    eraser = eraser,
                    normX = normX,
                    normY = normY,
                    pressure = pressure,
                    xTiltDeg = xTiltDeg,
                    yTiltDeg = yTiltDeg
                )
            )
        }
        return reports
    }

    fun buildPenReport(
        inRange: Boolean,
        tipDown: Boolean,
        barrel: Boolean,
        eraser: Boolean,
        normX: Float,
        normY: Float,
        pressure: Float,
        xTiltDeg: Int = 0,
        yTiltDeg: Int = 0
    ): ByteArray {
        val clampedX = (normX.coerceIn(0f, 1f) * MAX_COORD).roundToInt().coerceIn(0, MAX_COORD)
        val clampedY = (normY.coerceIn(0f, 1f) * MAX_COORD).roundToInt().coerceIn(0, MAX_COORD)

        var flags = 0
        val pressureInt: Int
        if (inRange) {
            flags = flags or FLAG_IN_RANGE
            if (barrel) flags = flags or FLAG_BARREL
            if (eraser) {
                flags = flags or FLAG_INVERT
                if (tipDown) {
                    flags = flags or FLAG_ERASER
                }
            } else if (tipDown) {
                flags = flags or FLAG_TIP
            }
            pressureInt = if (tipDown) {
                (pressure.coerceIn(0f, 1f) * MAX_PRESSURE).roundToInt().coerceIn(0, MAX_PRESSURE)
            } else {
                0
            }
        } else {
            pressureInt = 0
        }

        val tiltX = if (inRange) xTiltDeg.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG) else 0
        val tiltY = if (inRange) yTiltDeg.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG) else 0

        return byteArrayOf(
            (flags and 0x1F).toByte(),
            (clampedX and 0xFF).toByte(),
            ((clampedX ushr 8) and 0xFF).toByte(),
            (clampedY and 0xFF).toByte(),
            ((clampedY ushr 8) and 0xFF).toByte(),
            (pressureInt and 0xFF).toByte(),
            ((pressureInt ushr 8) and 0xFF).toByte(),
            tiltX.toByte(),
            tiltY.toByte()
        )
    }

    /**
     * Converts Android MotionEvent AXIS_TILT (radians from perpendicular, 0..pi/2)
     * and AXIS_ORIENTATION (radians around Z axis, 0 at top/-Y) to HID X/Y Tilt degrees (-90..90).
     */
    fun tiltToXYDegrees(tiltRad: Float, orientationRad: Float): IntDelta {
        if (tiltRad <= 0.001f) return IntDelta(0, 0)
        val tiltDeg = (tiltRad * (180.0 / PI)).toFloat().coerceIn(0f, MAX_TILT_DEG.toFloat())
        val xDeg = (sin(orientationRad.toDouble()) * tiltDeg).roundToInt().coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        val yDeg = (-cos(orientationRad.toDouble()) * tiltDeg).roundToInt().coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        return IntDelta(xDeg, yDeg)
    }

    fun rotateNormalizedCoords(x: Float, y: Float, degrees: Int): Pair<Float, Float> {
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        return when (((degrees % 360) + 360) % 360) {
            90 -> (1f - cy) to cx
            180 -> (1f - cx) to (1f - cy)
            270 -> cy to (1f - cx)
            else -> cx to cy
        }
    }

    fun rotateTiltDegrees(xTilt: Int, yTilt: Int, degrees: Int): IntDelta {
        val raw = when (((degrees % 360) + 360) % 360) {
            90 -> IntDelta(-yTilt, xTilt)
            180 -> IntDelta(-xTilt, -yTilt)
            270 -> IntDelta(yTilt, -xTilt)
            else -> IntDelta(xTilt, yTilt)
        }
        return IntDelta(
            raw.x.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG),
            raw.y.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        )
    }
}


/**
 * Parses host-sent Keyboard LED Output report bytes across Windows / Linux / Android BT HID stacks.
 */
fun parseKeyboardLedMask(reportId: Int, data: ByteArray?): Int? {
    if (data == null || data.isEmpty()) return null
    return when (reportId) {
        HidDescriptor.REPORT_ID_KEYBOARD -> {
            if (data.size >= 2 && (data[0].toInt() and 0xFF) == HidDescriptor.REPORT_ID_KEYBOARD) {
                data[1].toInt() and 0xFF
            } else {
                data[0].toInt() and 0xFF
            }
        }
        0 -> {
            if (data.size >= 2 && (data[0].toInt() and 0xFF) == HidDescriptor.REPORT_ID_KEYBOARD) {
                data[1].toInt() and 0xFF
            } else if (data.size == 1) {
                data[0].toInt() and 0xFF
            } else {
                null
            }
        }
        else -> null
    }
}
