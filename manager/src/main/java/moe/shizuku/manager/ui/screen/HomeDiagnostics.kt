package moe.shizuku.manager.ui.screen

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.net.Inet4Address
import java.net.NetworkInterface
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.start.PhantomProcessKiller
import moe.shizuku.manager.start.StartConfigPolicy
import moe.shizuku.manager.start.hasPermission
import moe.shizuku.manager.start.hasWriteSecureSettings
import moe.shizuku.manager.start.labelRes
import moe.shizuku.manager.start.liveAdbTransports
import moe.shizuku.manager.start.localNetworkPermission
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.utils.EnvironmentUtils
import rikka.shizuku.Shizuku

/**
 * The state of the app and the service as a block of `label: value` lines.
 *
 * Everything here is a question somebody asks after a start fails - is the service up, as what uid, which API version,
 * what context, is wireless debugging on, is there a port, is the app allowed the local-network permission that
 * discovery needs - and the reason they are in this shape rather than a list of rows is the Copy button under them. A
 * report that arrives with this block in it does not need three follow-up questions first, and the alternative, a
 * screen somebody reads out over a chat, loses the exact strings that matter.
 *
 * The build, the Android version and the device model are here as well as in the rows below, because this block is the
 * thing that gets pasted somewhere: a report that arrives without them needs three questions asked before it can be
 * acted on.
 *
 * Everything is read here rather than through the state the home screen keeps, because the two are not the same
 * question: that state drives the cards, and this is a snapshot of what the app can see right now, taken where it is
 * cheap to take it, off the main thread.
 */
internal fun buildDiagnostics(context: Context, input: DiagnosticsInput): String =
    (appLines(context) + serviceLines(context, input) + deviceLines(context, input)).joinToString("\n") { (label, value)
        ->
        "${context.getString(label)}: $value"
    }

/** What the home screen knows about the service and the app's own settings, for [buildDiagnostics]. */
internal class DiagnosticsInput(
    val running: Boolean,
    val uid: Int,
    @param:ShizukuSettings.StartMethod val method: Int,
    val hidingActive: Boolean,
    val batteryIgnored: Boolean,
)

private typealias DiagnosticsLine = Pair<Int, String>

private fun Context.onOff(value: Boolean) = getString(if (value) R.string.on else R.string.off)

private fun appLines(context: Context): List<DiagnosticsLine> =
    listOf(
        R.string.diagnostics_app to
            "${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        R.string.android to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        R.string.device to "${Build.MANUFACTURER} ${Build.MODEL}",
    )

private fun serviceLines(context: Context, input: DiagnosticsInput): List<DiagnosticsLine> {
    val none = context.getString(R.string.status_value_none)
    // Binder calls all of these, and a dead service throws rather than answering.
    val apiVersion =
        if (input.running) {
            runCatching { "${Shizuku.requireServer().version}.${Shizuku.requireServer().patchVersion}" }
                .getOrDefault("-")
        } else {
            "-"
        }
    val seContext =
        if (input.running) runCatching { Shizuku.requireServer().seLinuxContext }.getOrNull() ?: "-" else "-"
    // How it is running now, what the Start button would use next, and what it is running as:
    // three different questions, which is why they are three lines. A server can be up over adb
    // while the method set for the next start is wireless and the user it runs as is none of them.
    val kind = StartConfigPolicy.serverKind(input.running)
    val startedWith = kind.labelRes()?.let(context::getString) ?: none
    val transport = if (kind == StartConfigPolicy.ServerKind.ADB) context.liveAdbTransports() else none
    val uidText =
        if (input.running && input.uid >= 0) {
            input.uid.toString() + (uidName(context, input.uid)?.let { " $it" } ?: "")
        } else {
            none
        }
    return listOf(
        R.string.service to context.getString(if (input.running) R.string.running else R.string.status_stopped_short),
        R.string.diagnostics_server_uid to uidText,
        R.string.diagnostics_server_api to apiVersion,
        R.string.diagnostics_server_context to seContext,
        R.string.diagnostics_started_with to startedWith,
        R.string.transport to transport,
        // Not the same line as "started with": this is what the Start button will use next,
        // and it is the one that answers a report that arrives from a stopped service.
        R.string.diagnostics_default to context.getString(startMethodLabelRes(input.method)),
    )
}

private fun deviceLines(context: Context, input: DiagnosticsInput): List<DiagnosticsLine> {
    fun yesNo(granted: Boolean) =
        context.getString(if (granted) R.string.diagnostics_granted else R.string.diagnostics_missing)

    // Null where the platform has no such permission at all, which is a different answer from
    // "not granted" and has to read as one: on those Androids discovery is not gated.
    val networkPermission = localNetworkPermission()
    val localNetwork =
        if (networkPermission == null) {
            context.getString(R.string.diagnostics_not_required)
        } else {
            yesNo(context.hasPermission(networkPermission))
        }
    val adbPort = EnvironmentUtils.getAdbTcpPort()
    return listOf(
        R.string.diagnostics_write_secure to yesNo(context.hasWriteSecureSettings()),
        R.string.wireless_debugging to context.onOff(EnvironmentUtils.isWirelessDebuggingEnabled()),
        R.string.tcp_port to if (adbPort > 0) adbPort.toString() else context.getString(R.string.diagnostics_closed),
        R.string.diagnostics_wifi to
            context.getString(
                if (EnvironmentUtils.isWifiConnected()) R.string.diagnostics_connected
                else R.string.diagnostics_not_connected
            ),
        R.string.diagnostics_local_ip to
            (currentLocalIp(context) ?: context.getString(R.string.diagnostics_unavailable)),
        R.string.diagnostics_local_network to localNetwork,
        R.string.battery_optimization to
            context.getString(
                if (input.batteryIgnored) R.string.diagnostics_battery_unrestricted
                else R.string.diagnostics_battery_optimized
            ),
        R.string.hiding to context.onOff(input.hidingActive),
        // Whether the platform is allowed to reap the processes an app started. It belongs in
        // this block because it is the one setting that decides whether a server started at boot
        // survives, and a report that arrives without it cannot be read: "the server dies after a
        // few seconds" is a different problem depending on this line.
        R.string.diagnostics_phantom to context.onOff(!PhantomProcessKiller.isMonitorDisabled(context)),
    )
}

/** Returns the device's current non-loopback IPv4 address (preferring the active network). */
private fun currentLocalIp(context: Context): String? {
    runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val linkProps = cm?.getLinkProperties(cm.activeNetwork)
        linkProps
            ?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
            ?.let {
                return it
            }
    }
    return runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.asSequence()
                ?.filter { it.isUp && !it.isLoopback }
                ?.flatMap { it.inetAddresses.asSequence() }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }
        .getOrNull()
}

/**
 * What the uid is called, in brackets.
 *
 * Note that 2000 is shell, not adb: it is the shell user whichever wire the server came in on.
 */
internal fun uidName(context: Context, uid: Int): String? {
    val name =
        when (uid) {
            2000 -> R.string.uid_name_shell
            else -> return null
        }
    return context.getString(R.string.uid_name_format, context.getString(name))
}

/**
 * The block above, in the same card shape as everything else here, with the one action it is for: putting the whole
 * thing on the clipboard.
 *
 * Monospaced, because it is read as lines of `label: value` and pasted somewhere that keeps them, and because that is
 * what says "this is the machine's answer, not the app talking".
 */
@Composable
internal fun DiagnosticsCard(text: String, onCopy: () -> Unit) {
    Surface(
        modifier =
            Modifier.fillMaxWidth()
                .then(
                    if (LocalAmoledTheme.current) {
                        Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = MaterialTheme.shapes.large,
                        )
                    } else {
                        Modifier
                    }
                ),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.MonitorHeart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Text(
                    text = stringResource(R.string.diagnostics_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // An outlined button rather than a text one: a control that puts something on the
            // clipboard has to look like a control, and this is the card's whole purpose.
            OutlinedButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.diagnostics_copy))
            }
        }
    }
}
