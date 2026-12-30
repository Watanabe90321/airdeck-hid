package com.airdeck.hid.hid

/** A new token invalidates pending text even if the same device reconnects. */
internal inline fun submitTextKey(
    expected: Any,
    current: Any,
    modifiers: Int,
    key: Int,
    submit: (ByteArray) -> Boolean
): Boolean {
    if (expected !== current) return false
    val state = KeyboardReportState()
    state.setModifierMask(modifiers)
    if (!state.setKeyPressed(key, true)) return false
    val down = submit(state.buildReport())
    // A rejected press can still leave uncertain host state. Always attempt release.
    state.clear()
    val up = submit(state.buildReport())
    return down && up
}
