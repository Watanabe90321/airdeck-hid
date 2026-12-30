package com.airdeck.hid.hid

/**
 * Standard USB HID Usage IDs (Usage Page 0x07 Keyboard, Mouse buttons, Usage Page 0x0C Consumer).
 */
object HidKeyCodes {

    // Modifier bitmasks (byte 0 of Keyboard report)
    const val MOD_LEFT_CTRL: Int = 0x01
    const val MOD_LEFT_SHIFT: Int = 0x02
    const val MOD_LEFT_ALT: Int = 0x04
    const val MOD_LEFT_GUI: Int = 0x08
    const val MOD_RIGHT_CTRL: Int = 0x10
    const val MOD_RIGHT_SHIFT: Int = 0x20
    const val MOD_RIGHT_ALT: Int = 0x40
    const val MOD_RIGHT_GUI: Int = 0x80

    // Mouse button bitmasks (byte 0 of Mouse report)
    const val MOUSE_LEFT: Int = 0x01
    const val MOUSE_RIGHT: Int = 0x02
    const val MOUSE_MIDDLE: Int = 0x04
    const val MOUSE_BACK: Int = 0x08
    const val MOUSE_FORWARD: Int = 0x10

    // Keyboard LED bitmasks (Host Output report byte 0)
    const val LED_NUM_LOCK: Int = 0x01
    const val LED_CAPS_LOCK: Int = 0x02
    const val LED_SCROLL_LOCK: Int = 0x04

    // Letters A-Z (0x04..0x1D)
    const val KEY_A = 0x04
    const val KEY_B = 0x05
    const val KEY_C = 0x06
    const val KEY_D = 0x07
    const val KEY_E = 0x08
    const val KEY_F = 0x09
    const val KEY_G = 0x0A
    const val KEY_H = 0x0B
    const val KEY_I = 0x0C
    const val KEY_J = 0x0D
    const val KEY_K = 0x0E
    const val KEY_L = 0x0F
    const val KEY_M = 0x10
    const val KEY_N = 0x11
    const val KEY_O = 0x12
    const val KEY_P = 0x13
    const val KEY_Q = 0x14
    const val KEY_R = 0x15
    const val KEY_S = 0x16
    const val KEY_T = 0x17
    const val KEY_U = 0x18
    const val KEY_V = 0x19
    const val KEY_W = 0x1A
    const val KEY_X = 0x1B
    const val KEY_Y = 0x1C
    const val KEY_Z = 0x1D

    // Numbers 1-0 (0x1E..0x27)
    const val KEY_1 = 0x1E
    const val KEY_2 = 0x1F
    const val KEY_3 = 0x20
    const val KEY_4 = 0x21
    const val KEY_5 = 0x22
    const val KEY_6 = 0x23
    const val KEY_7 = 0x24
    const val KEY_8 = 0x25
    const val KEY_9 = 0x26
    const val KEY_0 = 0x27

    // Control & Punctuation
    const val KEY_ENTER = 0x28
    const val KEY_ESC = 0x29
    const val KEY_BACKSPACE = 0x2A
    const val KEY_TAB = 0x2B
    const val KEY_SPACE = 0x2C
    const val KEY_MINUS = 0x2D
    const val KEY_EQUAL = 0x2E
    const val KEY_LEFT_BRACE = 0x2F
    const val KEY_RIGHT_BRACE = 0x30
    const val KEY_BACKSLASH = 0x31
    const val KEY_SEMICOLON = 0x33
    const val KEY_APOSTROPHE = 0x34
    const val KEY_GRAVE = 0x35
    const val KEY_COMMA = 0x36
    const val KEY_PERIOD = 0x37
    const val KEY_SLASH = 0x38
    const val KEY_CAPS_LOCK = 0x39

    // Function keys F1-F12
    const val KEY_F1 = 0x3A
    const val KEY_F2 = 0x3B
    const val KEY_F3 = 0x3C
    const val KEY_F4 = 0x3D
    const val KEY_F5 = 0x3E
    const val KEY_F6 = 0x3F
    const val KEY_F7 = 0x40
    const val KEY_F8 = 0x41
    const val KEY_F9 = 0x42
    const val KEY_F10 = 0x43
    const val KEY_F11 = 0x44
    const val KEY_F12 = 0x45

    // Navigation & System
    const val KEY_PRINT_SCREEN = 0x46
    const val KEY_SCROLL_LOCK = 0x47
    const val KEY_PAUSE = 0x48
    const val KEY_INSERT = 0x49
    const val KEY_HOME = 0x4A
    const val KEY_PAGE_UP = 0x4B
    const val KEY_DELETE = 0x4C
    const val KEY_END = 0x4D
    const val KEY_PAGE_DOWN = 0x4E
    const val KEY_RIGHT = 0x4F
    const val KEY_LEFT = 0x50
    const val KEY_DOWN = 0x51
    const val KEY_UP = 0x52
    const val KEY_APPLICATION = 0x65

    // Consumer Control 16-bit Usage Codes (Usage Page 0x0C)
    const val CONSUMER_RELEASE = 0x0000
    const val CONSUMER_BRIGHTNESS_UP = 0x006F
    const val CONSUMER_BRIGHTNESS_DOWN = 0x0070
    const val CONSUMER_NEXT_TRACK = 0x00B5
    const val CONSUMER_PREV_TRACK = 0x00B6
    const val CONSUMER_STOP = 0x00B7
    const val CONSUMER_PLAY_PAUSE = 0x00CD
    const val CONSUMER_MUTE = 0x00E2
    const val CONSUMER_VOL_UP = 0x00E9
    const val CONSUMER_VOL_DOWN = 0x00EA
    const val CONSUMER_AC_HOME = 0x0223
    const val CONSUMER_AC_BACK = 0x0224
    const val CONSUMER_AC_FORWARD = 0x0225

    /**
     * Converts a printable ASCII character (or '\n', '\t') to a pair of (modifierMask, hidKeyCode).
     * Returns null for non-ASCII characters that cannot be typed directly on a US-ANSI HID layout.
     */
    fun charToHid(c: Char): Pair<Int, Int>? = when (c) {
        in 'a'..'z' -> 0 to (KEY_A + (c - 'a'))
        in 'A'..'Z' -> MOD_LEFT_SHIFT to (KEY_A + (c - 'A'))
        in '1'..'9' -> 0 to (KEY_1 + (c - '1'))
        '0' -> 0 to KEY_0
        '\n', '\r' -> 0 to KEY_ENTER
        '\t' -> 0 to KEY_TAB
        ' ' -> 0 to KEY_SPACE
        '!' -> MOD_LEFT_SHIFT to KEY_1
        '@' -> MOD_LEFT_SHIFT to KEY_2
        '#' -> MOD_LEFT_SHIFT to KEY_3
        '$' -> MOD_LEFT_SHIFT to KEY_4
        '%' -> MOD_LEFT_SHIFT to KEY_5
        '^' -> MOD_LEFT_SHIFT to KEY_6
        '&' -> MOD_LEFT_SHIFT to KEY_7
        '*' -> MOD_LEFT_SHIFT to KEY_8
        '(' -> MOD_LEFT_SHIFT to KEY_9
        ')' -> MOD_LEFT_SHIFT to KEY_0
        '-' -> 0 to KEY_MINUS
        '_' -> MOD_LEFT_SHIFT to KEY_MINUS
        '=' -> 0 to KEY_EQUAL
        '+' -> MOD_LEFT_SHIFT to KEY_EQUAL
        '[' -> 0 to KEY_LEFT_BRACE
        '{' -> MOD_LEFT_SHIFT to KEY_LEFT_BRACE
        ']' -> 0 to KEY_RIGHT_BRACE
        '}' -> MOD_LEFT_SHIFT to KEY_RIGHT_BRACE
        '\\' -> 0 to KEY_BACKSLASH
        '|' -> MOD_LEFT_SHIFT to KEY_BACKSLASH
        ';' -> 0 to KEY_SEMICOLON
        ':' -> MOD_LEFT_SHIFT to KEY_SEMICOLON
        '\'' -> 0 to KEY_APOSTROPHE
        '"' -> MOD_LEFT_SHIFT to KEY_APOSTROPHE
        '`' -> 0 to KEY_GRAVE
        '~' -> MOD_LEFT_SHIFT to KEY_GRAVE
        ',' -> 0 to KEY_COMMA
        '<' -> MOD_LEFT_SHIFT to KEY_COMMA
        '.' -> 0 to KEY_PERIOD
        '>' -> MOD_LEFT_SHIFT to KEY_PERIOD
        '/' -> 0 to KEY_SLASH
        '?' -> MOD_LEFT_SHIFT to KEY_SLASH
        else -> null
    }
}
