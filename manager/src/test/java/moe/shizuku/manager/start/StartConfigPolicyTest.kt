package moe.shizuku.manager.start

import moe.shizuku.manager.start.StartConfigPolicy.Config
import moe.shizuku.manager.start.StartConfigPolicy.DebugToggle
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

    private fun impact(
        toggle: DebugToggle,
        config: Config,
        running: Boolean = true,
        usbOn: Boolean = true,
        wirelessOn: Boolean = true,
        classicPortOpen: Boolean = false
    ) = StartConfigPolicy.turningOffImpact(toggle, running, config, usbOn, wirelessOn, classicPortOpen)

    @Test
    fun `turning off debug toggles predicts what is cut`() {
        val tcpWireless = Config(method = TransportMethod.WIRELESS, tcpMode = true)
        assertEquals(
            ToggleImpact.Cuts(CutReason.ONLY_ACTIVE_ADB_TRANSPORT),
            impact(DebugToggle.USB_DEBUGGING, tcpWireless, wirelessOn = false)
        )
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.USB_DEBUGGING, tcpWireless))

        val plainWireless = Config(method = TransportMethod.WIRELESS, tcpMode = false)
        assertEquals(
            ToggleImpact.Cuts(CutReason.WIRELESS_TRANSPORT_ACTIVE),
            impact(DebugToggle.WIRELESS_DEBUGGING, plainWireless, usbOn = false)
        )
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.DEVELOPER_OPTIONS, plainWireless, usbOn = false))
    }

    @Test
    fun `usb debugging off closes an open classic port, with wireless on and shizuku stopped too`() {
        val wireless = Config(method = TransportMethod.WIRELESS, tcpMode = false)
        assertEquals(
            ToggleImpact.Cuts(CutReason.CLASSIC_PORT_CLOSES),
            impact(DebugToggle.USB_DEBUGGING, wireless, classicPortOpen = true)
        )
        assertEquals(
            ToggleImpact.Cuts(CutReason.CLASSIC_PORT_CLOSES),
            impact(DebugToggle.USB_DEBUGGING, wireless, running = false, classicPortOpen = true)
        )
        assertEquals(ToggleImpact.Safe, impact(DebugToggle.USB_DEBUGGING, wireless, running = false))
    }

    @Test
    fun `a usb start is cut by usb debugging before the classic port is mentioned`() {
        assertEquals(
            ToggleImpact.Cuts(CutReason.USB_TRANSPORT_ACTIVE),
            impact(DebugToggle.USB_DEBUGGING, Config(method = TransportMethod.USB, tcpMode = false), classicPortOpen = true)
        )
    }
}
