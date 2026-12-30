package com.airdeck.hid.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.airdeck.hid.R
import com.airdeck.hid.data.AppPreferences
import com.airdeck.hid.data.AppSettings
import com.airdeck.hid.data.HostOsPreset
import com.airdeck.hid.data.InputMode
import com.airdeck.hid.data.TabletAspectMode
import com.airdeck.hid.data.TabletRotation
import com.airdeck.hid.databinding.ActivityMainBinding
import com.airdeck.hid.hid.BluetoothHidController
import com.airdeck.hid.hid.HidConnectionState
import com.airdeck.hid.hid.HidForegroundService
import com.airdeck.hid.hid.HidKeyCodes
import com.airdeck.hid.hid.HidState
import com.airdeck.hid.ui.views.DrawingTabletView
import com.airdeck.hid.ui.views.HidKeyboardView
import com.airdeck.hid.ui.views.TouchpadView
import com.airdeck.hid.util.DeviceCapabilities
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private lateinit var settingsDialog: SettingsDialog

    private var currentBannerAction: (() -> Unit)? = null
    private var triedAutoReconnect = false
    private val tabletModeSupported: Boolean by lazy { DeviceCapabilities.isTabletModeSupported() }
    private var isPortrait: Boolean = false
    private var isTabletPortraitLayout: Boolean = false
    private var lastAppliedTabletRailTop: Int = -1
    private var lastAppliedTabletRailHeight: Int = -1
    private var lastAppliedTabletBtnHeight: Int = -1

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        BluetoothHidController.onPermissionsGranted()
        if (BluetoothHidController.hasRequiredPermissions()) {
            HidForegroundService.startSafely(this)
        }
    }

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        BluetoothHidController.syncStateFromSystem()
    }

    private val discoverableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        BluetoothHidController.refreshBondedDevices()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Request the full display before the first layout, including on One UI.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = AppPreferences(applicationContext)
        BluetoothHidController.start(applicationContext)

        // A locale change recreates the activity, but must not restart a cancelled connection.
        triedAutoReconnect = savedInstanceState?.getBoolean("triedAutoReconnect") == true
        settingsDialog = SettingsDialog(this, prefs, binding.root)
        if (savedInstanceState?.getBoolean("settingsOpen") == true) settingsDialog.show()
        setupWindowInsetsAndSystemBars()
        setupTopBarControls()
        setupTouchpadsAndMouseButtons()
        setupKeyboards()
        setupQuickShortcutRail()
        setupDrawingTablet()
        applyResponsiveLayout(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        observeState()

        if (!BluetoothHidController.hasRequiredPermissions()) {
            requestRequiredPermissions()
        } else if (BluetoothHidController.state.value.bluetoothEnabled) {
            HidForegroundService.startSafely(this)
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveSystemBars()
        applyResponsiveLayout(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        BluetoothHidController.syncStateFromSystem()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        settingsDialog.onConfigurationChanged()
        applyImmersiveSystemBars()
        applyResponsiveLayout(newConfig.orientation == Configuration.ORIENTATION_PORTRAIT)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("triedAutoReconnect", triedAutoReconnect)
        outState.putBoolean("settingsOpen", settingsDialog.isOpen)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        binding.fullTouchpadView.resetTouchState()
        binding.splitTouchpadView.resetTouchState()
        binding.drawingTabletView.resetPenState()
        binding.fullKeyboardView.releaseAllKeys()
        binding.splitKeyboardView.releaseAllKeys()
        BluetoothHidController.releaseAllInputs()
        super.onPause()
    }

    private fun setupWindowInsetsAndSystemBars() {
        applyImmersiveSystemBars()
        val basePadH = (6 * resources.displayMetrics.density).toInt()
        val basePadV = (4 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val holes = insets.displayCutout?.boundingRects.orEmpty()
            val keyboard = binding.keyboardModeContainer.isVisible || binding.splitModeContainer.isVisible
            // Keep large notches and portrait status areas outside interactive content.
            val extend = keyboard && !isPortrait && holes.isNotEmpty() &&
                maxOf(cutout.left, cutout.right) <= 32 * resources.displayMetrics.density
            val obstacles = if (extend) holes else emptyList()
            binding.fullKeyboardView.setCutouts(obstacles)
            binding.splitKeyboardView.setCutouts(obstacles)
            view.setPadding(
                if (extend) basePadH else maxOf(basePadH, cutout.left),
                maxOf(basePadV, cutout.top),
                if (extend) basePadH else maxOf(basePadH, cutout.right),
                maxOf(basePadV, cutout.bottom)
            )
            insets
        }
    }

    private fun applyImmersiveSystemBars() {
        val controller = WindowCompat.getInsetsController(window, binding.root)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun setupTopBarControls() {
        binding.btnBluetoothStatus.setOnClickListener {
            if (!BluetoothHidController.hasRequiredPermissions()) {
                requestRequiredPermissions()
                return@setOnClickListener
            }
            DeviceConnectDialog.show(this, lifecycleScope) { intent ->
                discoverableLauncher.launch(intent)
            }
        }

        binding.tabTrackpad.setOnClickListener { prefs.setInputMode(InputMode.TRACKPAD) }
        binding.tabSplit.setOnClickListener { prefs.setInputMode(InputMode.SPLIT) }
        binding.tabKeyboard.setOnClickListener { prefs.setInputMode(InputMode.KEYBOARD) }
        binding.tabTablet.isVisible = tabletModeSupported
        binding.tabTablet.setOnClickListener {
            if (tabletModeSupported) {
                prefs.setInputMode(InputMode.TABLET)
            }
        }

        binding.btnQuickText.setOnClickListener {
            QuickTextDialog.show(
                context = this,
                lifecycleScope = lifecycleScope,
                osPreset = prefs.settings.value.hostOsPreset
            )
        }

        binding.btnSettings.setOnClickListener {
            settingsDialog.show()
        }

        binding.btnBannerAction.setOnClickListener {
            currentBannerAction?.invoke()
        }
    }

    private fun setupTouchpadsAndMouseButtons() {
        val touchpadListener = object : TouchpadView.TouchpadListener {
            override fun onMove(dx: Int, dy: Int) {
                BluetoothHidController.sendMouseMove(dx, dy)
            }

            override fun onScroll(vWheel: Int, hWheel: Int) {
                BluetoothHidController.sendMouseScroll(vWheel, hWheel)
            }

            override fun onLeftButtonChanged(pressed: Boolean) {
                BluetoothHidController.setMouseButton(HidKeyCodes.MOUSE_LEFT, pressed)
            }

            override fun onClick(buttonMask: Int) {
                BluetoothHidController.clickMouseButton(buttonMask)
            }

            override fun onThreeFingerSwipe(direction: TouchpadView.SwipeDirection) {
                handleThreeFingerSwipe(direction)
            }
        }

        binding.fullTouchpadView.listener = touchpadListener
        binding.splitTouchpadView.listener = touchpadListener
        binding.splitTouchpadView.hintLabel = getString(R.string.short_hint)

        bindPhysicalMouseButton(binding.btnMouseLeft, HidKeyCodes.MOUSE_LEFT)
        bindPhysicalMouseButton(binding.btnMouseMiddle, HidKeyCodes.MOUSE_MIDDLE)
        bindPhysicalMouseButton(binding.btnMouseRight, HidKeyCodes.MOUSE_RIGHT)
        bindPhysicalMouseButton(binding.btnSplitMouseLeft, HidKeyCodes.MOUSE_LEFT)
        bindPhysicalMouseButton(binding.btnSplitMouseRight, HidKeyCodes.MOUSE_RIGHT)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindPhysicalMouseButton(view: TextView, buttonMask: Int) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    if (prefs.settings.value.hapticFeedback) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    BluetoothHidController.setMouseButton(buttonMask, true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    BluetoothHidController.setMouseButton(buttonMask, false)
                    true
                }
                else -> false
            }
        }
    }

    private fun setupKeyboards() {
        binding.fullKeyboardView.layoutDensity = HidKeyboardView.LayoutDensity.FULL
        binding.splitKeyboardView.layoutDensity = HidKeyboardView.LayoutDensity.COMPACT

        val kbListener = object : HidKeyboardView.KeyboardListener {
            override fun onKeyChanged(keyCode: Int, pressed: Boolean) {
                BluetoothHidController.setKeyPressed(keyCode, pressed)
            }

            override fun onModifierMaskChanged(modifierMask: Int) {
                BluetoothHidController.setModifierMask(modifierMask)
            }

            override fun onConsumerKey(usageCode: Int) {
                BluetoothHidController.sendConsumerKey(usageCode)
            }
        }

        binding.fullKeyboardView.listener = kbListener
        binding.splitKeyboardView.listener = kbListener
    }

    private fun setupQuickShortcutRail() {
        binding.railEsc.setOnClickListener {
            BluetoothHidController.tapKeyCombo(0, HidKeyCodes.KEY_ESC)
        }
        binding.railBack.setOnClickListener {
            BluetoothHidController.sendConsumerKey(HidKeyCodes.CONSUMER_AC_BACK)
        }
        binding.railFwd.setOnClickListener {
            BluetoothHidController.sendConsumerKey(HidKeyCodes.CONSUMER_AC_FORWARD)
        }
        binding.railVolUp.setOnClickListener {
            BluetoothHidController.sendConsumerKey(HidKeyCodes.CONSUMER_VOL_UP)
        }
        binding.railPlay.setOnClickListener {
            BluetoothHidController.sendConsumerKey(HidKeyCodes.CONSUMER_PLAY_PAUSE)
        }
        binding.railVolDown.setOnClickListener {
            BluetoothHidController.sendConsumerKey(HidKeyCodes.CONSUMER_VOL_DOWN)
        }
        binding.railCopy.setOnClickListener {
            val mod = if (prefs.settings.value.hostOsPreset == HostOsPreset.MACOS) {
                HidKeyCodes.MOD_LEFT_GUI
            } else {
                HidKeyCodes.MOD_LEFT_CTRL
            }
            BluetoothHidController.tapKeyCombo(mod, HidKeyCodes.KEY_C)
        }
        binding.railPaste.setOnClickListener {
            val mod = if (prefs.settings.value.hostOsPreset == HostOsPreset.MACOS) {
                HidKeyCodes.MOD_LEFT_GUI
            } else {
                HidKeyCodes.MOD_LEFT_CTRL
            }
            BluetoothHidController.tapKeyCombo(mod, HidKeyCodes.KEY_V)
        }
    }

    private fun setupDrawingTablet() {
        binding.drawingTabletView.onActiveRectChanged = { rect ->
            syncTabletRailVerticalBounds(rect)
        }
        binding.drawingTabletView.listener = object : DrawingTabletView.TabletListener {
            override fun onPenState(
                inRange: Boolean,
                tipDown: Boolean,
                barrel: Boolean,
                eraser: Boolean,
                normX: Float,
                normY: Float,
                pressure: Float,
                xTiltDeg: Int,
                yTiltDeg: Int
            ) {
                BluetoothHidController.sendPenReport(
                    inRange = inRange,
                    tipDown = tipDown,
                    barrel = barrel,
                    eraser = eraser,
                    normX = normX,
                    normY = normY,
                    pressure = pressure,
                    xTiltDeg = xTiltDeg,
                    yTiltDeg = yTiltDeg
                )
            }

            override fun onPenLeave() {
                BluetoothHidController.sendPenOutOfRange()
            }
        }

        binding.tabletUndo.setOnClickListener {
            val mod = if (prefs.settings.value.hostOsPreset == HostOsPreset.MACOS) {
                HidKeyCodes.MOD_LEFT_GUI
            } else {
                HidKeyCodes.MOD_LEFT_CTRL
            }
            BluetoothHidController.tapKeyCombo(mod, HidKeyCodes.KEY_Z)
        }

        binding.tabletRedo.setOnClickListener {
            when (prefs.settings.value.hostOsPreset) {
                HostOsPreset.WINDOWS ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL, HidKeyCodes.KEY_Y)
                HostOsPreset.MACOS ->
                    BluetoothHidController.tapKeyCombo(
                        HidKeyCodes.MOD_LEFT_GUI or HidKeyCodes.MOD_LEFT_SHIFT,
                        HidKeyCodes.KEY_Z
                    )
                HostOsPreset.LINUX ->
                    BluetoothHidController.tapKeyCombo(
                        HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_SHIFT,
                        HidKeyCodes.KEY_Z
                    )
            }
        }

        bindHoldKeyButton(binding.tabletPanHold, keyCode = HidKeyCodes.KEY_SPACE, modMask = null)
        bindHoldKeyButton(binding.tabletEyedropperHold, keyCode = null, modMask = HidKeyCodes.MOD_LEFT_ALT)

        binding.tabletBrushUp.setOnClickListener {
            BluetoothHidController.tapKeyCombo(0, HidKeyCodes.KEY_RIGHT_BRACE)
        }
        binding.tabletBrushDown.setOnClickListener {
            BluetoothHidController.tapKeyCombo(0, HidKeyCodes.KEY_LEFT_BRACE)
        }

        binding.tabletEraserToggle.setOnClickListener {
            val next = !binding.drawingTabletView.eraserToggleActive
            binding.drawingTabletView.eraserToggleActive = next
            updateTabletEraserButton(next)
        }

        binding.tabletAspectCycle.setOnClickListener {
            val current = prefs.settings.value.tabletAspectMode
            val next = when (current) {
                TabletAspectMode.RATIO_16_9 -> TabletAspectMode.RATIO_16_10
                TabletAspectMode.RATIO_16_10 -> TabletAspectMode.FULL
                TabletAspectMode.FULL -> TabletAspectMode.RATIO_16_9
            }
            prefs.update { it.copy(tabletAspectMode = next) }
        }

        binding.tabletRotateCycle.setOnClickListener {
            val current = prefs.settings.value.tabletRotation
            val next = when (current) {
                TabletRotation.DEG_0 -> TabletRotation.DEG_90
                TabletRotation.DEG_90 -> TabletRotation.DEG_180
                TabletRotation.DEG_180 -> TabletRotation.DEG_270
                TabletRotation.DEG_270 -> TabletRotation.DEG_0
            }
            prefs.update { it.copy(tabletRotation = next) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindHoldKeyButton(view: TextView, keyCode: Int?, modMask: Int?) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.isPressed = true
                    if (prefs.settings.value.hapticFeedback) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    if (keyCode != null) BluetoothHidController.setKeyPressed(keyCode, true)
                    if (modMask != null) BluetoothHidController.setModifierMask(modMask)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    v.isPressed = false
                    if (keyCode != null) BluetoothHidController.setKeyPressed(keyCode, false)
                    if (modMask != null) BluetoothHidController.setModifierMask(0)
                    true
                }
                else -> false
            }
        }
    }

    private fun updateTabletEraserButton(active: Boolean) {
        if (active) {
            binding.tabletEraserToggle.setBackgroundResource(R.drawable.bg_segment_active)
            binding.tabletEraserToggle.setTextColor(ContextCompat.getColor(this, R.color.bg_obsidian))
        } else {
            binding.tabletEraserToggle.setBackgroundResource(R.drawable.bg_rail_btn)
            binding.tabletEraserToggle.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        }
    }

    private fun handleThreeFingerSwipe(direction: TouchpadView.SwipeDirection) {
        when (prefs.settings.value.hostOsPreset) {
            HostOsPreset.WINDOWS -> when (direction) {
                TouchpadView.SwipeDirection.UP ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_GUI, HidKeyCodes.KEY_TAB)
                TouchpadView.SwipeDirection.DOWN ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_GUI, HidKeyCodes.KEY_D)
                TouchpadView.SwipeDirection.LEFT ->
                    BluetoothHidController.tapKeyCombo(
                        HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_GUI,
                        HidKeyCodes.KEY_LEFT
                    )
                TouchpadView.SwipeDirection.RIGHT ->
                    BluetoothHidController.tapKeyCombo(
                        HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_GUI,
                        HidKeyCodes.KEY_RIGHT
                    )
            }

            HostOsPreset.MACOS -> when (direction) {
                TouchpadView.SwipeDirection.UP ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL, HidKeyCodes.KEY_UP)
                TouchpadView.SwipeDirection.DOWN ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL, HidKeyCodes.KEY_DOWN)
                TouchpadView.SwipeDirection.LEFT ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL, HidKeyCodes.KEY_LEFT)
                TouchpadView.SwipeDirection.RIGHT ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL, HidKeyCodes.KEY_RIGHT)
            }

            HostOsPreset.LINUX -> when (direction) {
                TouchpadView.SwipeDirection.UP ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_GUI, 0)
                TouchpadView.SwipeDirection.DOWN ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_ALT, HidKeyCodes.KEY_D)
                TouchpadView.SwipeDirection.LEFT ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_ALT, HidKeyCodes.KEY_LEFT)
                TouchpadView.SwipeDirection.RIGHT ->
                    BluetoothHidController.tapKeyCombo(HidKeyCodes.MOD_LEFT_CTRL or HidKeyCodes.MOD_LEFT_ALT, HidKeyCodes.KEY_RIGHT)
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    BluetoothHidController.state.collectLatest { hidState ->
                        renderHidState(hidState)
                    }
                }
                launch {
                    prefs.settings.collectLatest { settings ->
                        renderSettings(settings)
                    }
                }
            }
        }
    }

    private fun renderHidState(state: HidState) {
        val dotColor: Int
        val statusText: String

        when {
            !state.bluetoothSupported -> {
                dotColor = ContextCompat.getColor(this, R.color.status_unavailable)
                statusText = getString(R.string.no_bt)
                showBanner(getString(R.string.no_hw), null, null)
            }
            !state.hasPermissions -> {
                dotColor = ContextCompat.getColor(this, R.color.accent_soft)
                statusText = getString(R.string.need_bt)
                showBanner(getString(R.string.allow_bt), getString(R.string.btn_grant_permission)) {
                    requestRequiredPermissions()
                }
            }
            !state.bluetoothEnabled -> {
                dotColor = ContextCompat.getColor(this, R.color.accent_soft)
                statusText = getString(R.string.bt_off)
                showBanner(getString(R.string.enable_hint), getString(R.string.btn_enable_bt)) {
                    enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }
            }
            state.connectionState == HidConnectionState.CONNECTED -> {
                dotColor = ContextCompat.getColor(this, R.color.connected_dot)
                triedAutoReconnect = true
                statusText = state.connectedDeviceName ?: state.connectedDeviceAddress ?: getString(R.string.connected)
                hideBanner()
                prefs.setLastConnectedAddress(state.connectedDeviceAddress)
                HidForegroundService.startSafely(this)
            }
            state.connectionState == HidConnectionState.DISCONNECTING -> {
                dotColor = ContextCompat.getColor(this, R.color.text_secondary)
                statusText = getString(R.string.disconnecting)
                hideBanner()
            }
            state.connectionState == HidConnectionState.CONNECTING -> {
                dotColor = ContextCompat.getColor(this, R.color.accent)
                statusText = getString(R.string.connecting)
                hideBanner()
            }
            else -> {
                dotColor = ContextCompat.getColor(this, R.color.text_secondary)
                statusText = if (state.isAppRegistered) getString(R.string.choose_host) else getString(state.statusMessage)
                hideBanner()
                if (state.isAppRegistered && !triedAutoReconnect) {
                    triedAutoReconnect = true
                    BluetoothHidController.reconnectLastDevice(prefs.settings.value.lastConnectedAddress)
                }
            }
        }

        binding.btStatusDot.backgroundTintList = ColorStateList.valueOf(dotColor)
        binding.tvConnectionStatus.text = statusText
        binding.fullKeyboardView.capsLockLedOn = state.ledState.capsLock
        binding.splitKeyboardView.capsLockLedOn = state.ledState.capsLock
    }

    private var renderedSettings: AppSettings? = null

    private fun renderSettings(s: AppSettings) {
        val previous = renderedSettings
        renderedSettings = s
        // Slider ticks and saved host metadata do not affect the keyboard layout.
        if (previous != null && previous.copy(
                pointerSensitivity = s.pointerSensitivity,
                scrollSpeed = s.scrollSpeed,
                lastConnectedAddress = s.lastConnectedAddress
            ) == s) {
            binding.fullTouchpadView.sensitivity = s.pointerSensitivity
            binding.splitTouchpadView.sensitivity = s.pointerSensitivity
            binding.fullTouchpadView.scrollSpeed = s.scrollSpeed
            binding.splitTouchpadView.scrollSpeed = s.scrollSpeed
            return
        }

        val effectiveMode = if (s.inputMode == InputMode.TABLET && !tabletModeSupported) {
            InputMode.TRACKPAD
        } else {
            s.inputMode
        }

        // Release held inputs before switching mode so keys never get stuck
        binding.fullKeyboardView.releaseAllKeys()
        binding.splitKeyboardView.releaseAllKeys()
        binding.fullTouchpadView.resetTouchState()
        binding.splitTouchpadView.resetTouchState()
        binding.drawingTabletView.resetPenState()
        BluetoothHidController.releaseAllInputs()

        binding.trackpadModeContainer.isVisible = effectiveMode == InputMode.TRACKPAD
        binding.splitModeContainer.isVisible = effectiveMode == InputMode.SPLIT
        binding.keyboardModeContainer.isVisible = effectiveMode == InputMode.KEYBOARD
        binding.tabletModeContainer.isVisible = tabletModeSupported && effectiveMode == InputMode.TABLET

        ViewCompat.requestApplyInsets(binding.rootContainer)
        updateModeTab(binding.tabTrackpad, effectiveMode == InputMode.TRACKPAD)
        updateModeTab(binding.tabSplit, effectiveMode == InputMode.SPLIT)
        updateModeTab(binding.tabKeyboard, effectiveMode == InputMode.KEYBOARD)
        updateModeTab(binding.tabTablet, tabletModeSupported && effectiveMode == InputMode.TABLET)

        settingsDialog.syncTabletControls(s.tabletAspectMode, s.tabletRotation)
        // Apply drawing tablet settings
        binding.drawingTabletView.aspectMode = s.tabletAspectMode
        binding.drawingTabletView.rotationMode = s.tabletRotation
        binding.drawingTabletView.stylusButtonMode = s.tabletStylusButtonMode
        binding.drawingTabletView.stylusOnly = s.tabletStylusOnly
        binding.drawingTabletView.showStrokePreview = s.tabletShowStrokePreview
        binding.drawingTabletView.tiltEnabled = s.tabletTiltEnabled
        binding.tabletAspectCycle.text = s.tabletAspectMode.displayLabel(this)
        binding.tabletRotateCycle.text = "↻ ${s.tabletRotation.label}"
        updateTabletEraserButton(binding.drawingTabletView.eraserToggleActive)

        // Apply touchpad tuning to both full and split touchpads
        listOf(binding.fullTouchpadView, binding.splitTouchpadView).forEach { pad ->
            pad.sensitivity = s.pointerSensitivity
            pad.accelerationEnabled = s.pointerAcceleration
            pad.scrollSpeed = s.scrollSpeed
            pad.naturalScroll = s.naturalScroll
            pad.tapToClick = s.tapToClick
            pad.edgeScrollEnabled = s.showEdgeScrollZone
            pad.hapticFeedbackEnabledSetting = s.hapticFeedback
        }

        binding.fullMouseButtonBar.isVisible = s.showMouseButtons
        binding.splitMouseButtonBar.isVisible = s.showMouseButtons

        // Apply keyboard tuning
        listOf(binding.fullKeyboardView, binding.splitKeyboardView).forEach { kb ->
            kb.hostOsPreset = s.hostOsPreset
            kb.hapticFeedbackEnabledSetting = s.hapticFeedback
        }

        // Responsive layout (handles rail visibility + split ordering + keyboard density)
        applyResponsiveLayout(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT, s)

        // Keep screen on
        if (s.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Landscape orientation lock (unless user explicitly opts into portrait rotation)
        val desiredOrientation = if (s.allowPortrait) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (requestedOrientation != desiredOrientation) {
            requestedOrientation = desiredOrientation
        }
    }

    private fun applyResponsiveLayout(
        portrait: Boolean,
        settings: AppSettings = prefs.settings.value
    ) {
        isPortrait = portrait
        val metrics = resources.displayMetrics
        val density = metrics.density
        val screenWidthDp = metrics.widthPixels / density
        val screenAspect = metrics.widthPixels.toFloat() / metrics.heightPixels.coerceAtLeast(1).toFloat()

        // 1. Top Bar: 2 rows only on narrow portrait phones (< 560dp); 1 row on tablets & landscape phones
        if (screenWidthDp < 560f) {
            reparentView(binding.modeSwitcherGroup, binding.topRowSecondary)
            binding.modeSwitcherGroup.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (34 * density).toInt()
            )
            binding.topRowSecondary.isVisible = true
            binding.topSpacerRight.isVisible = false
            binding.tvConnectionStatus.maxWidth = (150 * density).toInt()

            listOf(binding.tabTrackpad, binding.tabSplit, binding.tabKeyboard, binding.tabTablet).forEach { tab ->
                tab.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }
        } else {
            reparentView(binding.modeSwitcherGroup, binding.topControlBar, insertIndex = 2)
            binding.modeSwitcherGroup.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (34 * density).toInt()
            )
            binding.topRowSecondary.isVisible = false
            binding.topSpacerRight.isVisible = true
            binding.tvConnectionStatus.maxWidth = (190 * density).toInt()

            setFixedTabWidth(binding.tabTrackpad, (72 * density).toInt())
            setFixedTabWidth(binding.tabSplit, (64 * density).toInt())
            setFixedTabWidth(binding.tabKeyboard, (64 * density).toInt())
            setFixedTabWidth(binding.tabTablet, (68 * density).toInt())
        }

        // 2. Trackpad Mode Shortcut Rail: Left vertical (landscape) vs Top horizontal (portrait)
        applyRailOrientation(
            container = binding.trackpadModeContainer,
            railButtons = binding.trackpadRailButtons,
            landscapeScroll = binding.shortcutRailScroll,
            portraitScroll = binding.trackpadPortraitRailScroll,
            mainPanel = binding.trackpadMainColumn,
            showRail = settings.showShortcutRail,
            portrait = portrait,
            density = density
        )

        // 3. Tablet Mode Artist Deck: Wide 6-row ExpressKeys aligned inside active drawing bounds (landscape) vs top horizontal bar (portrait)
        applyTabletRailLayout(
            portrait = portrait,
            density = density,
            screenWidthDp = screenWidthDp
        )

        // 4. Split Mode: side-by-side on wide phones (>= 1.75 aspect); top/bottom stack on tablets, foldables & portrait
        val verticalSplit = screenAspect < 1.75f
        applySplitContainerLayout(verticalSplit, settings.splitLeftHanded, density, screenWidthDp)

        // 5. Full Keyboard Mode density: FULL whenever width >= 540dp (landscape phones + all tablets), COMPACT on narrow portrait
        binding.fullKeyboardView.maxVerticalStretchRatio = 1.0f
        binding.fullKeyboardView.layoutDensity = if (screenWidthDp < 540f) {
            HidKeyboardView.LayoutDensity.COMPACT
        } else {
            HidKeyboardView.LayoutDensity.FULL
        }
    }

    private fun applyRailOrientation(
        container: LinearLayout,
        railButtons: LinearLayout,
        landscapeScroll: ViewGroup,
        portraitScroll: ViewGroup,
        mainPanel: View,
        showRail: Boolean,
        portrait: Boolean,
        density: Float
    ) {
        if (portrait) {
            container.orientation = LinearLayout.VERTICAL
            reparentView(railButtons, portraitScroll)
            railButtons.orientation = LinearLayout.HORIZONTAL
            railButtons.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            for (i in 0 until railButtons.childCount) {
                val child = railButtons.getChildAt(i)
                child.layoutParams = LinearLayout.LayoutParams(
                    (56 * density).toInt(),
                    (34 * density).toInt()
                ).apply {
                    marginEnd = if (i < railButtons.childCount - 1) (5 * density).toInt() else 0
                    bottomMargin = 0
                }
            }
            portraitScroll.isVisible = showRail
            landscapeScroll.isVisible = false
            mainPanel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        } else {
            container.orientation = LinearLayout.HORIZONTAL
            reparentView(railButtons, landscapeScroll)
            railButtons.orientation = LinearLayout.VERTICAL
            railButtons.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            for (i in 0 until railButtons.childCount) {
                val child = railButtons.getChildAt(i)
                child.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (36 * density).toInt()
                ).apply {
                    bottomMargin = if (i < railButtons.childCount - 1) (4 * density).toInt() else 0
                    marginEnd = 0
                }
            }
            landscapeScroll.isVisible = showRail
            portraitScroll.isVisible = false
            mainPanel.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )
        }
    }

    private fun applyTabletRailLayout(
        portrait: Boolean,
        density: Float,
        screenWidthDp: Float
    ) {
        isTabletPortraitLayout = portrait
        val railButtons = binding.tabletRailButtons

        if (portrait) {
            binding.tabletModeContainer.orientation = LinearLayout.VERTICAL
            reparentView(railButtons, binding.tabletPortraitRailScroll)
            railButtons.orientation = LinearLayout.HORIZONTAL
            railButtons.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            val gapPx = (5 * density).toInt()
            for (i in 0 until railButtons.childCount) {
                val child = railButtons.getChildAt(i)
                child.layoutParams = LinearLayout.LayoutParams(
                    (70 * density).toInt(),
                    (38 * density).toInt()
                ).apply {
                    marginEnd = if (i < railButtons.childCount - 1) gapPx else 0
                    bottomMargin = 0
                }
            }
            binding.tabletPortraitRailScroll.isVisible = true
            binding.tabletLandscapeRailWrapper.isVisible = false
            binding.drawingTabletView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        } else {
            binding.tabletModeContainer.orientation = LinearLayout.HORIZONTAL
            val railWidthDp = if (screenWidthDp >= 900f) 68f else 62f
            binding.tabletLandscapeRailWrapper.layoutParams = LinearLayout.LayoutParams(
                (railWidthDp * density).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                marginEnd = (6 * density).toInt()
            }

            reparentView(railButtons, binding.tabletShortcutRailScroll)
            railButtons.orientation = LinearLayout.VERTICAL
            railButtons.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            binding.tabletLandscapeRailWrapper.isVisible = true
            binding.tabletPortraitRailScroll.isVisible = false
            binding.drawingTabletView.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )

            lastAppliedTabletRailTop = -1
            lastAppliedTabletRailHeight = -1
            lastAppliedTabletBtnHeight = -1
            syncTabletRailVerticalBounds(binding.drawingTabletView.getActiveRectCopy())
        }
    }

    private fun syncTabletRailVerticalBounds(activeRect: RectF) {
        if (isTabletPortraitLayout || activeRect.height() <= 1f) return
        val density = resources.displayMetrics.density
        val gapPx = (4 * density).toInt()
        val minBtnHeightPx = (34 * density).toInt()
        val railButtons = binding.tabletRailButtons
        val metrics = DrawingTabletView.computeSingleColumnRailMetrics(
            activeTop = activeRect.top,
            activeBottom = activeRect.bottom,
            buttonCount = railButtons.childCount,
            gapPx = gapPx,
            minButtonHeightPx = minBtnHeightPx
        )
        if (metrics.viewportHeightPx <= 0) return
        if (metrics.topMarginPx == lastAppliedTabletRailTop &&
            metrics.viewportHeightPx == lastAppliedTabletRailHeight &&
            metrics.buttonHeightPx == lastAppliedTabletBtnHeight
        ) {
            return
        }

        lastAppliedTabletRailTop = metrics.topMarginPx
        lastAppliedTabletRailHeight = metrics.viewportHeightPx
        lastAppliedTabletBtnHeight = metrics.buttonHeightPx

        val applyParams = Runnable {
            binding.tabletShortcutRailScroll.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                metrics.viewportHeightPx
            ).apply {
                topMargin = metrics.topMarginPx
            }
            for (i in 0 until railButtons.childCount) {
                val child = railButtons.getChildAt(i)
                child.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    metrics.buttonHeightPx
                ).apply {
                    bottomMargin = if (i < railButtons.childCount - 1) gapPx else 0
                    marginEnd = 0
                }
            }
        }
        if (railButtons.isInLayout ||
            binding.tabletShortcutRailScroll.isInLayout ||
            binding.drawingTabletView.isInLayout
        ) {
            binding.tabletShortcutRailScroll.post(applyParams)
        } else {
            applyParams.run()
        }
    }

    private fun applySplitContainerLayout(
        verticalSplit: Boolean,
        leftHanded: Boolean,
        density: Float,
        screenWidthDp: Float
    ) {
        val container = binding.splitModeContainer
        container.orientation = if (verticalSplit) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL

        val firstView: View
        val secondView: View
        if (verticalSplit) {
            if (leftHanded) {
                firstView = binding.splitKeyboardView
                secondView = binding.splitTouchpadColumn
            } else {
                firstView = binding.splitTouchpadColumn
                secondView = binding.splitKeyboardView
            }
            binding.splitTouchpadColumn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.48f
            )
            binding.splitDivider.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (6 * density).toInt()
            )
            binding.splitKeyboardView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.52f
            )
            binding.splitKeyboardView.maxVerticalStretchRatio = if (screenWidthDp < 540f) {
                1.65f
            } else {
                1.0f
            }
            binding.splitKeyboardView.layoutDensity = if (screenWidthDp >= 680f) {
                HidKeyboardView.LayoutDensity.FULL
            } else {
                HidKeyboardView.LayoutDensity.COMPACT
            }
        } else {
            if (leftHanded) {
                firstView = binding.splitTouchpadColumn
                secondView = binding.splitKeyboardView
            } else {
                firstView = binding.splitKeyboardView
                secondView = binding.splitTouchpadColumn
            }
            binding.splitKeyboardView.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.65f
            )
            binding.splitDivider.layoutParams = LinearLayout.LayoutParams(
                (6 * density).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            binding.splitTouchpadColumn.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.35f
            )
            binding.splitKeyboardView.maxVerticalStretchRatio = 1.75f
            binding.splitKeyboardView.layoutDensity = HidKeyboardView.LayoutDensity.COMPACT
        }

        if (container.childCount != 3 || container.getChildAt(0) !== firstView) {
            container.removeAllViews()
            container.addView(firstView)
            container.addView(binding.splitDivider)
            container.addView(secondView)
        }
    }

    private fun reparentView(view: View, targetParent: ViewGroup, insertIndex: Int = -1) {
        if (view.parent === targetParent) return
        (view.parent as? ViewGroup)?.removeView(view)
        if (insertIndex in 0..targetParent.childCount) {
            targetParent.addView(view, insertIndex)
        } else {
            targetParent.addView(view)
        }
    }

    private fun setFixedTabWidth(tab: TextView, widthPx: Int) {
        tab.layoutParams = LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT, 0f)
    }

    private fun updateModeTab(tab: TextView, selected: Boolean) {
        if (selected) {
            tab.setBackgroundResource(R.drawable.bg_segment_active)
            tab.setTextColor(ContextCompat.getColor(this, R.color.bg_obsidian))
        } else {
            tab.background = null
            tab.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun showBanner(message: String, actionLabel: String?, action: (() -> Unit)?) {
        binding.actionBanner.isVisible = true
        binding.tvBannerMessage.text = message
        if (actionLabel != null && action != null) {
            binding.btnBannerAction.isVisible = true
            binding.btnBannerAction.text = actionLabel
            currentBannerAction = action
        } else {
            binding.btnBannerAction.isVisible = false
            currentBannerAction = null
        }
    }

    private fun hideBanner() {
        binding.actionBanner.isVisible = false
        currentBannerAction = null
    }

    private fun requestRequiredPermissions() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_SCAN)
            } else {
                add(Manifest.permission.BLUETOOTH)
                add(Manifest.permission.BLUETOOTH_ADMIN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(permissions)
    }
}
