package com.airdeck.hid.ui.views

import kotlin.math.min

data class GridRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class KeyboardGridResult(
    val keyRects: List<List<GridRect>>,
    val deckFrame: GridRect,
    val pitch: Float,
    val cornerRadius: Float
)

/**
 * Pure pitch-based square-key keyboard layout calculator.
 * Guarantees that every 1.0u key has exact 1:1 square dimensions (width == height)
 * and every row aligns identically on both left and right edges across all device
 * aspect ratios (wide phones, 16:10 tablets, 4:3 foldables, and portrait screens).
 */
object KeyboardGridGeometry {

    fun computeSquareKeyGrid(
        viewWidth: Float,
        viewHeight: Float,
        rowKeyWeights: List<List<Float>>,
        density: Float,
        maxVerticalStretchRatio: Float = 1.0f
    ): KeyboardGridResult {
        if (viewWidth <= 0f || viewHeight <= 0f || rowKeyWeights.isEmpty()) {
            val zero = GridRect(0f, 0f, 0f, 0f)
            return KeyboardGridResult(emptyList(), zero, 0f, 0f)
        }

        val maxWUnits = rowKeyWeights.maxOf { row -> row.sum() }.coerceAtLeast(1f)
        val totalHUnits = rowKeyWeights.size.toFloat()

        val outerMargin = 6f * density
        val innerPad = 5f * density
        val totalInset = outerMargin + innerPad

        val availW = (viewWidth - totalInset * 2f).coerceAtLeast(1f)
        val availH = (viewHeight - totalInset * 2f).coerceAtLeast(1f)

        val pitchX = (availW / maxWUnits).coerceAtLeast(1f)
        val availPitchY = (availH / totalHUnits).coerceAtLeast(1f)
        val stretchCap = maxVerticalStretchRatio.coerceAtLeast(1f)
        val unitPitchX = min(pitchX, availPitchY).coerceAtLeast(1f)
        val unitPitchY = if (pitchX < availPitchY && stretchCap > 1f) {
            min(availPitchY, pitchX * stretchCap)
        } else {
            unitPitchX
        }
        val basePitch = min(unitPitchX, unitPitchY)
        val gap = (basePitch * 0.085f).coerceIn(2f * density, 5.5f * density).coerceAtMost(basePitch * 0.3f)

        val blockW = (maxWUnits * unitPitchX - gap).coerceAtLeast(1f)
        val blockH = (totalHUnits * unitPitchY - gap).coerceAtLeast(1f)
        val keyH = (unitPitchY - gap).coerceAtLeast(1f)

        val startX = (viewWidth - blockW) * 0.5f
        val verticalHeadroom = viewHeight - (blockH + totalInset * 2f)
        val startY = if (verticalHeadroom > 24f * density) {
            // Anchor toward bottom on tall screens (tablets & portrait phones) for thumb reach
            (viewHeight - totalInset - blockH).coerceAtLeast(totalInset)
        } else {
            (viewHeight - blockH) * 0.5f
        }

        val rowsOut = ArrayList<List<GridRect>>(rowKeyWeights.size)
        for (r in rowKeyWeights.indices) {
            val row = rowKeyWeights[r]
            val rowTop = startY + r * unitPitchY
            val rowBottom = rowTop + keyH
            var cursorX = startX
            val rowRects = ArrayList<GridRect>(row.size)
            for (weight in row) {
                val keyW = (weight * unitPitchX - gap).coerceAtLeast(1f)
                rowRects.add(GridRect(cursorX, rowTop, cursorX + keyW, rowBottom))
                cursorX += weight * unitPitchX
            }
            rowsOut.add(rowRects)
        }

        val deckFrame = GridRect(
            left = (startX - innerPad).coerceAtLeast(2f * density),
            top = (startY - innerPad).coerceAtLeast(2f * density),
            right = (startX + blockW + innerPad).coerceAtMost(viewWidth - 2f * density),
            bottom = (startY + blockH + innerPad).coerceAtMost(viewHeight - 2f * density)
        )
        val cornerRadius = (basePitch * 0.16f).coerceIn(4f * density, 10f * density)

        return KeyboardGridResult(
            keyRects = rowsOut,
            deckFrame = deckFrame,
            pitch = basePitch,
            cornerRadius = cornerRadius
        )
    }
}
