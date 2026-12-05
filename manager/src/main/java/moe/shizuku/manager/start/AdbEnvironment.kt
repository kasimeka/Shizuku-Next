package moe.shizuku.manager.start

import moe.shizuku.manager.start.StartConfigPolicy.ServerKind

/**
 * The phone's ADB world as one value: the switches and facts the platform decides adbd's life from, and the server that
 * lives in adbd's tree. Whether adbd runs, whether wireless debugging serves and whether the TCP port listens are
 * derived, so the model cannot disagree with itself.
 *
 * The rules are Android's (AdbService and AdbDebuggingManager) as measured on the reference phone:
 * - adbd runs while USB debugging is on or the wireless debugging setting reads 1: on secure builds AdbService starts
 *   adbd for the setting before AdbDebuggingManager decides whether to serve it;
 * - wireless debugging serves only with a Wi-Fi connection (a local-only hotspot does not count), and while it serves,
 *   Wi-Fi going takes the setting back to 0; a setting at 1 that was refused is not watched, so Wi-Fi changes leave it;
 * - adbd listens on the TCP port for as long as it runs, once a port was opened this boot;
 * - a server that came through ADB dies when adbd stops.
 */
data class AdbEnvironment(
    val usbDebugging: Boolean,
    /** The wireless debugging setting as Android holds it, which can read 1 while Android refuses to serve it. */
    val wirelessDebugging: Boolean,
    val wifiConnected: Boolean,
    val tcpPort: TcpPort,
    val server: ServerKind,
) {
    /** The TCP port adbd listens on while it runs: set by a `tcpip` request, cleared by a reboot. */
    sealed interface TcpPort {
        data object Unset : TcpPort

        data class Set(val port: Int) : TcpPort {
            init {
                require(port in 1..MAX_PORT) { "port $port" }
            }
        }

        companion object {
            /** The port from a property that reads a number, 0 or -1 for none. */
            fun of(port: Int): TcpPort = if (port in 1..MAX_PORT) Set(port) else Unset
        }
    }

    /** Something an event takes away, which is what a warning has to say. */
    sealed interface Loss {
        data object ShizukuStops : Loss

        data class TcpPortCloses(val port: Int) : Loss
    }

    sealed interface Event {
        data class UsbDebugging(val on: Boolean) : Event

        data class WirelessDebugging(val on: Boolean) : Event

        data class Wifi(val connected: Boolean) : Event

        data class TcpPortOpened(val port: TcpPort.Set) : Event

        data class ServerStarted(val kind: ServerKind) : Event

        data object ServerStopped : Event
    }

    val wirelessServing: Boolean
        get() = wirelessDebugging && wifiConnected

    val adbdRuns: Boolean
        get() = usbDebugging || wirelessDebugging

    /** The port adbd answers on, or null when it does not listen on one. */
    val tcpPortListening: TcpPort.Set?
        get() = (tcpPort as? TcpPort.Set)?.takeIf { adbdRuns }

    /** The environment after [event], with its consequence applied: a server that came through ADB dies with adbd. */
    fun after(event: Event): AdbEnvironment {
        val next =
            when (event) {
                is Event.UsbDebugging -> copy(usbDebugging = event.on)
                is Event.WirelessDebugging -> copy(wirelessDebugging = event.on)
                // AdbDebuggingManager watches Wi-Fi only while it serves, and writes the setting back to 0 when it
                // goes.
                is Event.Wifi ->
                    copy(
                        wifiConnected = event.connected,
                        wirelessDebugging = wirelessDebugging && (event.connected || !wirelessServing),
                    )
                is Event.TcpPortOpened -> copy(tcpPort = event.port)
                is Event.ServerStarted -> copy(server = event.kind)
                Event.ServerStopped -> copy(server = ServerKind.NOT_RUNNING)
            }
        return if (next.server.dependsOnAdbd && !next.adbdRuns) next.copy(server = ServerKind.NOT_RUNNING) else next
    }

    /** What [event] would take away, read off the environment before and after it. */
    fun lossesFrom(event: Event): List<Loss> {
        val next = after(event)
        return listOfNotNull(
            Loss.ShizukuStops.takeIf {
                event != Event.ServerStopped &&
                    server != ServerKind.NOT_RUNNING &&
                    next.server == ServerKind.NOT_RUNNING
            },
            tcpPortListening?.takeIf { next.tcpPortListening == null }?.let { Loss.TcpPortCloses(it.port) },
        )
    }

    private companion object {
        const val MAX_PORT = 65_535
    }
}
