package com.sesame.app.wirelessadb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import com.sesame.app.R
import java.util.concurrent.Executors

/**
 * Watchdog foreground service, running only while Wireless ADB is ON.
 * Android turns wireless debugging off on reboot and Wi-Fi changes; this
 * service (started by the boot receiver or the toggle) watches the two
 * global settings and Wi-Fi connectivity and re-applies them, debounced,
 * with a single apply at a time. It never uses root: none exists at boot.
 */
class WirelessAdbService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var controller: WirelessAdbController
    private var observer: ContentObserver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var pendingApply: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = WirelessAdbController(this)
        createChannel(this)
        startForegroundCompat(buildNotification(getString(R.string.wireless_adb_notif_starting)))
        registerWatchers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!controller.desiredOn) {
            stopSelf()
            return START_NOT_STICKY
        }
        scheduleApply()
        return START_STICKY
    }

    override fun onDestroy() {
        pendingApply?.let(handler::removeCallbacks)
        observer?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
        networkCallback?.let { callback ->
            runCatching {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
            }
        }
        worker.shutdownNow()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun registerWatchers() {
        val obs = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = scheduleApply()
        }
        observer = obs
        listOf("adb_enabled", "adb_wifi_enabled").forEach { name ->
            runCatching {
                contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(name), false, obs,
                )
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleApply()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                scheduleApply()
        }
        networkCallback = callback
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build(),
                callback,
            )
        }
    }

    /** Debounced, single-threaded apply: no restart storms. */
    private fun scheduleApply() {
        pendingApply?.let(handler::removeCallbacks)
        val task = Runnable {
            worker.execute {
                if (!controller.desiredOn) {
                    handler.post { stopSelf() }
                    return@execute
                }
                val snap = controller.reapplyIfDesired()
                val text = when (snap.status) {
                    WirelessAdbLogic.Status.ON_FIXED_PORT ->
                        getString(
                            R.string.wireless_adb_notif_on_fixed,
                            snap.ipAddress ?: "?",
                            WirelessAdbLogic.FIXED_PORT,
                        )
                    WirelessAdbLogic.Status.ON_SYSTEM_PORT ->
                        getString(R.string.wireless_adb_notif_on_system)
                    WirelessAdbLogic.Status.PERMISSION_NEEDED ->
                        getString(R.string.wireless_adb_notif_permission)
                    WirelessAdbLogic.Status.OFF ->
                        getString(R.string.wireless_adb_notif_starting)
                }
                handler.post {
                    getSystemService(NotificationManager::class.java)
                        ?.notify(NOTIFICATION_ID, buildNotification(text))
                }
            }
        }
        pendingApply = task
        handler.postDelayed(task, DEBOUNCE_MS)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, com.sesame.app.ui.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.wireless_adb_title))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wireless_adb"
        private const val NOTIFICATION_ID = 0x77616462 // "wadb"
        private const val DEBOUNCE_MS = 800L

        fun start(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, WirelessAdbService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WirelessAdbService::class.java)) }
        }

        private fun createChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.wireless_adb_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
        }
    }
}
