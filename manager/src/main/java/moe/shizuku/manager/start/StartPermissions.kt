package moe.shizuku.manager.start

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.runShellCommand

/**
 * The permission the OS gates local-network discovery behind, or null where there is none.
 *
 * Discovery goes through the system's NSD service, and the platform has moved the gate on it twice: Android 16 (SDK 36)
 * asks for NEARBY_WIFI_DEVICES, Android 17 (SDK 37) ACCESS_LOCAL_NETWORK. Without the grant the OS intercepts the
 * pairing connection with its own "choose a device" picker.
 */
fun localNetworkPermission(): String? =
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN -> Manifest.permission.ACCESS_LOCAL_NETWORK
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA -> Manifest.permission.NEARBY_WIFI_DEVICES
        else -> null
    }

fun Context.hasPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * Whether a start over [method] is going to need local-network discovery and so the permission above. A wireless start
 * discovers the TLS port; a USB start only needs that discovery when the TCP port is closed and it has to borrow a
 * connection to open it.
 */
fun Context.needsLocalNetworkPermissionFor(@ShizukuSettings.StartMethod method: Int): Boolean {
    val permission = localNetworkPermission() ?: return false
    if (hasPermission(permission)) return false
    return method == ShizukuSettings.StartMethod.WIRELESS || EnvironmentUtils.getAdbTcpPort() <= 0
}

/**
 * True when the system won't put the request dialog up for [permission] again the user answered "don't ask again", or
 * denied it twice, which Android treats the same way.
 *
 * Only ask this *after* a request came back denied, because before the first request the same answer just means there
 * is nothing to explain yet, and asking a request that can never show anything looks like a button that does nothing.
 */
fun Context.isPermissionPermanentlyDenied(permission: String): Boolean {
    if (hasPermission(permission)) return false
    val activity = this as? Activity ?: return false
    return !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
}

/**
 * Opens this app's page in system settings, which is where a permission has to be changed once the request dialog is
 * out of the picture.
 */
fun Context.openAppSettings() {
    runCatching {
            startActivity(
                Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null),
                    )
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        .onFailure { Diag.warn(AppConstants.TAG, "Could not open app settings", it) }
}

/**
 * The permission a local-only hotspot needs, or null where there is none.
 *
 * Android 13 (SDK 33) gated `startLocalOnlyHotspot` behind NEARBY_WIFI_DEVICES and Android 17 has not moved it on,
 * while Android 17 is also the release that asks for ACCESS_LOCAL_NETWORK instead
 * - which is the permission [localNetworkPermission] answers with there. Measured on the phone: the app holds
 *   ACCESS_LOCAL_NETWORK and `startLocalOnlyHotspot` still throws "does not have nearby devices permission", so the
 *   hotspot never comes up, there is no interface for mDNS to resolve a port against, and every no-network start ends
 *   having found nothing, with the app's own permissions page saying everything is granted. The hotspot therefore gets
 *   its own answer rather than the discovery one.
 */
fun localHotspotPermission(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.NEARBY_WIFI_DEVICES else null

/**
 * Whether a start over [method] is going to ask for the local-only hotspot, and so needs the permission above.
 *
 * Only a no-network start asks for the hotspot; every other method uses an existing interface or the TCP port, so it
 * would be a prompt for something the start never touches.
 */
fun Context.needsLocalHotspotPermissionFor(@ShizukuSettings.StartMethod method: Int): Boolean {
    val permission = localHotspotPermission() ?: return false
    if (hasPermission(permission)) return false
    return method == ShizukuSettings.StartMethod.LOOPBACK
}

/**
 * Grants the hotspot's permission through the already running server.
 *
 * The home screen asks before a start that will use the hotspot, but starts from boot, the watchdog or a completed
 * pairing have no activity to ask from. A running server *is* ADB, so it can pass the permission on the way `pm grant`
 * does, which is how the hiding lists and WRITE_SECURE_SETTINGS already get theirs.
 *
 * Safe to call whenever a server is seen running: it returns at once when the permission is there.
 */
fun grantLocalHotspotPermissionIfNeeded() {
    localHotspotPermission()?.let(::grantThroughServerIfNeeded)
}

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Grants [permission] with `pm grant` through the running server, unless the app already holds it. */
internal fun grantThroughServerIfNeeded(permission: String) {
    val context = ShizukuApplication.appContext
    if (context.hasPermission(permission)) return

    scope.launch {
        // `pm grant` prints nothing when it works, so the permission itself is the answer.
        val output = runShellCommand("pm grant ${context.packageName} $permission")
        if (context.hasPermission(permission)) {
            Diag.info(AppConstants.TAG, "Granted $permission through the running server")
        } else {
            Diag.warn(
                AppConstants.TAG,
                "Could not grant $permission through the server" + (output?.let { ": $it" } ?: ""),
            )
        }
    }
}
