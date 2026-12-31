package com.sesame.app.wirelessadb

/**
 * Pure, unit-testable state logic for the built-in Wireless ADB toggle.
 * See docs/wireless-adb.md for usage notes.
 */
object WirelessAdbLogic {
    const val FIXED_PORT = 5555

    enum class Status { OFF, ON_FIXED_PORT, ON_SYSTEM_PORT, PERMISSION_NEEDED }

    data class Snapshot(
        val desiredOn: Boolean = false,
        val permissionGranted: Boolean = false,
        val adbEnabled: Boolean = false,
        val adbWifiEnabled: Boolean = false,
        val tcpPortProp: String = "",
        val listeningOnFixedPort: Boolean = false,
        val ipAddress: String? = null,
    ) {
        val status: Status get() = deriveStatus(this)
        val connectCommand: String?
            get() = if (status == Status.ON_FIXED_PORT) connectCommand(ipAddress, FIXED_PORT) else null
    }

    fun deriveStatus(s: Snapshot): Status = when {
        !s.desiredOn && !s.adbWifiEnabled && !s.listeningOnFixedPort -> Status.OFF
        s.listeningOnFixedPort && s.adbWifiEnabled -> Status.ON_FIXED_PORT
        s.adbWifiEnabled -> Status.ON_SYSTEM_PORT
        s.desiredOn && !s.permissionGranted -> Status.PERMISSION_NEEDED
        s.desiredOn -> Status.ON_SYSTEM_PORT
        else -> Status.OFF
    }

    /** Desired state may only persist ON when we can actually keep it on after reboot. */
    fun persistedDesiredOn(requestedOn: Boolean, rootSucceeded: Boolean, permissionGranted: Boolean): Boolean =
        requestedOn && (rootSucceeded || permissionGranted)

    fun connectCommand(ipAddress: String?, port: Int = FIXED_PORT): String? {
        val ip = ipAddress?.trim().orEmpty()
        if (ip.isEmpty() || port !in 1..65535) return null
        return "adb connect $ip:$port"
    }

    /**
     * True if /proc/net/tcp{,6} content shows a LISTEN (state 0A) socket on [port].
     * Columns: sl local_address rem_address st ... ; local_address is HEXIP:HEXPORT.
     */
    fun isListening(procNetTcp: String, port: Int = FIXED_PORT): Boolean {
        val hexPort = port.toString(16).uppercase().padStart(4, '0')
        return procNetTcp.lineSequence().drop(1).any { line ->
            val f = line.trim().split(Regex("\\s+"))
            f.size >= 4 && f[1].substringAfterLast(':').equals(hexPort, ignoreCase = true) &&
                f[3].equals("0A", ignoreCase = true)
        }
    }

    fun isListening(contents: Iterable<String>, port: Int = FIXED_PORT): Boolean =
        contents.any { isListening(it, port) }
}
