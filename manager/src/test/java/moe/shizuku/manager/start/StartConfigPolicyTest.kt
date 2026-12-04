package moe.shizuku.manager.start

import moe.shizuku.manager.start.StartConfigPolicy.Config
import moe.shizuku.manager.start.StartConfigPolicy.DebugToggle
import moe.shizuku.manager.start.StartConfigPolicy.Rule
import moe.shizuku.manager.start.StartConfigPolicy.StopReason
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
    fun `wireless without network forbids waitForWifi and usb after start`() {
        val noTcp = StartConfigPolicy.evaluate(
            Config(method = TransportMethod.WIRELESS_NO_NETWORK, tcpMode = false)
        )
        assertEquals(Rule.IMPOSSIBLE, noTcp.waitForWifi)
        assertEquals(Rule.IMPOSSIBLE, noTcp.autoDisableUsbAfterStart)
        assertEquals(Rule.IMPOSSIBLE, noTcp.autoDisableWirelessAfterStart)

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

    @Test
    fun `turning off debug toggles predicts shizuku stop accurately`() {
        val tcpWireless = Config(method = TransportMethod.WIRELESS, tcpMode = true)
        assertEquals(
            ToggleImpact.WillStopShizuku(StopReason.TCP_MODE_NEEDS_USB),
            StartConfigPolicy.turningOffImpact(
                DebugToggle.USB_DEBUGGING,
                running = true,
                config = tcpWireless,
                usbOn = true,
                wirelessOn = false
            )
        )
        assertEquals(
            ToggleImpact.Safe,
            StartConfigPolicy.turningOffImpact(
                DebugToggle.USB_DEBUGGING,
                running = true,
                config = tcpWireless,
                usbOn = true,
                wirelessOn = true
            )
        )

        val plainWireless = Config(method = TransportMethod.WIRELESS, tcpMode = false)
        assertEquals(
            ToggleImpact.WillStopShizuku(StopReason.WIRELESS_TRANSPORT_ACTIVE),
            StartConfigPolicy.turningOffImpact(
                DebugToggle.WIRELESS_DEBUGGING,
                running = true,
                config = plainWireless,
                usbOn = false,
                wirelessOn = true
            )
        )
        assertEquals(
            ToggleImpact.Safe,
            StartConfigPolicy.turningOffImpact(
                DebugToggle.DEVELOPER_OPTIONS,
                running = true,
                config = plainWireless,
                usbOn = false,
                wirelessOn = true
            )
        )
    }
}
