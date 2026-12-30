package com.airdeck.hid

import com.airdeck.hid.hid.HidDescriptor
import com.airdeck.hid.hid.HidKeyCodes
import com.airdeck.hid.hid.KeyboardReportState
import com.airdeck.hid.hid.MouseReportState
import com.airdeck.hid.hid.PenReportBuilder
import com.airdeck.hid.hid.PointerAccumulator
import com.airdeck.hid.hid.buildConsumerReport
import com.airdeck.hid.hid.parseKeyboardLedMask
import com.airdeck.hid.ui.views.DrawingTabletView
import com.airdeck.hid.ui.views.KeyboardGridGeometry
import com.airdeck.hid.util.DeviceCapabilities
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidProtocolTest {

    @Test
    fun descriptorHasValidReportIdsAndBalancedCollections() {
        verifyDescriptor(HidDescriptor.DESCRIPTOR_BASIC, listOf(1, 2, 3), 4)
        verifyDescriptor(HidDescriptor.DESCRIPTOR, listOf(1, 2, 3, 4), 6)
        assertArrayEquals(HidDescriptor.DESCRIPTOR_BASIC, HidDescriptor.forDevice(includePen = false))
        assertArrayEquals(HidDescriptor.DESCRIPTOR, HidDescriptor.forDevice(includePen = true))
    }

    private fun verifyDescriptor(desc: ByteArray, expectedReportIds: List<Int>, expectedCollections: Int) {
        assertTrue("Descriptor should not be empty", desc.size > 100)

        val reportIds = mutableListOf<Int>()
        var openCollections = 0
        var closeCollections = 0

        var i = 0
        while (i < desc.size) {
            val tag = desc[i].toInt() and 0xFF
            if (tag == 0x85 && i + 1 < desc.size) {
                reportIds.add(desc[i + 1].toInt() and 0xFF)
            }
            if (tag == 0xA1) openCollections++
            if (tag == 0xC0) closeCollections++
            i++
        }

        assertEquals(expectedReportIds, reportIds)
        assertEquals("Collections must be balanced", openCollections, closeCollections)
        assertEquals(expectedCollections, openCollections)
    }

    @Test
    fun keyboardReportStateHandlesModifiersAndSixKeyRollover() {
        val kb = KeyboardReportState()
        assertTrue(kb.setModifierMask(HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_SHIFT))
        assertFalse(kb.setModifierMask(HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_SHIFT))

        val keys = listOf(
            HidKeyCodes.KEY_A,
            HidKeyCodes.KEY_B,
            HidKeyCodes.KEY_C,
            HidKeyCodes.KEY_D,
            HidKeyCodes.KEY_E,
            HidKeyCodes.KEY_F
        )
        keys.forEach { assertTrue(kb.setKeyPressed(it, true)) }
        assertEquals(6, kb.activeKeyCount())

        // 7th key replaces oldest (KEY_A)
        assertTrue(kb.setKeyPressed(HidKeyCodes.KEY_G, true))
        assertEquals(6, kb.activeKeyCount())

        val report = kb.buildReport()
        assertEquals(8, report.size)
        assertEquals((HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_SHIFT).toByte(), report[0])
        assertEquals(0.toByte(), report[1])
        assertEquals(HidKeyCodes.KEY_B.toByte(), report[2])
        assertEquals(HidKeyCodes.KEY_G.toByte(), report[7])

        assertTrue(kb.setKeyPressed(HidKeyCodes.KEY_G, false))
        assertEquals(5, kb.activeKeyCount())

        assertTrue(kb.clear())
        assertArrayEquals(ByteArray(8), kb.buildReport())
        assertFalse(kb.clear())
    }

    @Test
    fun mouseReportStateClampsDeltasAndManagesButtons() {
        val mouse = MouseReportState()
        assertTrue(mouse.setButton(HidKeyCodes.MOUSE_LEFT, true))
        assertTrue(mouse.setButton(HidKeyCodes.MOUSE_RIGHT, true))
        assertFalse(mouse.setButton(HidKeyCodes.MOUSE_LEFT, true))

        val report = mouse.buildReport(dx = 220, dy = -300, vWheel = 140, hWheel = -150)
        assertEquals(5, report.size)
        assertEquals((HidKeyCodes.MOUSE_LEFT or HidKeyCodes.MOUSE_RIGHT).toByte(), report[0])
        assertEquals(127.toByte(), report[1])
        assertEquals((-127).toByte(), report[2])
        assertEquals(127.toByte(), report[3])
        assertEquals((-127).toByte(), report[4])

        assertTrue(mouse.clearButtons())
        assertEquals(0.toByte(), mouse.buildReport()[0])
    }

    @Test
    fun consumerReportEncodesLittleEndian() {
        val play = buildConsumerReport(HidKeyCodes.CONSUMER_PLAY_PAUSE) // 0x00CD
        assertArrayEquals(byteArrayOf(0xCD.toByte(), 0x00), play)

        val acBack = buildConsumerReport(HidKeyCodes.CONSUMER_AC_BACK) // 0x0224
        assertArrayEquals(byteArrayOf(0x24.toByte(), 0x02), acBack)

        val release = buildConsumerReport(HidKeyCodes.CONSUMER_RELEASE)
        assertArrayEquals(byteArrayOf(0x00, 0x00), release)
    }

    @Test
    fun charToHidMapsAsciiCorrectlyAndRejectsNonAscii() {
        assertEquals(0 to HidKeyCodes.KEY_A, HidKeyCodes.charToHid('a'))
        assertEquals(HidKeyCodes.MOD_LEFT_SHIFT to HidKeyCodes.KEY_Z, HidKeyCodes.charToHid('Z'))
        assertEquals(0 to HidKeyCodes.KEY_0, HidKeyCodes.charToHid('0'))
        assertEquals(HidKeyCodes.MOD_LEFT_SHIFT to HidKeyCodes.KEY_1, HidKeyCodes.charToHid('!'))
        assertEquals(0 to HidKeyCodes.KEY_ENTER, HidKeyCodes.charToHid('\n'))
        assertEquals(0 to HidKeyCodes.KEY_TAB, HidKeyCodes.charToHid('\t'))
        assertEquals(0 to HidKeyCodes.KEY_SPACE, HidKeyCodes.charToHid(' '))
        assertNull(HidKeyCodes.charToHid('中'))
    }

    @Test
    fun pointerAccumulatorPreservesFractionsSplitsLargeStepsAndHandlesScrollDirection() {
        val acc = PointerAccumulator()

        // Fractional movements accumulate until >= 0.5 px
        assertTrue(acc.accumulateMove(0.2f, 0.0f, sensitivity = 1.0f, accelerationEnabled = false).isEmpty())
        val moved = acc.accumulateMove(0.4f, 0.0f, sensitivity = 1.0f, accelerationEnabled = false)
        assertEquals(1, moved.size)
        assertEquals(1, moved[0].x)

        // Large displacement splits into <= 127 steps summing to exact total
        acc.reset()
        val big = acc.accumulateMove(300f, -200f, sensitivity = 1.0f, accelerationEnabled = false)
        assertTrue(big.size >= 3)
        assertEquals(300, big.sumOf { it.x })
        assertEquals(-200, big.sumOf { it.y })
        big.forEach { step ->
            assertTrue(step.x in -127..127)
            assertTrue(step.y in -127..127)
        }

        // Natural scroll vs classic scroll sign inversion
        acc.reset()
        val nat = acc.accumulateScroll(0f, 30f, scrollSpeed = 1.0f, naturalScroll = true, pixelsPerNotch = 20f)
        assertNotNull(nat)
        assertEquals(1, nat!!.y)

        acc.reset()
        val classic = acc.accumulateScroll(0f, 30f, scrollSpeed = 1.0f, naturalScroll = false, pixelsPerNotch = 20f)
        assertNotNull(classic)
        assertEquals(-1, classic!!.y)
    }


    @Test
    fun penReportBuilderEncodesHoverDrawingEraserAndOutOfRange() {
        // Hover at center: InRange=1, Tip=0, Pressure=0
        val hover = PenReportBuilder.buildPenReport(
            inRange = true,
            tipDown = false,
            barrel = false,
            eraser = false,
            normX = 0.5f,
            normY = 0.5f,
            pressure = 0.8f
        )
        assertEquals(9, hover.size)
        assertEquals(PenReportBuilder.FLAG_IN_RANGE.toByte(), hover[0])
        assertEquals(0.toByte(), hover[5])
        assertEquals(0.toByte(), hover[6])

        // Full pressure drawing with barrel button at max coordinates + tilt
        val draw = PenReportBuilder.buildPenReport(
            inRange = true,
            tipDown = true,
            barrel = true,
            eraser = false,
            normX = 1.5f,
            normY = -0.2f,
            pressure = 1.0f,
            xTiltDeg = 45,
            yTiltDeg = -30
        )
        assertEquals(
            (PenReportBuilder.FLAG_IN_RANGE or PenReportBuilder.FLAG_TIP or PenReportBuilder.FLAG_BARREL).toByte(),
            draw[0]
        )
        assertEquals(0xFF.toByte(), draw[1]) // 32767 low byte
        assertEquals(0x7F.toByte(), draw[2]) // 32767 high byte
        assertEquals(0x00.toByte(), draw[3]) // 0 clamped
        assertEquals(0x00.toByte(), draw[4])
        assertEquals(0xFF.toByte(), draw[5]) // 4095 low byte
        assertEquals(0x0F.toByte(), draw[6]) // 4095 high byte
        assertEquals(45.toByte(), draw[7])
        assertEquals((-30).toByte(), draw[8])

        // Eraser touch: Invert + Eraser + InRange (Tip=0)
        val erase = PenReportBuilder.buildPenReport(
            inRange = true,
            tipDown = true,
            barrel = false,
            eraser = true,
            normX = 0.25f,
            normY = 0.75f,
            pressure = 0.5f
        )
        assertEquals(
            (PenReportBuilder.FLAG_IN_RANGE or PenReportBuilder.FLAG_INVERT or PenReportBuilder.FLAG_ERASER).toByte(),
            erase[0]
        )

        // Out of range clears all flags, pressure, and tilt
        val leave = PenReportBuilder.buildPenReport(
            inRange = false,
            tipDown = true,
            barrel = true,
            eraser = true,
            normX = 0.5f,
            normY = 0.5f,
            pressure = 1.0f,
            xTiltDeg = 20,
            yTiltDeg = -10
        )
        assertEquals(0.toByte(), leave[0])
        assertEquals(0.toByte(), leave[5])
        assertEquals(0.toByte(), leave[7])
        assertEquals(0.toByte(), leave[8])
    }

    @Test
    fun penTiltConversionAndSamsungDetectionWork() {
        val zeroTilt = PenReportBuilder.tiltToXYDegrees(0f, 0f)
        assertEquals(0, zeroTilt.x)
        assertEquals(0, zeroTilt.y)

        val rightTilt = PenReportBuilder.tiltToXYDegrees((Math.PI / 4.0).toFloat(), (Math.PI / 2.0).toFloat())
        assertTrue(rightTilt.x in 44..46)
        assertTrue(rightTilt.y in -1..1)

        assertTrue(DeviceCapabilities.isSamsungDevice("samsung", "samsung"))
        assertTrue(DeviceCapabilities.isSamsungDevice("Samsung", "SM-N9860"))
        assertFalse(DeviceCapabilities.isSamsungDevice("Google", "google"))
        assertFalse(DeviceCapabilities.isSamsungDevice("Xiaomi", "Redmi"))
    }

    @Test
    fun parseKeyboardLedMaskHandlesAllHostReportFormats() {
        assertEquals(0x02, parseKeyboardLedMask(1, byteArrayOf(0x02)))
        assertEquals(0x03, parseKeyboardLedMask(1, byteArrayOf(0x01, 0x03)))
        assertEquals(0x02, parseKeyboardLedMask(0, byteArrayOf(0x01, 0x02)))
        assertEquals(0x05, parseKeyboardLedMask(0, byteArrayOf(0x05)))
        assertNull(parseKeyboardLedMask(2, byteArrayOf(0x01)))
        assertNull(parseKeyboardLedMask(1, byteArrayOf()))
        assertNull(parseKeyboardLedMask(1, null))
    }

    @Test
    fun penRotationTransformsCoordinatesAndTiltAccurately() {
        val (x0, y0) = PenReportBuilder.rotateNormalizedCoords(0.2f, 0.8f, 0)
        assertEquals(0.2f, x0, 0.0001f)
        assertEquals(0.8f, y0, 0.0001f)

        val (x90, y90) = PenReportBuilder.rotateNormalizedCoords(0.2f, 0.8f, 90)
        assertEquals(0.2f, x90, 0.0001f)
        assertEquals(0.2f, y90, 0.0001f)

        val (x180, y180) = PenReportBuilder.rotateNormalizedCoords(0.2f, 0.8f, 180)
        assertEquals(0.8f, x180, 0.0001f)
        assertEquals(0.2f, y180, 0.0001f)

        val (x270, y270) = PenReportBuilder.rotateNormalizedCoords(0.2f, 0.8f, 270)
        assertEquals(0.8f, x270, 0.0001f)
        assertEquals(0.8f, y270, 0.0001f)

        val t90 = PenReportBuilder.rotateTiltDegrees(15, -30, 90)
        assertEquals(30, t90.x)
        assertEquals(15, t90.y)

        val t270 = PenReportBuilder.rotateTiltDegrees(15, -30, 270)
        assertEquals(-30, t270.x)
        assertEquals(-15, t270.y)
    }

    @Test
    fun keyboardGridGuaranteesSquareKeysAcrossAllAspectRatios() {
        val fullWeights = listOf(
            listOf(1.2f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.3f, 1.5f),
            listOf(1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 2.0f, 1.0f),
            listOf(1.5f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.5f, 1.0f),
            listOf(1.75f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 2.25f, 1.0f),
            listOf(2.25f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.75f, 1f, 1f),
            listOf(1.35f, 1.25f, 1.25f, 6.15f, 1f, 1f, 1f, 1f, 1f, 1f)
        )
        val compactWeights = listOf(
            listOf(1.0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.9f, 0.9f, 1.7f),
            listOf(1.4f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.0f, 1.0f, 1.1f),
            listOf(1.65f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.85f),
            listOf(1.95f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.95f, 0.95f, 0.95f, 1f, 1.7f),
            listOf(1.25f, 1.15f, 1.15f, 0.95f, 5.9f, 1.1f, 1f, 1f, 1f)
        )

        val profiles = listOf(
            Triple(2200f, 900f, fullWeights),    // Wide landscape phone
            Triple(2560f, 1450f, fullWeights),   // 16:10 tablet landscape
            Triple(2100f, 1500f, fullWeights),   // 4:3 foldable / tablet
            Triple(1600f, 2300f, fullWeights),   // Portrait tablet
            Triple(1080f, 1900f, compactWeights) // Portrait phone
        )

        val density = 3.0f
        for ((w, h, weights) in profiles) {
            val grid = KeyboardGridGeometry.computeSquareKeyGrid(w, h, weights, density)
            assertEquals(weights.size, grid.keyRects.size)

            val expectedLeft = grid.keyRects[0].first().left
            val expectedRight = grid.keyRects[0].last().right

            for (r in weights.indices) {
                val rowWeights = weights[r]
                val rowRects = grid.keyRects[r]
                assertEquals(expectedLeft, rowRects.first().left, 0.01f)
                assertEquals(expectedRight, rowRects.last().right, 0.01f)

                for (c in rowWeights.indices) {
                    val rect = rowRects[c]
                    assertTrue(rect.left >= 0f && rect.right <= w)
                    assertTrue(rect.top >= 0f && rect.bottom <= h)
                    if (rowWeights[c] == 1.0f) {
                        assertEquals(
                            "1u key must be square for ${w}x${h} at row=$r col=$c",
                            rect.height,
                            rect.width,
                            0.01f
                        )
                    }
                }
            }
        }
    }

    @Test
    fun penInvertTransitionBuildsWindowsInkCompliantSequence() {
        // Hover switch into eraser: OutOfRange -> Hover(InRange + Invert)
        val hoverSeq = PenReportBuilder.buildInvertTransitionReports(
            tipDown = false,
            barrel = false,
            eraser = true,
            normX = 0.5f,
            normY = 0.5f,
            pressure = 0f
        )
        assertEquals(2, hoverSeq.size)
        assertEquals(0, hoverSeq[0][0].toInt() and 0xFF)
        assertEquals(
            PenReportBuilder.FLAG_IN_RANGE or PenReportBuilder.FLAG_INVERT,
            hoverSeq[1][0].toInt() and 0xFF
        )

        // Touch switch into eraser: OutOfRange -> Hover(InRange + Invert) -> EraserDown(InRange + Invert + Eraser + pressure)
        val touchSeq = PenReportBuilder.buildInvertTransitionReports(
            tipDown = true,
            barrel = false,
            eraser = true,
            normX = 0.5f,
            normY = 0.5f,
            pressure = 1.0f
        )
        assertEquals(3, touchSeq.size)
        assertEquals(0, touchSeq[0][0].toInt() and 0xFF)
        assertEquals(
            PenReportBuilder.FLAG_IN_RANGE or PenReportBuilder.FLAG_INVERT,
            touchSeq[1][0].toInt() and 0xFF
        )
        assertEquals(0, touchSeq[1][5].toInt() and 0xFF)
        assertEquals(
            PenReportBuilder.FLAG_IN_RANGE or PenReportBuilder.FLAG_INVERT or PenReportBuilder.FLAG_ERASER,
            touchSeq[2][0].toInt() and 0xFF
        )
        assertEquals(0xFF, touchSeq[2][5].toInt() and 0xFF)
        assertEquals(0x0F, touchSeq[2][6].toInt() and 0xFF)
    }

    @Test
    fun tabletRailVerticalBoundsNeverExceedActiveArea() {
        // 1. Phone landscape: active area fills nearly full height; rail fits strictly inside [top, bottom]
        val (top1, h1) = DrawingTabletView.computeRailVerticalBounds(
            activeTop = 6.3f,
            activeBottom = 942.7f,
            maxHeightPx = 1242f
        )
        assertTrue(top1 >= 6.3f)
        assertTrue(top1 + h1 <= 942.7f)
        assertEquals(7, top1)
        assertEquals(935, h1)

        // 2. Large tablet: active area taller than maxHeightPx -> capped and vertically centered inside active rect
        val (top2, h2) = DrawingTabletView.computeRailVerticalBounds(
            activeTop = 120.4f,
            activeBottom = 1480.2f,
            maxHeightPx = 1000f
        )
        assertEquals(1000, h2)
        assertTrue(top2 >= 120.4f)
        assertTrue(top2 + h2 <= 1480.2f)
        assertEquals(300, top2)

        // 3. Narrow/fractional active area: strictly inside fractional edges without rounding overflow
        val (top3, h3) = DrawingTabletView.computeRailVerticalBounds(
            activeTop = 200.8f,
            activeBottom = 420.1f,
            maxHeightPx = 1000f
        )
        assertTrue(top3 >= 200.8f)
        assertTrue(top3 + h3 <= 420.1f)
        assertEquals(201, top3)
        assertEquals(219, h3)

        // 4. Single-column phone rail: viewport strictly inside [activeTop, activeBottom], buttons elongated to minBtn
        val phoneSingle = DrawingTabletView.computeSingleColumnRailMetrics(
            activeTop = 6.3f,
            activeBottom = 942.7f,
            buttonCount = 9,
            gapPx = 12,
            minButtonHeightPx = 138
        )
        assertTrue(phoneSingle.topMarginPx >= 6.3f)
        assertTrue(phoneSingle.topMarginPx + phoneSingle.viewportHeightPx <= 942.7f)
        assertEquals(138, phoneSingle.buttonHeightPx)

        // 5. Single-column tablet rail: tall active area stretches all 9 buttons evenly to fill full height
        val tabletSingle = DrawingTabletView.computeSingleColumnRailMetrics(
            activeTop = 120.4f,
            activeBottom = 1820.2f,
            buttonCount = 9,
            gapPx = 12,
            minButtonHeightPx = 138
        )
        assertTrue(tabletSingle.topMarginPx >= 120.4f)
        assertTrue(tabletSingle.topMarginPx + tabletSingle.viewportHeightPx <= 1820.2f)
        assertTrue(tabletSingle.buttonHeightPx > 138)
    }

    @Test
    fun splitKeyboardOnLongPhoneAllowsComfortVerticalStretch() {
        val compactWeights = listOf(
            listOf(1.0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.9f, 0.9f, 1.7f),
            listOf(1.4f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.0f, 1.0f, 1.1f),
            listOf(1.65f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.85f),
            listOf(1.95f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.95f, 0.95f, 0.95f, 1f, 1.7f),
            listOf(1.25f, 1.15f, 1.15f, 0.95f, 5.9f, 1.1f, 1f, 1f, 1f)
        )
        val fullWeights = listOf(
            listOf(1.2f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.3f, 1.5f),
            listOf(1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 2.0f, 1.0f),
            listOf(1.5f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.5f, 1.0f),
            listOf(1.75f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 2.25f, 1.0f),
            listOf(2.25f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.75f, 1f, 1f),
            listOf(1.35f, 1.25f, 1.25f, 6.15f, 1f, 1f, 1f, 1f, 1f, 1f)
        )

        // 1. Long phone horizontal split: keys stretch vertically above 1:1 square for thumb comfort
        val phoneW = 1650f
        val phoneH = 960f
        val phoneGrid = KeyboardGridGeometry.computeSquareKeyGrid(
            viewWidth = phoneW,
            viewHeight = phoneH,
            rowKeyWeights = compactWeights,
            density = 3.0f,
            maxVerticalStretchRatio = 1.75f
        )
        val expectedLeft = phoneGrid.keyRects[0].first().left
        val expectedRight = phoneGrid.keyRects[0].last().right
        for (r in compactWeights.indices) {
            assertEquals(expectedLeft, phoneGrid.keyRects[r].first().left, 0.01f)
            assertEquals(expectedRight, phoneGrid.keyRects[r].last().right, 0.01f)
            for (c in compactWeights[r].indices) {
                val rect = phoneGrid.keyRects[r][c]
                assertTrue(rect.left >= 0f && rect.right <= phoneW)
                assertTrue(rect.top >= 0f && rect.bottom <= phoneH)
                if (compactWeights[r][c] == 1.0f) {
                    assertTrue(rect.height > rect.width)
                    assertTrue(rect.height / rect.width <= 1.85f)
                }
            }
        }

        // 2. Tablet vertical split: 1.0f keeps 1u keys exact squares
        val tabletGrid = KeyboardGridGeometry.computeSquareKeyGrid(
            viewWidth = 2560f,
            viewHeight = 780f,
            rowKeyWeights = fullWeights,
            density = 2.5f,
            maxVerticalStretchRatio = 1.0f
        )
        for (r in fullWeights.indices) {
            for (c in fullWeights[r].indices) {
                if (fullWeights[r][c] == 1.0f) {
                    val rect = tabletGrid.keyRects[r][c]
                    assertEquals(rect.height, rect.width, 0.01f)
                }
            }
        }
    }
}
