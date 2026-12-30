package com.airdeck.hid.hid

import com.airdeck.hid.R

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.airdeck.hid.util.DeviceCapabilities
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class HidConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING
}

data class BondedDeviceInfo(
    val name: String,
    val address: String,
    @androidx.annotation.StringRes val deviceClassLabel: Int
)

data class HidLedState(
    val numLock: Boolean = false,
    val capsLock: Boolean = false,
    val scrollLock: Boolean = false
)

data class HidState(
    val bluetoothSupported: Boolean = true,
    val bluetoothEnabled: Boolean = false,
    val hasPermissions: Boolean = false,
    val isAppRegistered: Boolean = false,
    val connectionState: HidConnectionState = HidConnectionState.DISCONNECTED,
    val connectedDeviceName: String? = null,
    val connectedDeviceAddress: String? = null,
    val bondedDevices: List<BondedDeviceInfo> = emptyList(),
    val ledState: HidLedState = HidLedState(),
    @androidx.annotation.StringRes val statusMessage: Int = R.string.offline
)

/**
 * Application-scoped singleton controller managing Android BluetoothHidDevice registration,
 * host connections, LED feedback, and ordered HID input report dispatch.
 */
object BluetoothHidController {

    private const val TAG = "AirDeckHidCtrl"
    private const val CONNECT_TIMEOUT_MS = 22_000L
    private const val KEYBOARD_MIN_INTERVAL_MS = 10L
    private const val KEYBOARD_RELEASE_CONFIRM_MS = 35L

    private val _state = MutableStateFlow(HidState())
    val state: StateFlow<HidState> = _state.asStateFlow()

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "airdeck-hid-io").apply { isDaemon = true }
    }

    private val stateLock = Any()
    private val keyboardState = KeyboardReportState()
    private val mouseState = MouseReportState()
    private var lastConsumerReport = buildConsumerReport(HidKeyCodes.CONSUMER_RELEASE)
    private var lastPenReport = PenReportBuilder.buildOutOfRangeReport()
    private var penInRange = false
    private var lastPenFlags = 0
    private var lastPenInverted = false

    @Volatile
    private var pendingPenReport: ByteArray? = null
    private val penDispatchScheduled = AtomicBoolean(false)

    private var appContext: Context? = null
    private var bluetoothAdapter: BluetoothAdapter? = null
    private val reportDispatcher = ioExecutor.asCoroutineDispatcher()
    @Volatile private var textSession = Any()
    @Volatile private var hidDevice: BluetoothHidDevice? = null
    @Volatile private var connectedHost: BluetoothDevice? = null
        set(value) {
            if (field != value) textSession = Any()
            field = value
        }
    private val initialized = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)

    @Volatile
    private var pendingConnectAddress: String? = null
    @Volatile
    private var connectingHost: BluetoothDevice? = null
    private val proxyRequested = AtomicBoolean()
    private val registrationPending = AtomicBoolean()
    private val registrationTimeout = Runnable {
        if (registrationPending.getAndSet(false) && !_state.value.isAppRegistered) {
            endAttempt(R.string.register_failed)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastKeyboardSendUptimeMs = 0L
    private val keyboardReleaseConfirmRunnable = Runnable {
        val confirmReport: ByteArray?
        synchronized(stateLock) {
            confirmReport = if (keyboardState.activeKeyCount() == 0) {
                keyboardState.buildReport()
            } else {
                null
            }
        }
        if (confirmReport != null) {
            sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, confirmReport)
        }
    }
    private val connectTimeoutRunnable = Runnable {
        syncConnectedHostFromProxy()
        if (_state.value.connectionState == HidConnectionState.CONNECTING ||
            _state.value.connectionState == HidConnectionState.DISCONNECTING) {
            val target = connectingHost
            endAttempt(R.string.timeout_host)
            if (target != null && hasConnectPermission()) {
                try { hidDevice?.disconnect(target) } catch (_: SecurityException) { }
            }
        }
    }

    private fun armTimeout() {
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        mainHandler.postDelayed(connectTimeoutRunnable, CONNECT_TIMEOUT_MS)
    }

    private fun endAttempt(@androidx.annotation.StringRes message: Int) {
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        pendingConnectAddress = null
        connectingHost = null
        _state.update {
            it.copy(
                connectionState = if (connectedHost == null) HidConnectionState.DISCONNECTED
                    else HidConnectionState.CONNECTED,
                statusMessage = message
            )
        }
    }

    private fun resumePending() {
        val address = pendingConnectAddress ?: return
        mainHandler.postDelayed({
            if (pendingConnectAddress == address && _state.value.isAppRegistered) {
                pendingConnectAddress = null
                connect(address)
            }
        }, 250L)
    }

    private val sdpSettings = BluetoothHidDeviceAppSdpSettings(
        HidDescriptor.SDP_NAME,
        HidDescriptor.SDP_DESCRIPTION,
        HidDescriptor.SDP_PROVIDER,
        BluetoothHidDevice.SUBCLASS1_COMBO,
        HidDescriptor.forDevice(DeviceCapabilities.isTabletModeSupported())
    )

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hidDevice = proxy as? BluetoothHidDevice
            proxyRequested.set(false)
            Log.d(TAG, "HID_DEVICE profile proxy connected")
            registerHidAppIfReady()
            syncConnectedHostFromProxy()
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            Log.d(TAG, "HID_DEVICE profile proxy disconnected")
            mainHandler.removeCallbacks(connectTimeoutRunnable)
            hidDevice = null
            proxyRequested.set(false)
            registrationPending.set(false)
            connectingHost = null
            connectedHost = null
            pendingConnectAddress = null
            _state.update {
                it.copy(
                    isAppRegistered = false,
                    connectionState = HidConnectionState.DISCONNECTED,
                    connectedDeviceName = null,
                    connectedDeviceAddress = null,
                    statusMessage = R.string.service_lost
                )
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            Log.d(TAG, "onAppStatusChanged registered=$registered")
            mainHandler.removeCallbacks(registrationTimeout)
            registrationPending.set(false)
            if (!registered) {
                pendingConnectAddress = null
                connectedHost = null
                connectingHost = null
                _state.update { it.copy(connectionState = HidConnectionState.DISCONNECTED,
                    connectedDeviceAddress = null, connectedDeviceName = null, isAppRegistered = false) }
            }
            _state.update {
                it.copy(
                    isAppRegistered = registered,
                    statusMessage = if (registered) {
                        if (it.connectionState == HidConnectionState.CONNECTED) {
                            it.statusMessage
                        } else {
                            R.string.ready_host
                        }
                    } else {
                        R.string.unregistered
                    }
                )
            }
            if (registered) {
                syncConnectedHostFromProxy()
                resumePending()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            val devName = safeDeviceName(device)
            val devAddr = device?.address
            Log.d(TAG, "onConnectionStateChanged state=$state")
            val previous = _state.value.connectionState
            if (state == BluetoothProfile.STATE_DISCONNECTED) {
                val active = connectedHost ?: connectingHost
                if (active != null && device != active) return
                if (active == null && previous == HidConnectionState.DISCONNECTED) return
            }
            textSession = Any()

            val mapped = when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    mainHandler.removeCallbacks(connectTimeoutRunnable)
                    connectingHost = null
                    connectedHost = device
                    HidConnectionState.CONNECTED
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    connectingHost = device
                    armTimeout()
                    HidConnectionState.CONNECTING
                }
                BluetoothProfile.STATE_DISCONNECTING -> {
                    HidConnectionState.DISCONNECTING
                }
                else -> {
                    mainHandler.removeCallbacks(connectTimeoutRunnable)
                    connectedHost = null
                    connectingHost = null
                    synchronized(stateLock) {
                        keyboardState.clear()
                        mouseState.clearButtons()
                        lastConsumerReport = buildConsumerReport(HidKeyCodes.CONSUMER_RELEASE)
                        lastPenReport = PenReportBuilder.buildOutOfRangeReport()
                        penInRange = false
                        lastPenFlags = 0
                        lastPenInverted = false
                        pendingPenReport = null
                    }
                    HidConnectionState.DISCONNECTED
                }
            }

            val message = when (mapped) {
                HidConnectionState.CONNECTED -> R.string.connected
                HidConnectionState.CONNECTING -> R.string.connecting
                HidConnectionState.DISCONNECTING -> R.string.disconnecting
                HidConnectionState.DISCONNECTED -> if (previous == HidConnectionState.CONNECTING)
                    R.string.failed_host else R.string.waiting_host
            }

            _state.update {
                it.copy(
                    connectionState = mapped,
                    connectedDeviceName = if (mapped == HidConnectionState.CONNECTED) devName else null,
                    connectedDeviceAddress = if (mapped == HidConnectionState.CONNECTED) devAddr else null,
                    ledState = if (mapped == HidConnectionState.DISCONNECTED) HidLedState() else it.ledState,
                    statusMessage = message
                )
            }
            refreshBondedDevices()

            if (mapped == HidConnectionState.DISCONNECTED) {
                resumePending()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val hid = hidDevice ?: return
            if (device == null || device != connectedHost || !hasConnectPermission()) return
            val reportData = synchronized(stateLock) {
                when (id.toInt()) {
                    HidDescriptor.REPORT_ID_KEYBOARD -> keyboardState.buildReport()
                    HidDescriptor.REPORT_ID_MOUSE -> mouseState.buildReport()
                    HidDescriptor.REPORT_ID_CONSUMER -> lastConsumerReport
                    HidDescriptor.REPORT_ID_PEN -> lastPenReport.takeIf { DeviceCapabilities.isTabletModeSupported() }
                    else -> null
                }
            }
            try {
                if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && reportData != null) {
                    hid.replyReport(device, type, id, reportData)
                } else {
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "onGetReport SecurityException", e)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            val hid = hidDevice ?: return
            if (device == null || device != connectedHost || !hasConnectPermission()) return
            val mask = if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT) {
                parseKeyboardLedMask(id.toInt(), data)
            } else null
            try {
                if (mask == null) {
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                } else {
                    updateLedMask(mask)
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "onSetReport SecurityException", e)
            }
        }

        override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
            if (device == null || device != connectedHost) return
            parseKeyboardLedMask(reportId.toInt(), data)?.let { updateLedMask(it) }
        }

        @SuppressLint("MissingPermission")
        override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
            Log.d(TAG, "onSetProtocol protocol=$protocol")
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = btState == BluetoothAdapter.STATE_ON
                    _state.update {
                        it.copy(
                            bluetoothEnabled = enabled,
                            statusMessage = if (enabled) R.string.bt_on else R.string.bt_off
                        )
                    }
                    if (enabled) {
                        ensureProfileProxy()
                        refreshBondedDevices()
                    } else {
                        connectingHost = null
                        pendingConnectAddress = null
                        registrationPending.set(false)
                        proxyRequested.set(false)
                        mainHandler.removeCallbacks(connectTimeoutRunnable)
                        connectedHost = null
                        _state.update {
                            it.copy(
                                isAppRegistered = false,
                                connectionState = HidConnectionState.DISCONNECTED,
                                connectedDeviceName = null,
                                connectedDeviceAddress = null
                            )
                        }
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    refreshBondedDevices()
                }
            }
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx

        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        bluetoothAdapter = adapter

        if (adapter == null) {
            _state.update {
                it.copy(
                    bluetoothSupported = false,
                    bluetoothEnabled = false,
                    statusMessage = R.string.no_hw
                )
            }
            return
        }

        if (receiverRegistered.compareAndSet(false, true)) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(ctx, btReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        initialized.set(true)
        syncStateFromSystem()
    }

    fun syncStateFromSystem() {
        val adapter = bluetoothAdapter ?: return
        val hasPerm = hasRequiredPermissions()
        val enabled = adapter.isEnabled
        _state.update {
            it.copy(
                bluetoothSupported = true,
                bluetoothEnabled = enabled,
                hasPermissions = hasPerm,
                statusMessage = when {
                    !hasPerm -> R.string.allow_bt
                    !enabled -> R.string.enable_hint
                    it.connectionState != HidConnectionState.DISCONNECTED -> it.statusMessage
                    it.isAppRegistered -> R.string.ready_host
                    else -> R.string.initializing
                }
            )
        }
        if (hasPerm && enabled) {
            ensureProfileProxy()
            syncConnectedHostFromProxy()
            refreshBondedDevices()
        }
    }

    fun onPermissionsGranted() {
        syncStateFromSystem()
    }

    fun hasRequiredPermissions(): Boolean {
        val ctx = appContext ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) &&
                hasPermission(ctx, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            hasPermission(ctx, Manifest.permission.BLUETOOTH) &&
                hasPermission(ctx, Manifest.permission.BLUETOOTH_ADMIN)
        }
    }

    fun hasConnectPermission(): Boolean {
        val ctx = appContext ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            hasPermission(ctx, Manifest.permission.BLUETOOTH)
        }
    }

    private fun hasScanPermission(): Boolean {
        val ctx = appContext ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasPermission(ctx, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            hasPermission(ctx, Manifest.permission.BLUETOOTH_ADMIN)
        }
    }

    private fun hasPermission(ctx: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureProfileProxy() {
        val ctx = appContext ?: return
        val adapter = bluetoothAdapter ?: return
        if (!hasConnectPermission() || !adapter.isEnabled) return

        if (hidDevice == null) {
            if (!proxyRequested.compareAndSet(false, true)) return
            if (!adapter.getProfileProxy(ctx, serviceListener, BluetoothProfile.HID_DEVICE)) {
                proxyRequested.set(false)
                endAttempt(R.string.no_hid)
            } else {
                mainHandler.postDelayed({
                    if (hidDevice == null) proxyRequested.set(false)
                }, 5000L)
            }
        } else {
            registerHidAppIfReady()
        }
    }

    @SuppressLint("MissingPermission")
    private fun syncConnectedHostFromProxy() {
        val hid = hidDevice ?: return
        if (!hasConnectPermission()) return
        try {
            val active = hid.getDevicesMatchingConnectionStates(
                intArrayOf(BluetoothProfile.STATE_CONNECTED, BluetoothProfile.STATE_CONNECTING)
            )
            val connectedDev = active.firstOrNull {
                hid.getConnectionState(it) == BluetoothProfile.STATE_CONNECTED
            }
            if (connectedDev != null) {
                mainHandler.removeCallbacks(connectTimeoutRunnable)
                connectingHost = null
                connectedHost = connectedDev
                val devName = safeDeviceName(connectedDev)
                val devAddr = connectedDev.address
                _state.update {
                    it.copy(
                        connectionState = HidConnectionState.CONNECTED,
                        connectedDeviceName = devName,
                        connectedDeviceAddress = devAddr,
                        statusMessage = R.string.connected
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "syncConnectedHostFromProxy SecurityException", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerHidAppIfReady() {
        val hid = hidDevice ?: return
        val adapter = bluetoothAdapter ?: return
        if (!hasConnectPermission() || !adapter.isEnabled) return
        if (_state.value.isAppRegistered || !registrationPending.compareAndSet(false, true)) return
        // Samsung may return false and still signal success in onAppStatusChanged.
        mainHandler.removeCallbacks(registrationTimeout)
        mainHandler.postDelayed(registrationTimeout, 5000L)

        try {
            val ok = hid.registerApp(sdpSettings, null, null, ioExecutor, hidCallback)
            Log.d(TAG, "registerApp initiated=$ok")
        } catch (e: SecurityException) {
            registrationPending.set(false)
            endAttempt(R.string.nearby)
        }
    }

    @SuppressLint("MissingPermission")
    fun reRegisterHidApp() {
        pendingConnectAddress = null
        connectingHost = null
        registrationPending.set(false)
        mainHandler.removeCallbacks(registrationTimeout)
        val hid = hidDevice
        val adapter = bluetoothAdapter ?: return
        if (!hasConnectPermission() || !adapter.isEnabled) return
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        releaseAllInputs()
        if (hid == null) {
            ensureProfileProxy()
            return
        }
        try {
            hid.unregisterApp()
        } catch (e: SecurityException) {
            Log.w(TAG, "unregisterApp SecurityException", e)
        } catch (e: Exception) {
            Log.w(TAG, "unregisterApp error", e)
        }
        connectedHost = null
        _state.update {
            it.copy(
                isAppRegistered = false,
                connectionState = HidConnectionState.DISCONNECTED,
                connectedDeviceName = null,
                connectedDeviceAddress = null,
                statusMessage = R.string.resetting
            )
        }
        mainHandler.postDelayed({ registerHidAppIfReady() }, 300L)
    }

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices() {
        val adapter = bluetoothAdapter ?: return
        if (!hasConnectPermission()) return
        try {
            val devices = adapter.bondedDevices
                ?.map { dev ->
                    val name = dev.name?.takeIf { it.isNotBlank() } ?: ""
                    val cls = describeDeviceClass(dev.bluetoothClass?.majorDeviceClass)
                    BondedDeviceInfo(name = name, address = dev.address, deviceClassLabel = cls)
                }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()
            _state.update { it.copy(bondedDevices = devices) }
        } catch (e: SecurityException) {
            Log.w(TAG, "refreshBondedDevices SecurityException", e)
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val adapter = bluetoothAdapter ?: return
        if (!hasConnectPermission() || !adapter.isEnabled) return

        if (connectingHost != null || pendingConnectAddress != null) return
        if (hasScanPermission()) {
            try {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
            } catch (_: SecurityException) {
            }
        }

        if (connectedHost?.address == address &&
            _state.value.connectionState == HidConnectionState.CONNECTED
        ) {
            syncConnectedHostFromProxy()
            return
        }

        if (hidDevice == null || !_state.value.isAppRegistered) {
            pendingConnectAddress = address
            armTimeout()
            _state.update {
                it.copy(
                    connectionState = HidConnectionState.CONNECTING,
                    statusMessage = R.string.starting
                )
            }
            ensureProfileProxy()
            return
        }

        try {
            val device = adapter.getRemoteDevice(address)
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                endAttempt(R.string.expired)
                refreshBondedDevices()
                return
            }
            connectDeviceInternal(device)
        } catch (e: IllegalArgumentException) {
            endAttempt(R.string.invalid_address)
        } catch (_: SecurityException) {
            endAttempt(R.string.retry_perm)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectDeviceInternal(device: BluetoothDevice) {
        val hid = hidDevice ?: return
        if (!hasConnectPermission()) return
        try {
            val current = connectedHost
            if (current != null && current.address != device.address) {
                pendingConnectAddress = device.address
                _state.update {
                    it.copy(
                        connectionState = HidConnectionState.DISCONNECTING,
                        statusMessage = R.string.switch_host
                    )
                }
                armTimeout()
                if (!hid.disconnect(current)) endAttempt(R.string.cannot_switch)
                return
            }

            connectingHost = device

            _state.update { it.copy(connectionState = HidConnectionState.CONNECTING,
                statusMessage = R.string.connecting) }
            armTimeout()
            if (!hid.connect(device) && connectingHost == device) {
                // Some stacks signal acceptance only through the state callback.
                mainHandler.postDelayed({
                    if (connectingHost == device && hasConnectPermission()) {
                        try {
                            if (hid.getConnectionState(device) == BluetoothProfile.STATE_DISCONNECTED) {
                                endAttempt(R.string.rejected)
                            }
                        } catch (_: SecurityException) {
                            endAttempt(R.string.retry_perm)
                        }
                    }
                }, 1200L)
            }
        } catch (_: SecurityException) {
            endAttempt(R.string.retry_perm)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        pendingConnectAddress = null
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        releaseAllInputs()
        val hid = hidDevice ?: return
        val host = connectedHost ?: connectingHost
        if (host == null) {
            endAttempt(R.string.cancelled)
            return
        }
        if (!hasConnectPermission()) return
        try {
            _state.update { it.copy(connectionState = HidConnectionState.DISCONNECTING,
                statusMessage = R.string.disconnecting) }
            armTimeout()
            if (!hid.disconnect(host)) endAttempt(R.string.disconnect_rejected)
        } catch (e: SecurityException) {
            endAttempt(R.string.disconnect_failed)
        }
    }

    fun reconnectLastDevice(lastAddress: String?) {
        if (lastAddress.isNullOrBlank()) return
        if (_state.value.connectionState == HidConnectionState.DISCONNECTED &&
            _state.value.hasPermissions &&
            _state.value.bluetoothEnabled
        ) {
            connect(lastAddress)
        }
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val bytes = synchronized(stateLock) {
            mouseState.buildReport(dx = dx, dy = dy)
        }
        sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, bytes)
    }

    fun sendMouseScroll(vWheel: Int, hWheel: Int) {
        if (vWheel == 0 && hWheel == 0) return
        val bytes = synchronized(stateLock) {
            mouseState.buildReport(vWheel = vWheel, hWheel = hWheel)
        }
        sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, bytes)
    }

    fun setMouseButton(buttonMask: Int, pressed: Boolean) {
        val bytes = synchronized(stateLock) {
            if (!mouseState.setButton(buttonMask, pressed)) return
            mouseState.buildReport()
        }
        sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, bytes)
    }

    fun clickMouseButton(buttonMask: Int) {
        val pressBytes: ByteArray
        val releaseBytes: ByteArray
        synchronized(stateLock) {
            mouseState.setButton(buttonMask, true)
            pressBytes = mouseState.buildReport()
            mouseState.setButton(buttonMask, false)
            releaseBytes = mouseState.buildReport()
        }
        sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, pressBytes)
        sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, releaseBytes)
    }

    fun setKeyPressed(keyCode: Int, pressed: Boolean) {
        val bytes: ByteArray
        val activeCountAfter: Int
        synchronized(stateLock) {
            if (!keyboardState.setKeyPressed(keyCode, pressed)) return
            bytes = keyboardState.buildReport()
            activeCountAfter = keyboardState.activeKeyCount()
        }
        mainHandler.removeCallbacks(keyboardReleaseConfirmRunnable)
        if (keyCode == HidKeyCodes.KEY_CAPS_LOCK && pressed) {
            // Optimistic toggle for hosts (e.g. Android tablets) that omit BT HID LED Output reports
            _state.update { it.copy(ledState = it.ledState.copy(capsLock = !it.ledState.capsLock)) }
        }
        sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, bytes)
        if (!pressed && activeCountAfter == 0) {
            mainHandler.postDelayed(keyboardReleaseConfirmRunnable, KEYBOARD_RELEASE_CONFIRM_MS)
        }
    }

    fun setModifierMask(modifierMask: Int) {
        val bytes = synchronized(stateLock) {
            if (!keyboardState.setModifierMask(modifierMask)) return
            keyboardState.buildReport()
        }
        sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, bytes)
    }

    fun tapKeyCombo(modifierMask: Int, keyCode: Int) {
        mainHandler.removeCallbacks(keyboardReleaseConfirmRunnable)
        val pressReport: ByteArray
        val releaseReport: ByteArray
        synchronized(stateLock) {
            val prevMod = keyboardState.modifierMask
            keyboardState.setModifierMask(modifierMask)
            keyboardState.setKeyPressed(keyCode, true)
            pressReport = keyboardState.buildReport()

            keyboardState.setKeyPressed(keyCode, false)
            keyboardState.setModifierMask(prevMod)
            releaseReport = keyboardState.buildReport()
        }
        sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, pressReport)
        sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, releaseReport)
    }

    fun sendConsumerKey(usageCode: Int) {
        val press = buildConsumerReport(usageCode)
        val release = buildConsumerReport(HidKeyCodes.CONSUMER_RELEASE)
        synchronized(stateLock) {
            lastConsumerReport = release
        }
        sendReportAsync(HidDescriptor.REPORT_ID_CONSUMER, press)
        sendReportAsync(HidDescriptor.REPORT_ID_CONSUMER, release)
    }

    suspend fun typeAsciiText(
        text: String,
        charDelayMs: Long = 16L,
        onProgress: ((sent: Int, total: Int) -> Unit)? = null
    ): Int {
        val session = textSession
        val host = connectedHost ?: return 0
        val hid = hidDevice ?: return 0
        val keyEvents = text.mapNotNull { HidKeyCodes.charToHid(it) }
        val total = keyEvents.size
        var sent = 0
        for ((mod, key) in keyEvents) {
            // Queue only one pair. Always attempt key-up on the original host.
            val accepted = withContext(reportDispatcher) {
                if (connectedHost != host || hidDevice !== hid ||
                    _state.value.connectionState != HidConnectionState.CONNECTED ||
                    !hasConnectPermission()) return@withContext false
                submitTextKey(session, textSession, mod, key) { report ->
                    sendReportToHost(hid, host, HidDescriptor.REPORT_ID_KEYBOARD, report)
                }
            }
            if (!accepted) break
            sent++
            onProgress?.invoke(sent, total)
            delay(charDelayMs)
        }
        return sent
    }

    fun sendPenReport(
        inRange: Boolean,
        tipDown: Boolean,
        barrel: Boolean,
        eraser: Boolean,
        normX: Float,
        normY: Float,
        pressure: Float,
        xTiltDeg: Int = 0,
        yTiltDeg: Int = 0
    ) {
        val report = PenReportBuilder.buildPenReport(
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
        val newFlags = report[0].toInt() and 0xFF
        val newInverted = inRange && eraser
        val needInvertTransition: Boolean
        val stateChanged: Boolean
        synchronized(stateLock) {
            needInvertTransition = penInRange && inRange && (newInverted != lastPenInverted)
            stateChanged = newFlags != lastPenFlags
            lastPenFlags = newFlags
            lastPenInverted = newInverted
            penInRange = inRange
            lastPenReport = report
        }

        if (needInvertTransition) {
            pendingPenReport = null
            val seq = PenReportBuilder.buildInvertTransitionReports(
                tipDown = tipDown,
                barrel = barrel,
                eraser = eraser,
                normX = normX,
                normY = normY,
                pressure = pressure,
                xTiltDeg = xTiltDeg,
                yTiltDeg = yTiltDeg
            )
            sendPenSequenceAsync(seq)
        } else if (stateChanged) {
            // Discrete pen transitions (enter, tip down/up, barrel, leave) must never be coalesced away.
            pendingPenReport = null
            sendReportAsync(HidDescriptor.REPORT_ID_PEN, report, reliable = true)
        } else {
            // Coalesce high-frequency move/hover deltas so BT queue always gets the freshest point.
            pendingPenReport = report
            if (penDispatchScheduled.compareAndSet(false, true)) {
                ioExecutor.execute {
                    penDispatchScheduled.set(false)
                    val latest = pendingPenReport ?: return@execute
                    pendingPenReport = null
                    sendReportImmediate(HidDescriptor.REPORT_ID_PEN, latest)
                }
            }
        }
    }

    fun sendPenOutOfRange() {
        val report: ByteArray
        val wasInRange: Boolean
        synchronized(stateLock) {
            wasInRange = penInRange
            penInRange = false
            lastPenFlags = 0
            lastPenInverted = false
            pendingPenReport = null
            report = PenReportBuilder.buildOutOfRangeReport()
            lastPenReport = report
        }
        if (wasInRange) {
            sendReportAsync(HidDescriptor.REPORT_ID_PEN, report, reliable = true)
        }
    }

    fun releaseAllInputs() {
        textSession = Any()
        mainHandler.removeCallbacks(keyboardReleaseConfirmRunnable)
        var kbCleared = false
        var mouseCleared = false
        var penCleared = false
        val kbReport: ByteArray
        val mouseReport: ByteArray
        val penReport: ByteArray
        synchronized(stateLock) {
            kbCleared = keyboardState.clear()
            mouseCleared = mouseState.clearButtons()
            penCleared = penInRange
            penInRange = false
            lastPenFlags = 0
            lastPenInverted = false
            pendingPenReport = null
            kbReport = keyboardState.buildReport()
            mouseReport = mouseState.buildReport()
            penReport = PenReportBuilder.buildOutOfRangeReport()
            lastPenReport = penReport
        }
        if (kbCleared) {
            sendReportAsync(HidDescriptor.REPORT_ID_KEYBOARD, kbReport)
        }
        if (mouseCleared) {
            sendReportAsync(HidDescriptor.REPORT_ID_MOUSE, mouseReport)
        }
        if (penCleared) {
            sendReportAsync(HidDescriptor.REPORT_ID_PEN, penReport, reliable = true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendPenSequenceAsync(reports: List<ByteArray>) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        if (!hasConnectPermission()) return

        ioExecutor.execute {
            for (i in reports.indices) {
                sendReportToHost(hid, host, HidDescriptor.REPORT_ID_PEN, reports[i], reliable = true)
                if (i < reports.lastIndex) {
                    try {
                        Thread.sleep(if (i == 0) 12L else 6L)
                    } catch (_: InterruptedException) {
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendReportAsync(reportId: Int, data: ByteArray, reliable: Boolean = false) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        if (!hasConnectPermission()) return

        ioExecutor.execute {
            sendReportToHost(hid, host, reportId, data, reliable = reliable)
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendReportImmediate(reportId: Int, data: ByteArray) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        if (!hasConnectPermission()) return
        sendReportToHost(hid, host, reportId, data, reliable = false)
    }

    @SuppressLint("MissingPermission")
    private fun sendReportToHost(
        hid: BluetoothHidDevice,
        host: BluetoothDevice,
        reportId: Int,
        data: ByteArray,
        reliable: Boolean = false
    ): Boolean {
        if (reportId == HidDescriptor.REPORT_ID_KEYBOARD) {
            val elapsed = SystemClock.uptimeMillis() - lastKeyboardSendUptimeMs
            if (elapsed in 0 until KEYBOARD_MIN_INTERVAL_MS) {
                try {
                    Thread.sleep(KEYBOARD_MIN_INTERVAL_MS - elapsed)
                } catch (_: InterruptedException) {
                }
            }
        }
        val maxAttempts = if (reliable ||
            reportId == HidDescriptor.REPORT_ID_KEYBOARD ||
            reportId == HidDescriptor.REPORT_ID_CONSUMER
        ) 3 else 1

        for (attempt in 1..maxAttempts) {
            try {
                val ok = hid.sendReport(host, reportId, data)
                if (reportId == HidDescriptor.REPORT_ID_KEYBOARD) {
                    lastKeyboardSendUptimeMs = SystemClock.uptimeMillis()
                }
                if (ok || attempt == maxAttempts) {
                    if (!ok) {
                        Log.w(TAG, "sendReport returned false reportId=$reportId after $attempt attempts")
                    }
                    return ok
                }
                Thread.sleep(15L)
            } catch (e: SecurityException) {
                Log.w(TAG, "sendReport SecurityException")
                return false
            } catch (e: Exception) {
                Log.w(TAG, "sendReport error")
                return false
            }
        }
        return false
    }

    private fun updateLedMask(mask: Int) {
        _state.update {
            it.copy(
                ledState = HidLedState(
                    numLock = (mask and HidKeyCodes.LED_NUM_LOCK) != 0,
                    capsLock = (mask and HidKeyCodes.LED_CAPS_LOCK) != 0,
                    scrollLock = (mask and HidKeyCodes.LED_SCROLL_LOCK) != 0
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String? {
        if (device == null || !hasConnectPermission()) return null
        return try {
            device.name
        } catch (_: SecurityException) {
            null
        }
    }

    private fun describeDeviceClass(majorClass: Int?): Int = when (majorClass) {
        0x0100 -> R.string.computer
        0x0200 -> R.string.phone
        0x0400 -> R.string.media_device
        0x0500 -> R.string.peripheral
        0x0600 -> R.string.imaging
        else -> R.string.bt_device
    }
}
