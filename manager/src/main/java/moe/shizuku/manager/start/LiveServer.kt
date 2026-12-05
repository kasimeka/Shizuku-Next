package moe.shizuku.manager.start

import android.content.Context
import androidx.annotation.StringRes
import java.net.InetSocketAddress
import java.net.Socket
import moe.shizuku.manager.R
import moe.shizuku.manager.start.StartConfigPolicy.ServerKind
import moe.shizuku.manager.utils.DebugSwitchState
import moe.shizuku.manager.utils.EnvironmentUtils
import rikka.shizuku.Shizuku

/** What runs now, asked of the server itself rather than of any record of how it was started. */
fun liveServerKind(): ServerKind {
    val uid = if (Shizuku.pingBinder()) runCatching { Shizuku.requireServer().uid }.getOrNull() else null
    return StartConfigPolicy.serverKind(uid != null, uid ?: -1)
}

/**
 * The ADB environment as the phone has it now. The two switches can be passed in by a caller that already watches them
 * (the home screen's buttons). Wi-Fi counts as connected only while the radio reads enabled as well: a restart runs the
 * moment Wi-Fi is switched off, while the connection still reads as up and the radio already reads disabling.
 */
fun Context.liveAdbEnvironment(
    usbDebugging: Boolean = EnvironmentUtils.isUsbDebuggingEnabled(),
    wirelessDebugging: Boolean = EnvironmentUtils.isWirelessDebuggingEnabled(),
): AdbEnvironment =
    AdbEnvironment(
        usbDebugging = usbDebugging,
        wirelessDebugging = wirelessDebugging,
        wifiConnected = ClientWifi.isEnabled(this) == true && EnvironmentUtils.isWifiConnected(),
        tcpPort = AdbEnvironment.TcpPort.of(EnvironmentUtils.getAdbTcpPort()),
        server = liveServerKind(),
    )

/** "adb", "Root" or "System"; null when nothing runs. */
@StringRes
fun ServerKind.labelRes(): Int? =
    when (this) {
        ServerKind.NOT_RUNNING -> null
        ServerKind.ADB -> R.string.transport_adb
        ServerKind.ROOT -> R.string.start_method_root
        ServerKind.SYSTEM -> R.string.start_method_system
    }

/** What the running server is, or null when nothing runs. */
fun Context.runningAsLabel(): String? = liveServerKind().labelRes()?.let(::getString)

/** The same, ready to append to a notification: " · adb", or nothing when nothing runs. */
fun Context.runningAsSuffix(): String = runningAsLabel()?.let { " · $it" } ?: ""

/**
 * The ADB transports adbd offers right now: the TCP port if something answers on it (the property outlives adbd, so it
 * is asked, not read), and wireless debugging if its server is up or its switch reads on. Blocks for a local connect,
 * so not on the main thread.
 */
fun Context.liveAdbTransports(): String {
    val port = EnvironmentUtils.getAdbTcpPort()
    val classic =
        port > 0 &&
            runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), PORT_PROBE_TIMEOUT_MS) }
                }
                .isSuccess
    val wireless =
        EnvironmentUtils.getAdbTlsPort() > 0 || EnvironmentUtils.wirelessDebuggingState() == DebugSwitchState.ON
    return listOfNotNull(
            getString(R.string.transport_classic_port, port).takeIf { classic },
            getString(R.string.transport_wireless).takeIf { wireless },
        )
        .joinToString(" + ")
        .ifEmpty { getString(R.string.transport_adb) }
}

private const val PORT_PROBE_TIMEOUT_MS = 250
