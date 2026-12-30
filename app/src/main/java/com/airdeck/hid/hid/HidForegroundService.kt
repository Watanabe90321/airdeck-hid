package com.airdeck.hid.hid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.airdeck.hid.R
import com.airdeck.hid.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service keeping the Bluetooth HID connection responsive while the screen
 * stays active or momentarily switches apps.
 */
class HidForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        BluetoothHidController.start(applicationContext)

        val initialNotification = buildNotification(BluetoothHidController.state.value)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start foreground service cleanly", e)
            stopSelf()
            return
        }

        scope.launch {
            BluetoothHidController.state.collectLatest { state ->
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.notify(NOTIFICATION_ID, buildNotification(state))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_AND_STOP) {
            BluetoothHidController.disconnect()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        refreshLanguage()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val localized get() = androidx.core.content.ContextCompat.getContextForLanguage(this)

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLanguage()
    }

    private fun refreshLanguage() {
        createNotificationChannel()
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(BluetoothHidController.state.value))
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = localized.getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: HidState): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, HidForegroundService::class.java).apply {
            action = ACTION_DISCONNECT_AND_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (state.connectionState == HidConnectionState.CONNECTED) {
            localized.getString(R.string.connected_to,
                state.connectedDeviceName ?: localized.getString(R.string.bt_device))
        } else localized.getString(state.statusMessage)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bluetooth)
            .setContentTitle(localized.getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, localized.getString(R.string.action_disconnect), stopPending)
            .build()
    }

    companion object {
        private const val TAG = "HidForegroundService"
        private const val CHANNEL_ID = "airdeck_hid_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_DISCONNECT_AND_STOP = "com.airdeck.hid.ACTION_DISCONNECT_STOP"

        fun startSafely(context: Context) {
            if (!BluetoothHidController.hasConnectPermission()) return
            val intent = Intent(context, HidForegroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "startSafely failed", e)
            }
        }

        fun stopSafely(context: Context) {
            try {
                context.stopService(Intent(context, HidForegroundService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
