package com.airdeck.hid.util

import android.os.Build

/**
 * Hardware capability checks for Samsung S Pen Digitizer mode.
 */
object DeviceCapabilities {

    fun isSamsungDevice(
        manufacturer: String = Build.MANUFACTURER,
        brand: String = Build.BRAND
    ): Boolean {
        return manufacturer.equals("samsung", ignoreCase = true) ||
            brand.equals("samsung", ignoreCase = true)
    }

    fun isTabletModeSupported(): Boolean = isSamsungDevice()
}
