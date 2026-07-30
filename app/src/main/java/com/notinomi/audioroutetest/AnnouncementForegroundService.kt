package com.notinomi.audioroutetest

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the app eligible to request audio focus while it waits for allowed notifications.
 *
 * Android 15+ only grants background audio-focus requests to a foreground app or foreground
 * service. This service is started solely from the visible product UI when the user enables the
 * master switch.
 */
class AnnouncementForegroundService : Service() {
    private lateinit var audioManager: AudioManager
    private var deviceCallbackRegistered = false
    private var targetConnected = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            handleDeviceConnectionChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            handleDeviceConnectionChanged()
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        createChannel()
        registerDeviceCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = NotificationPreferences(applicationContext)
        if (intent?.action == ACTION_STOP) {
            preferences.setEnabled(false)
            AppRuntime.clearRecentMessage()
            MessageBroadcastManager.shutdown()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            AppRuntime.log.add("BROADCAST", "FOREGROUND_SERVICE_STOPPED source=notification")
            return START_NOT_STICKY
        }
        if (!preferences.snapshot().enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!deviceCallbackRegistered) registerDeviceCallback()
        val snapshot = preferences.snapshot()
        if (
            snapshot.outputMode == NotificationPreferences.OutputMode.CAR &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            preferences.setEnabled(false)
            stopSelf()
            AppRuntime.log.add(
                "BROADCAST",
                "FOREGROUND_SERVICE_REJECTED reason=bluetooth_permission_missing",
            )
            return START_NOT_STICKY
        }

        runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                    if (snapshot.outputMode == NotificationPreferences.OutputMode.CAR) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    },
            )
        }.onFailure {
            preferences.setEnabled(false)
            AppRuntime.log.exception("BROADCAST", "FOREGROUND_SERVICE_START_FAILED", it)
            stopSelf()
            return START_NOT_STICKY
        }
        MessageBroadcastManager.initialize(applicationContext)
        AppRuntime.log.add("BROADCAST", "FOREGROUND_SERVICE_STARTED")
        return START_STICKY
    }

    override fun onDestroy() {
        if (deviceCallbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            deviceCallbackRegistered = false
        }
        MessageBroadcastManager.shutdown()
        AppRuntime.log.add("BROADCAST", "FOREGROUND_SERVICE_DESTROYED")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.broadcast_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.broadcast_notification_text)
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AnnouncementForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notinomi)
            .setContentTitle(getString(R.string.broadcast_notification_title))
            .setContentText(getString(R.string.broadcast_notification_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.broadcast_notification_stop),
                    stopIntent,
                ).build(),
            )
            .build()
    }

    private fun registerDeviceCallback() {
        if (
            deviceCallbackRegistered ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        targetConnected = isTargetConnected()
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        deviceCallbackRegistered = true
    }

    private fun handleDeviceConnectionChanged() {
        val connected = isTargetConnected()
        val snapshot = NotificationPreferences(applicationContext).snapshot()
        if (
            !targetConnected &&
            connected &&
            snapshot.enabled &&
            snapshot.outputMode == NotificationPreferences.OutputMode.CAR &&
            snapshot.replayMissedOnReconnect
        ) {
            AppRuntime.log.add("BROADCAST", "TARGET_DEVICE_RECONNECTED backfill=true")
            NotificationBackfillCoordinator.request()
        }
        targetConnected = connected
    }

    private fun isTargetConnected(): Boolean {
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val devices = runCatching {
            audioManager.availableCommunicationDevices.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }.getOrDefault(emptyList())
        val targetName = NotificationPreferences(applicationContext).snapshot().targetDeviceName
        return if (targetName == null) {
            devices.size == 1
        } else {
            devices.any { it.productName?.toString() == targetName }
        }
    }

    companion object {
        private const val CHANNEL_ID = "notinomi_realtime_broadcast"
        private const val NOTIFICATION_ID = 1101
        private const val ACTION_START =
            "com.notinomi.audioroutetest.action.START_REALTIME_BROADCAST"
        private const val ACTION_STOP =
            "com.notinomi.audioroutetest.action.STOP_REALTIME_BROADCAST"

        fun start(context: Context) {
            val intent = Intent(context, AnnouncementForegroundService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        @SuppressLint("ImplicitSamInstance")
        fun stop(context: Context) {
            context.stopService(Intent(context, AnnouncementForegroundService::class.java))
            MessageBroadcastManager.shutdown()
        }
    }
}
