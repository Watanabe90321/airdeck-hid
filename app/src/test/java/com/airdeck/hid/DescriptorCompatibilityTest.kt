package com.airdeck.hid

import com.airdeck.hid.hid.HidDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DescriptorCompatibilityTest {
    @Test fun samsungServiceFitsKnownWorkingSdpBudget() {
        assertTrue(HidDescriptor.DESCRIPTOR.size <= 246)
    }

    @Test fun globalStateProducesExpectedWireSizesForBothVariants() {
        for (pen in listOf(false, true)) {
            val data = HidDescriptor.forDevice(pen)
            val input = mutableMapOf<Int, Int>()
            val output = mutableMapOf<Int, Int>()
            var id = 0
            var size = 0
            var count = 0
            var i = 0
            while (i < data.size) {
                val item = data[i++].toInt() and 255
                val length = when (val n = item and 3) { 3 -> 4; else -> n }
                var value = 0
                repeat(length) { value = value or ((data[i++].toInt() and 255) shl (8 * it)) }
                when (item and 0xfc) {
                    0x84 -> id = value
                    0x74 -> size = value
                    0x94 -> count = value
                    0x80 -> input[id] = (input[id] ?: 0) + size * count
                    0x90 -> output[id] = (output[id] ?: 0) + size * count
                }
            }
            val expected = mutableMapOf(1 to 64, 2 to 40, 3 to 16)
            if (pen) expected[4] = 72
            assertEquals(expected, input)
            assertEquals(mapOf(1 to 8), output)
        }
    }
}
