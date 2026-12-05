package moe.shizuku.manager.start

import moe.shizuku.manager.start.AdbEnvironment.ClassicPort
import moe.shizuku.manager.start.AdbEnvironment.Event
import moe.shizuku.manager.start.AdbEnvironment.Loss
import moe.shizuku.manager.start.StartConfigPolicy.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbEnvironmentTest {

    private fun env(
        usb: Boolean = false,
        wireless: Boolean = true,
        wifi: Boolean = true,
        port: ClassicPort = ClassicPort.Set(54321),
        server: ServerKind = ServerKind.ADB,
    ) = AdbEnvironment(usb, wireless, wifi, port, server)

    @Test
    fun `adbd runs on either switch, wireless debugging serves only with wifi`() {
        assertTrue(env(usb = false, wireless = true, wifi = false).adbdRuns)
        assertFalse(env(wifi = false).wirelessServing)
        assertTrue(env().wirelessServing)
        assertFalse(env(usb = false, wireless = false).adbdRuns)
    }

    @Test
    fun `the classic port listens while adbd runs, with usb debugging off too`() {
        assertEquals(ClassicPort.Set(54321), env(usb = false, wifi = false).classicPortListening)
        assertNull(env(usb = false, wireless = false).classicPortListening)
        assertNull(env(port = ClassicPort.Unset).classicPortListening)
    }

    @Test
    fun `wifi going ends wireless debugging that served, and with it a server on it alone`() {
        val after = env().after(Event.Wifi(connected = false))
        assertFalse(after.wirelessDebugging)
        assertEquals(ServerKind.NOT_RUNNING, after.server)
        assertEquals(
            listOf(Loss.ShizukuStops, Loss.ClassicPortCloses(54321)),
            env().lossesFrom(Event.Wifi(connected = false))
        )
    }

    @Test
    fun `a refused setting at 1 is not watched, so wifi changes leave it and the server`() {
        val loopback = env(wifi = false)
        assertEquals(loopback.copy(wifiConnected = true), loopback.after(Event.Wifi(connected = true)))
        assertTrue(loopback.lossesFrom(Event.Wifi(connected = false)).isEmpty())
    }

    @Test
    fun `turning off the switch that keeps adbd up stops shizuku and closes the port`() {
        assertEquals(
            listOf(Loss.ShizukuStops, Loss.ClassicPortCloses(54321)),
            env(usb = false).lossesFrom(Event.WirelessDebugging(on = false))
        )
        assertTrue(env(usb = true).lossesFrom(Event.WirelessDebugging(on = false)).isEmpty())
        assertTrue(env(usb = true).lossesFrom(Event.UsbDebugging(on = false)).isEmpty())
    }

    @Test
    fun `root and system servers do not die with adbd, the port still closes`() {
        listOf(ServerKind.ROOT, ServerKind.SYSTEM).forEach {
            assertEquals(
                listOf(Loss.ClassicPortCloses(54321)),
                env(server = it).lossesFrom(Event.WirelessDebugging(on = false))
            )
        }
    }

    @Test
    fun `stopping the server is not a loss`() {
        assertTrue(env().lossesFrom(Event.ServerStopped).isEmpty())
    }

    @Test
    fun `a property reading 0 or -1 is no port`() {
        assertEquals(ClassicPort.Unset, ClassicPort.of(0))
        assertEquals(ClassicPort.Unset, ClassicPort.of(-1))
        assertEquals(ClassicPort.Set(5555), ClassicPort.of(5555))
    }
}
