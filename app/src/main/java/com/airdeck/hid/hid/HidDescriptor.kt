package com.airdeck.hid.hid

/**
 * Composite USB/Bluetooth HID Report Descriptor supporting:
 * - Report ID 1: Standard 6-key rollover Keyboard + LED Output report
 * - Report ID 2: 5-button Mouse + X/Y + Vertical Wheel + Horizontal AC Pan
 * - Report ID 3: Consumer Control (Media, Volume, Brightness, Browser Nav)
 * - Report ID 4: Digitizer Pen (Hover In-Range, 16-bit X/Y, 4096-level Pressure, Tilt)
 */
object HidDescriptor {
    const val REPORT_ID_KEYBOARD: Int = 1
    const val REPORT_ID_MOUSE: Int = 2
    const val REPORT_ID_CONSUMER: Int = 3
    const val REPORT_ID_PEN: Int = 4

    const val SDP_NAME: String = "AirDeck HID"
    const val SDP_DESCRIPTION: String = "Bluetooth Touchpad, Keyboard & Stylus"
    const val SDP_PROVIDER: String = "AirDeck"

    val DESCRIPTOR_BASIC: ByteArray = byteArrayOf(
        // ========================
        // Report ID 1: Keyboard
        // ========================
        0x05.toByte(), 0x01.toByte(),       // Usage Page (Generic Desktop)
        0x09.toByte(), 0x06.toByte(),       // Usage (Keyboard)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x01.toByte(),       //   Report ID (1)
        0x05.toByte(), 0x07.toByte(),       //   Usage Page (Keyboard/Keypad)
        0x19.toByte(), 0xE0.toByte(),       //   Usage Minimum (Left Control)
        0x29.toByte(), 0xE7.toByte(),       //   Usage Maximum (Right GUI)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(),       //   Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(),       //   Report Size (1)
        0x95.toByte(), 0x08.toByte(),       //   Report Count (8)
        0x81.toByte(), 0x02.toByte(),       //   Input (Data, Variable, Absolute) - Modifier Byte
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x81.toByte(), 0x01.toByte(),       //   Input (Constant) - Reserved Byte
        0x95.toByte(), 0x05.toByte(),       //   Report Count (5)
        0x75.toByte(), 0x01.toByte(),       //   Report Size (1)
        0x05.toByte(), 0x08.toByte(),       //   Usage Page (LEDs)
        0x19.toByte(), 0x01.toByte(),       //   Usage Minimum (Num Lock)
        0x29.toByte(), 0x05.toByte(),       //   Usage Maximum (Kana)
        0x91.toByte(), 0x02.toByte(),       //   Output (Data, Variable, Absolute) - LED Report
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x75.toByte(), 0x03.toByte(),       //   Report Size (3)
        0x91.toByte(), 0x01.toByte(),       //   Output (Constant) - LED Padding
        0x95.toByte(), 0x06.toByte(),       //   Report Count (6)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x25.toByte(), 0x65.toByte(),       //   Logical Maximum (101)
        0x05.toByte(), 0x07.toByte(),       //   Usage Page (Keyboard/Keypad)
        0x19.toByte(), 0x00.toByte(),       //   Usage Minimum (0)
        0x29.toByte(), 0x65.toByte(),       //   Usage Maximum (101)
        0x81.toByte(), 0x00.toByte(),       //   Input (Data, Array) - Key Array (6 bytes)
        0xC0.toByte(),                      // End Collection

        // ========================
        // Report ID 2: Mouse
        // ========================
        0x05.toByte(), 0x01.toByte(),       // Usage Page (Generic Desktop)
        0x09.toByte(), 0x02.toByte(),       // Usage (Mouse)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x02.toByte(),       //   Report ID (2)
        0x09.toByte(), 0x01.toByte(),       //   Usage (Pointer)
        0xA1.toByte(), 0x00.toByte(),       //   Collection (Physical)
        0x05.toByte(), 0x09.toByte(),       //     Usage Page (Button)
        0x19.toByte(), 0x01.toByte(),       //     Usage Minimum (Button 1)
        0x29.toByte(), 0x05.toByte(),       //     Usage Maximum (Button 5)
        0x25.toByte(), 0x01.toByte(),       //     Logical Maximum (1)
        0x95.toByte(), 0x05.toByte(),       //     Report Count (5)
        0x75.toByte(), 0x01.toByte(),       //     Report Size (1)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Variable, Absolute) - 5 Buttons
        0x95.toByte(), 0x01.toByte(),       //     Report Count (1)
        0x75.toByte(), 0x03.toByte(),       //     Report Size (3)
        0x81.toByte(), 0x01.toByte(),       //     Input (Constant) - 3-bit Padding
        0x05.toByte(), 0x01.toByte(),       //     Usage Page (Generic Desktop)
        0x09.toByte(), 0x30.toByte(),       //     Usage (X)
        0x09.toByte(), 0x31.toByte(),       //     Usage (Y)
        0x09.toByte(), 0x38.toByte(),       //     Usage (Wheel)
        0x15.toByte(), 0x81.toByte(),       //     Logical Minimum (-127)
        0x25.toByte(), 0x7F.toByte(),       //     Logical Maximum (127)
        0x75.toByte(), 0x08.toByte(),       //     Report Size (8)
        0x95.toByte(), 0x03.toByte(),       //     Report Count (3)
        0x81.toByte(), 0x06.toByte(),       //     Input (Data, Variable, Relative) - X, Y, Wheel
        0x05.toByte(), 0x0C.toByte(),       //     Usage Page (Consumer)
        0x0A.toByte(), 0x38.toByte(), 0x02.toByte(), // Usage (AC Pan)
        0x95.toByte(), 0x01.toByte(),       //     Report Count (1)
        0x81.toByte(), 0x06.toByte(),       //     Input (Data, Variable, Relative) - H-Scroll
        0xC0.toByte(),                      //   End Collection (Physical)
        0xC0.toByte(),                      // End Collection (Application)

        // ========================
        // Report ID 3: Consumer Control
        // ========================
        0x09.toByte(), 0x01.toByte(),       // Usage (Consumer Control)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x03.toByte(),       //   Report ID (3)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x26.toByte(), 0xFF.toByte(), 0x03.toByte(), // Logical Maximum (1023)
        0x19.toByte(), 0x00.toByte(),       //   Usage Minimum (0)
        0x2A.toByte(), 0xFF.toByte(), 0x03.toByte(), // Usage Maximum (1023)
        0x75.toByte(), 0x10.toByte(),       //   Report Size (16)
        0x81.toByte(), 0x00.toByte(),       //   Input (Data, Array)
        0xC0.toByte()                       // End Collection
    )

    val DESCRIPTOR_PEN_SECTION: ByteArray = byteArrayOf(
        // ========================
        // Report ID 4: Digitizer Pen
        // ========================
        0x05.toByte(), 0x0D.toByte(),       // Usage Page (Digitizers)
        0x09.toByte(), 0x02.toByte(),       // Usage (Pen)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x04.toByte(),       //   Report ID (4)
        0x09.toByte(), 0x20.toByte(),       //   Usage (Stylus)
        0xA1.toByte(), 0x00.toByte(),       //   Collection (Physical)
        0x09.toByte(), 0x42.toByte(),       //     Usage (Tip Switch)
        0x09.toByte(), 0x44.toByte(),       //     Usage (Barrel Switch)
        0x09.toByte(), 0x45.toByte(),       //     Usage (Eraser)
        0x09.toByte(), 0x3C.toByte(),       //     Usage (Invert)
        0x09.toByte(), 0x32.toByte(),       //     Usage (In Range)
        0x25.toByte(), 0x01.toByte(),       //     Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(),       //     Report Size (1)
        0x95.toByte(), 0x05.toByte(),       //     Report Count (5)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0x95.toByte(), 0x03.toByte(),       //     Report Count (3)
        0x81.toByte(), 0x03.toByte(),       //     Input (Const, Var, Abs) - 3-bit Pad
        0x05.toByte(), 0x01.toByte(),       //     Usage Page (Generic Desktop)
        0x55.toByte(), 0x0E.toByte(),       //     Unit Exponent (-2)
        0x65.toByte(), 0x11.toByte(),       //     Unit (SI Linear: cm)
        0x26.toByte(), 0xFF.toByte(), 0x7F.toByte(), // Logical Maximum (32767)
        0x75.toByte(), 0x10.toByte(),       //     Report Size (16)
        0x95.toByte(), 0x01.toByte(),       //     Report Count (1)
        0x09.toByte(), 0x30.toByte(),       //     Usage (X)
        0x35.toByte(), 0x00.toByte(),       //     Physical Minimum (0)
        0x46.toByte(), 0x40.toByte(), 0x06.toByte(), // Physical Maximum (1600 -> 16.00 cm)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0x09.toByte(), 0x31.toByte(),       //     Usage (Y)
        0x46.toByte(), 0x84.toByte(), 0x03.toByte(), // Physical Maximum (900 -> 9.00 cm)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0x05.toByte(), 0x0D.toByte(),       //     Usage Page (Digitizers)
        0x09.toByte(), 0x30.toByte(),       //     Usage (Tip Pressure)
        0x55.toByte(), 0x00.toByte(),       //     Unit Exponent (0)
        0x65.toByte(), 0x00.toByte(),       //     Unit (None)
        0x46.toByte(), 0xFF.toByte(), 0x0F.toByte(), // Physical Maximum (4095)
        0x26.toByte(), 0xFF.toByte(), 0x0F.toByte(), // Logical Maximum (4095)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0x09.toByte(), 0x3D.toByte(),       //     Usage (X Tilt)
        0x09.toByte(), 0x3E.toByte(),       //     Usage (Y Tilt)
        0x65.toByte(), 0x14.toByte(),       //     Unit (Eng Rot: Degrees)
        0x15.toByte(), 0xA6.toByte(),       //     Logical Minimum (-90)
        0x25.toByte(), 0x5A.toByte(),       //     Logical Maximum (90)
        0x35.toByte(), 0xA6.toByte(),       //     Physical Minimum (-90)
        0x45.toByte(), 0x5A.toByte(),       //     Physical Maximum (90)
        0x75.toByte(), 0x08.toByte(),       //     Report Size (8)
        0x95.toByte(), 0x02.toByte(),       //     Report Count (2)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0xC0.toByte(),                      //   End Collection (Physical)
        0xC0.toByte()                       // End Collection (Application)
    )

    // 246 bytes. A 268-byte version registered on One UI 5.1 but SDP clients
    // could not discover service 0x1124. HID global items persist across collections.
    val DESCRIPTOR: ByteArray = DESCRIPTOR_BASIC + DESCRIPTOR_PEN_SECTION

    fun forDevice(includePen: Boolean): ByteArray =
        if (includePen) DESCRIPTOR else DESCRIPTOR_BASIC
}
