package com.sesame.app.wirelessadb

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

/**
 * Built-in Wireless ADB, adapted from the adb-auto-enable pattern:
 * WRITE_SECURE_SETTINGS is granted once (here, by Sesame's own temporary
 * root, self-granting), after which a boot receiver + watchdog keep
 * adb_enabled/adb_wifi_enabled on across reboots with no root at boot —
 * essential because Sesame's temporary root is removed by rebooting.
 * While root is present we additionally pin the classic fixed TCP port
 * 5555 (persist.adb.tcp.port) and verify the listening socket.
 */
class WirelessAdbController(context: Context) {
    private val appContext = context.applicationContext
    // Device-protected storage: readable at LOCKED_BOOT_COMPLETED, before unlock.
    private val prefs = appContext.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var desiredOn: Boolean
        get() = prefs.getBoolean(KEY_DESIRED_ON, false)
        private set(value) { prefs.edit().putBoolean(KEY_DESIRED_ON, value).commit() }

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun snapshot(): WirelessAdbLogic.Snapshot = WirelessAdbLogic.Snapshot(
        desiredOn = desiredOn,
        permissionGranted = hasPermission(),
        adbEnabled = globalInt("adb_enabled") == 1,
        adbWifiEnabled = globalInt("adb_wifi_enabled") == 1,
        tcpPortProp = getProp("service.adb.tcp.port"),
        listeningOnFixedPort = isListeningOnFixedPort(),
        ipAddress = wifiIpAddress(),
    )

    /** Blocking; call off the UI thread. */
    @Synchronized
    fun enable(): WirelessAdbLogic.Snapshot {
        val rootOk = runRoot(enableScript(appContext.packageName), timeoutSeconds = 20)
        val permission = hasPermission()
        if (!WirelessAdbLogic.persistedDesiredOn(true, rootOk, permission)) {
            desiredOn = false
            return snapshot().copy(desiredOn = true) // surfaces PERMISSION_NEEDED truthfully
        }
        if (permission) applySettings(on = true)
        desiredOn = true
        WirelessAdbService.start(appContext)
        if (rootOk) awaitListening()
        return snapshot()
    }

    /** Blocking; call off the UI thread. USB debugging (adb_enabled) is left as-is. */
    @Synchronized
    fun disable(): WirelessAdbLogic.Snapshot {
        desiredOn = false // first: a reboot from here must not re-enable it
        WirelessAdbService.stop(appContext)
        if (hasPermission()) applySettings(on = false)
        // Clear the fixed port too; without root this takes effect on next
        // adbd restart/reboot, which the OFF status does not over-claim.
        runRoot(DISABLE_SCRIPT, timeoutSeconds = 15)
        return snapshot()
    }

    /** Watchdog/boot path: settings only, never root (none exists at boot). */
    @Synchronized
    fun reapplyIfDesired(): WirelessAdbLogic.Snapshot {
        if (desiredOn && hasPermission()) applySettings(on = true)
        return snapshot()
    }

    fun startWatchdogIfDesired() {
        if (desiredOn) WirelessAdbService.start(appContext)
    }

    private fun applySettings(on: Boolean) {
        runCatching {
            val resolver = appContext.contentResolver
            if (on) Settings.Global.putInt(resolver, "adb_enabled", 1)
            Settings.Global.putInt(resolver, "adb_wifi_enabled", if (on) 1 else 0)
        }
    }

    private fun globalInt(name: String): Int =
        runCatching { Settings.Global.getInt(appContext.contentResolver, name, 0) }.getOrDefault(0)

    private fun isListeningOnFixedPort(): Boolean = runCatching {
        val contents = listOf("/proc/net/tcp", "/proc/net/tcp6")
            .mapNotNull { path -> runCatching { File(path).readText() }.getOrNull() }
        WirelessAdbLogic.isListening(contents)
    }.getOrDefault(false)

    private fun awaitListening() {
        repeat(12) {
            if (isListeningOnFixedPort()) return
            Thread.sleep(500)
        }
    }

    private fun wifiIpAddress(): String? = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .sortedByDescending { it.name.startsWith("wlan") }
        interfaces.firstNotNullOfOrNull { iface ->
            iface.inetAddresses.toList()
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }
    }.getOrNull()

    private fun getProp(name: String): String = runCatching {
        val process = ProcessBuilder("getprop", name).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText().trim()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        out
    }.getOrDefault("")

    private fun runRoot(script: String, timeoutSeconds: Long): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = Thread {
            runCatching { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } }
        }.apply { isDaemon = true; start() }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching false
        }
        reader.join(1000)
        process.exitValue() == 0 && output.contains(OK_MARKER)
    }.getOrDefault(false)

    companion object {
        private const val PREFS = "wireless_adb"
        private const val KEY_DESIRED_ON = "desired_on"
        private const val OK_MARKER = "SESAME_WADB_OK"
        /** Actual applicationId (this fork: com.strange.root), never hard-coded. */
        fun grantCommand(packageName: String): String =
            "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"

        private fun enableScript(packageName: String) = """
            pm grant $packageName android.permission.WRITE_SECURE_SETTINGS
            settings put global adb_enabled 1
            settings put global adb_wifi_enabled 1
            setprop persist.adb.tcp.port 5555
            setprop service.adb.tcp.port 5555
            stop adbd
            start adbd
            echo $OK_MARKER
        """.trimIndent()

        private val DISABLE_SCRIPT = """
            settings put global adb_wifi_enabled 0
            setprop persist.adb.tcp.port -1
            setprop service.adb.tcp.port -1
            stop adbd
            start adbd
            echo $OK_MARKER
        """.trimIndent()

        fun startWatchdogIfDesired(context: Context) =
            WirelessAdbController(context).startWatchdogIfDesired()
    }
}
