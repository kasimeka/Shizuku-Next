package moe.shizuku.manager.start

import moe.shizuku.manager.start.StartConfigPolicy.Config
import moe.shizuku.manager.start.StartConfigPolicy.ServerKind
import moe.shizuku.manager.start.StartConfigPolicy.Rule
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
    fun `loopback forbids waitForWifi and wireless after start, and allows usb after start`() {
        listOf(false, true).forEach { tcp ->
            val c = StartConfigPolicy.evaluate(Config(method = TransportMethod.WIRELESS_NO_NETWORK, tcpMode = tcp))
            assertEquals(Rule.IMPOSSIBLE, c.waitForWifi)
            assertEquals(Rule.ALLOWED, c.autoDisableUsbAfterStart)
            assertEquals(Rule.IMPOSSIBLE, c.autoDisableWirelessAfterStart)
            assertEquals(Rule.ALLOWED, c.tcpMode)
        }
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

    @Test
    fun `the server's uid says what it is`() {
        assertEquals(ServerKind.NOT_RUNNING, StartConfigPolicy.serverKind(running = false, serverUid = 2000))
        assertEquals(ServerKind.ADB, StartConfigPolicy.serverKind(running = true, serverUid = 2000))
        assertEquals(ServerKind.ROOT, StartConfigPolicy.serverKind(running = true, serverUid = 0))
        assertEquals(ServerKind.SYSTEM, StartConfigPolicy.serverKind(running = true, serverUid = 1000))
    }
}
