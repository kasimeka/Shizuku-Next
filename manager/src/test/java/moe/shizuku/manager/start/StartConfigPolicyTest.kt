package moe.shizuku.manager.start

import moe.shizuku.manager.start.StartConfigPolicy.Config
import moe.shizuku.manager.start.StartConfigPolicy.DebugToggle
import moe.shizuku.manager.start.StartConfigPolicy.ServerKind
import moe.shizuku.manager.start.StartConfigPolicy.Rule
import moe.shizuku.manager.start.StartConfigPolicy.CutReason
import moe.shizuku.manager.start.StartConfigPolicy.ToggleImpact
import moe.shizuku.manager.start.StartConfigPolicy.TransportMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartConfigPolicyTest {

    @Test
    fun `wireless without tcp allows usb after start but forbids wireless after start`() {
        val c = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS, tcpMode = false)
        )
        assertEquals(Rule.ALLOWED, c.tcpMode)
        assertEquals(Rule.ALLOWED, c.waitForWifi)
        assertEquals(Rule.ALLOWED, c.autoDisableUsbAfterStart)
        assertEquals(Rule.IMPOSSIBLE, c.autoDisableWirelessAfterStart)
    }

    @Test
    fun `wireless with tcp forbids usb after start but allows wireless after start`() {
        val c = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS, tcpMode = true)
        )
        assertEquals(Rule.IMPOSSIBLE, c.autoDisableUsbAfterStart)
        assertEquals(Rule.ALLOWED, c.autoDisableWirelessAfterStart)
    }

    @Test
    fun `offline wireless forbids waitForWifi, and usb after start only where the classic port carries it`() {
        val noTcp = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS_NO_NETWORK, tcpMode = false)
        )
        assertEquals(Rule.IMPOSSIBLE, noTcp.waitForWifi)
        assertEquals(Rule.ALLOWED, noTcp.autoDisableUsbAfterStart)
        assertEquals(Rule.IMPOSSIBLE, noTcp.autoDisableWirelessAfterStart)

        val classic = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS_NO_NETWORK, tcpMode = false, classicPortRequired = true)
        )
        assertEquals(Rule.IMPOSSIBLE, classic.autoDisableUsbAfterStart)

        val withTcp = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS_NO_NETWORK, tcpMode = true)
        )
        assertEquals(Rule.IMPOSSIBLE, withTcp.waitForWifi)
        assertEquals(Rule.IMPOSSIBLE, withTcp.autoDisableUsbAfterStart)
        assertEquals(Rule.ALLOWED, withTcp.autoDisableWirelessAfterStart)
    }

    @Test
    fun `wireless without network requires tcp when platform needs classic fallback`() {
        val norm = StartConfigPolicy.normalize(
            Config(
                method = TransportMethod.WIRELESS_NO_NETWORK,
                tcpMode = false,
                classicPortRequired = true,
                waitForWifi = true,
                autoDisableUsbAfterStart = true,
                autoDisableWirelessAfterStart = true
            )
        )
        assertTrue(norm.tcpMode)
        assertFalse(norm.waitForWifi)
        assertFalse(norm.autoDisableUsbAfterStart)
        assertTrue(norm.autoDisableWirelessAfterStart)
    }

    @Test
    fun `required transports match method and tcp mode`() {
        val wirelessNoTcp = StartConfigPolicy.requiredActiveTransports(
            Config(method = TransportMethod.WIRELESS, tcpMode = false)
        )
        assertFalse(wirelessNoTcp.keepUsb)
        assertTrue(wirelessNoTcp.keepWireless)

        val wirelessTcp = StartConfigPolicy.requiredActiveTransports(
            Config(method = TransportMethod.WIRELESS, tcpMode = true)
        )
        assertTrue(wirelessTcp.keepUsb)
        assertTrue(wirelessTcp.keepWireless)

        val usb = StartConfigPolicy.requiredActiveTransports(
            Config(method = TransportMethod.USB, tcpMode = false)
        )
        assertTrue(usb.keepUsb)
        assertFalse(usb.keepWireless)
    }

    private fun impact(
        toggle: DebugToggle,
        server: ServerKind = ServerKind.ADB,
        usbOn: Boolean = true,
        wirelessOn: Boolean = true,
        classicPortOpen: Boolean = false
    ) = StartConfigPolicy.turningOffImpact(toggle, server, usbOn, wirelessOn, classicPortOpen)

    @Test
    fun `turning off the last debugging switch stops a server that came through adb`() {
        assertEquals(
            ToggleImpact.Cuts(CutReason.ONLY_ACTIVE_ADB_TRANSPORT),
            impact(DebugToggle.USB_DEBUGGING, wirelessOn = false)
        )
        assertEquals(
            ToggleImpact.Cuts(CutReason.ONLY_ACTIVE_ADB_TRANSPORT),
            impact(DebugToggle.WIRELESS_DEBUGGING, usbOn = false)
        )
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.USB_DEBUGGING))
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.WIRELESS_DEBUGGING))
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.DEVELOPER_OPTIONS, usbOn = false))
    }

    @Test
    fun `root, system and stopped servers do not depend on the debugging switches`() {
        listOf(ServerKind.ROOT, ServerKind.SYSTEM, ServerKind.NOT_RUNNING).forEach {
            assertEquals(ToggleImpact.Safe, impact(DebugToggle.WIRELESS_DEBUGGING, it, usbOn = false))
            assertEquals(ToggleImpact.Safe, impact(DebugToggle.USB_DEBUGGING, it, wirelessOn = false))
        }
    }

    @Test
    fun `usb debugging off closes an open classic port, whatever runs`() {
        listOf(ServerKind.ADB, ServerKind.NOT_RUNNING, ServerKind.ROOT).forEach {
            assertEquals(
                ToggleImpact.Cuts(CutReason.CLASSIC_PORT_CLOSES),
                impact(DebugToggle.USB_DEBUGGING, it, classicPortOpen = true)
            )
        }
    }

    @Test
    fun `the server's uid says what it is`() {
        assertEquals(ServerKind.NOT_RUNNING, StartConfigPolicy.serverKind(running = false, serverUid = 2000))
        assertEquals(ServerKind.ADB, StartConfigPolicy.serverKind(running = true, serverUid = 2000))
        assertEquals(ServerKind.ROOT, StartConfigPolicy.serverKind(running = true, serverUid = 0))
        assertEquals(ServerKind.SYSTEM, StartConfigPolicy.serverKind(running = true, serverUid = 1000))
    }
}
