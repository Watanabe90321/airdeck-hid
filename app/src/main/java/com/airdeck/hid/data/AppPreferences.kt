package com.airdeck.hid.data

import com.airdeck.hid.R

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class InputMode {
    TRACKPAD,
    SPLIT,
    KEYBOARD,
    TABLET
}

enum class HostOsPreset(val label: String) {
    WINDOWS("Windows / Android"),
    MACOS("macOS / iPadOS"),
    LINUX("Linux")
}

enum class TabletAspectMode(val label: String, val ratio: Float?) {
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_16_10("16:10", 16f / 10f),
    FULL("", null);

    fun displayLabel(context: Context) = if (this == FULL) context.getString(R.string.fill_area) else label
}

enum class TabletRotation(val label: String, val degrees: Int) {
    DEG_0("0°", 0),
    DEG_90("90°", 90),
    DEG_180("180°", 180),
    DEG_270("270°", 270)
}

enum class StylusButtonMode { ERASER, BARREL }

data class AppSettings(
    val inputMode: InputMode = InputMode.TRACKPAD,
    val hostOsPreset: HostOsPreset = HostOsPreset.WINDOWS,
    val pointerSensitivity: Float = 1.35f,
    val pointerAcceleration: Boolean = true,
    val scrollSpeed: Float = 1.2f,
    val naturalScroll: Boolean = true,
    val tapToClick: Boolean = true,
    val showMouseButtons: Boolean = true,
    val showEdgeScrollZone: Boolean = true,
    val showShortcutRail: Boolean = true,
    val hapticFeedback: Boolean = true,
    val keepScreenOn: Boolean = true,
    val splitLeftHanded: Boolean = false,
    val allowPortrait: Boolean = false,
    val tabletAspectMode: TabletAspectMode = TabletAspectMode.RATIO_16_9,
    val tabletRotation: TabletRotation = TabletRotation.DEG_0,
    val tabletStylusButtonMode: StylusButtonMode = StylusButtonMode.ERASER,
    val tabletStylusOnly: Boolean = true,
    val tabletShowStrokePreview: Boolean = true,
    val tabletTiltEnabled: Boolean = true,
    val lastConnectedAddress: String? = null
)

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val modeName = prefs.getString(KEY_INPUT_MODE, InputMode.TRACKPAD.name)
        val osName = prefs.getString(KEY_HOST_OS, HostOsPreset.WINDOWS.name)
        val aspectName = prefs.getString(KEY_TABLET_ASPECT, TabletAspectMode.RATIO_16_9.name)
        val rotName = prefs.getString(KEY_TABLET_ROTATION, TabletRotation.DEG_0.name)
        val btnModeName = prefs.getString(KEY_TABLET_STYLUS_BTN_MODE, StylusButtonMode.ERASER.name)
        return AppSettings(
            inputMode = runCatching { InputMode.valueOf(modeName ?: "") }
                .getOrDefault(InputMode.TRACKPAD),
            hostOsPreset = runCatching { HostOsPreset.valueOf(osName ?: "") }
                .getOrDefault(HostOsPreset.WINDOWS),
            pointerSensitivity = prefs.getFloat(KEY_POINTER_SENSITIVITY, 1.35f).coerceIn(0.4f, 3.0f),
            pointerAcceleration = prefs.getBoolean(KEY_POINTER_ACCELERATION, true),
            scrollSpeed = prefs.getFloat(KEY_SCROLL_SPEED, 1.2f).coerceIn(0.4f, 3.0f),
            naturalScroll = prefs.getBoolean(KEY_NATURAL_SCROLL, true),
            tapToClick = prefs.getBoolean(KEY_TAP_TO_CLICK, true),
            showMouseButtons = prefs.getBoolean(KEY_SHOW_MOUSE_BUTTONS, true),
            showEdgeScrollZone = prefs.getBoolean(KEY_SHOW_EDGE_SCROLL, true),
            showShortcutRail = prefs.getBoolean(KEY_SHOW_SHORTCUT_RAIL, true),
            hapticFeedback = prefs.getBoolean(KEY_HAPTIC_FEEDBACK, true),
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true),
            splitLeftHanded = prefs.getBoolean(KEY_SPLIT_LEFT_HANDED, false),
            allowPortrait = prefs.getBoolean(KEY_ALLOW_PORTRAIT, false),
            tabletAspectMode = runCatching { TabletAspectMode.valueOf(aspectName ?: "") }
                .getOrDefault(TabletAspectMode.RATIO_16_9),
            tabletRotation = runCatching { TabletRotation.valueOf(rotName ?: "") }
                .getOrDefault(TabletRotation.DEG_0),
            tabletStylusButtonMode = runCatching { StylusButtonMode.valueOf(btnModeName ?: "") }
                .getOrDefault(StylusButtonMode.ERASER),
            tabletStylusOnly = prefs.getBoolean(KEY_TABLET_STYLUS_ONLY, true),
            tabletShowStrokePreview = prefs.getBoolean(KEY_TABLET_STROKE_PREVIEW, true),
            tabletTiltEnabled = prefs.getBoolean(KEY_TABLET_TILT_ENABLED, true),
            lastConnectedAddress = prefs.getString(KEY_LAST_ADDRESS, null)
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        _settings.update { updated }
        prefs.edit().apply {
            putString(KEY_INPUT_MODE, updated.inputMode.name)
            putString(KEY_HOST_OS, updated.hostOsPreset.name)
            putFloat(KEY_POINTER_SENSITIVITY, updated.pointerSensitivity)
            putBoolean(KEY_POINTER_ACCELERATION, updated.pointerAcceleration)
            putFloat(KEY_SCROLL_SPEED, updated.scrollSpeed)
            putBoolean(KEY_NATURAL_SCROLL, updated.naturalScroll)
            putBoolean(KEY_TAP_TO_CLICK, updated.tapToClick)
            putBoolean(KEY_SHOW_MOUSE_BUTTONS, updated.showMouseButtons)
            putBoolean(KEY_SHOW_EDGE_SCROLL, updated.showEdgeScrollZone)
            putBoolean(KEY_SHOW_SHORTCUT_RAIL, updated.showShortcutRail)
            putBoolean(KEY_HAPTIC_FEEDBACK, updated.hapticFeedback)
            putBoolean(KEY_KEEP_SCREEN_ON, updated.keepScreenOn)
            putBoolean(KEY_SPLIT_LEFT_HANDED, updated.splitLeftHanded)
            putBoolean(KEY_ALLOW_PORTRAIT, updated.allowPortrait)
            putString(KEY_TABLET_ASPECT, updated.tabletAspectMode.name)
            putString(KEY_TABLET_ROTATION, updated.tabletRotation.name)
            putString(KEY_TABLET_STYLUS_BTN_MODE, updated.tabletStylusButtonMode.name)
            putBoolean(KEY_TABLET_STYLUS_ONLY, updated.tabletStylusOnly)
            putBoolean(KEY_TABLET_STROKE_PREVIEW, updated.tabletShowStrokePreview)
            putBoolean(KEY_TABLET_TILT_ENABLED, updated.tabletTiltEnabled)
            if (updated.lastConnectedAddress != null) {
                putString(KEY_LAST_ADDRESS, updated.lastConnectedAddress)
            } else {
                remove(KEY_LAST_ADDRESS)
            }
        }.apply()
    }

    fun setInputMode(mode: InputMode) = update { it.copy(inputMode = mode) }

    fun setLastConnectedAddress(address: String?) {
        if (address.isNullOrBlank()) return
        if (_settings.value.lastConnectedAddress == address) return
        update { it.copy(lastConnectedAddress = address) }
    }

    companion object {
        private const val PREFS_NAME = "airdeck_hid_prefs"
        private const val KEY_INPUT_MODE = "input_mode"
        private const val KEY_HOST_OS = "host_os"
        private const val KEY_POINTER_SENSITIVITY = "pointer_sensitivity"
        private const val KEY_POINTER_ACCELERATION = "pointer_acceleration"
        private const val KEY_SCROLL_SPEED = "scroll_speed"
        private const val KEY_NATURAL_SCROLL = "natural_scroll"
        private const val KEY_TAP_TO_CLICK = "tap_to_click"
        private const val KEY_SHOW_MOUSE_BUTTONS = "show_mouse_buttons"
        private const val KEY_SHOW_EDGE_SCROLL = "show_edge_scroll"
        private const val KEY_SHOW_SHORTCUT_RAIL = "show_shortcut_rail"
        private const val KEY_HAPTIC_FEEDBACK = "haptic_feedback"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_SPLIT_LEFT_HANDED = "split_left_handed"
        private const val KEY_ALLOW_PORTRAIT = "allow_portrait"
        private const val KEY_TABLET_ASPECT = "tablet_aspect"
        private const val KEY_TABLET_ROTATION = "tablet_rotation"
        private const val KEY_TABLET_STYLUS_BTN_MODE = "tablet_stylus_btn_mode"
        private const val KEY_TABLET_STYLUS_ONLY = "tablet_stylus_only"
        private const val KEY_TABLET_STROKE_PREVIEW = "tablet_stroke_preview"
        private const val KEY_TABLET_TILT_ENABLED = "tablet_tilt_enabled"
        private const val KEY_LAST_ADDRESS = "last_address"
    }
}
