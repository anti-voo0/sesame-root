package com.sesame.app.wirelessadb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessAdbLogicTest {
    private fun snap(
        desired: Boolean = false, permission: Boolean = false,
        wifi: Boolean = false, listening: Boolean = false, ip: String? = "192.168.1.50",
    ) = WirelessAdbLogic.Snapshot(
        desiredOn = desired, permissionGranted = permission,
        adbEnabled = wifi, adbWifiEnabled = wifi,
        listeningOnFixedPort = listening, ipAddress = ip,
    )

    @Test fun offByDefault() {
        assertEquals(WirelessAdbLogic.Status.OFF, snap().status)
        assertNull(snap().connectCommand)
    }

    @Test fun onFixedPortOnlyWhenListeningVerified() {
        val s = snap(desired = true, permission = true, wifi = true, listening = true)
        assertEquals(WirelessAdbLogic.Status.ON_FIXED_PORT, s.status)
        assertEquals("adb connect 192.168.1.50:5555", s.connectCommand)
    }

    @Test fun onSystemPortWhenNoFixedSocket() {
        val s = snap(desired = true, permission = true, wifi = true, listening = false)
        assertEquals(WirelessAdbLogic.Status.ON_SYSTEM_PORT, s.status)
        assertNull(s.connectCommand) // never fake 5555
    }

    @Test fun permissionNeededWhenDesiredButCannotPersist() {
        assertEquals(
            WirelessAdbLogic.Status.PERMISSION_NEEDED,
            snap(desired = true, permission = false, wifi = false).status,
        )
    }

    @Test fun persistedDesiredRequiresRootOrPermission() {
        assertFalse(WirelessAdbLogic.persistedDesiredOn(true, rootSucceeded = false, permissionGranted = false))
        assertTrue(WirelessAdbLogic.persistedDesiredOn(true, rootSucceeded = true, permissionGranted = false))
        assertTrue(WirelessAdbLogic.persistedDesiredOn(true, rootSucceeded = false, permissionGranted = true))
        assertFalse(WirelessAdbLogic.persistedDesiredOn(false, rootSucceeded = true, permissionGranted = true))
    }

    @Test fun procNetTcpParser() {
        val header = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode"
        val listen = "   0: 00000000:15B3 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 12345"
        val established = "   1: C0A80132:15B3 0A000002:C350 01 00000000:00000000 00:00000000 00000000  2000        0 12346"
        val otherPort = "   2: 00000000:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 12347"
        assertTrue(WirelessAdbLogic.isListening("$header\n$listen"))
        assertFalse(WirelessAdbLogic.isListening("$header\n$established"))
        assertFalse(WirelessAdbLogic.isListening("$header\n$otherPort"))
        assertFalse(WirelessAdbLogic.isListening(""))
        // IPv6 table form
        val v6 = "   0: 00000000000000000000000000000000:15B3 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  2000 0 1"
        assertTrue(WirelessAdbLogic.isListening(listOf("$header\n$otherPort", "$header\n$v6")))
    }

    @Test fun connectCommandFormatting() {
        assertEquals("adb connect 10.0.0.2:5555", WirelessAdbLogic.connectCommand(" 10.0.0.2 "))
        assertNull(WirelessAdbLogic.connectCommand(null))
        assertNull(WirelessAdbLogic.connectCommand(""))
        assertNull(WirelessAdbLogic.connectCommand("10.0.0.2", 0))
    }
}
