package moe.shizuku.manager.start

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.DebugSwitchState
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku

/** WRITE_SECURE_SETTINGS can only be granted over ADB, so it is checked before use. */
fun Context.hasWriteSecureSettings(): Boolean =
    checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

/**
 * Whether a secure setting can be written at all, by either route.
 *
 * Directly with WRITE_SECURE_SETTINGS, which a running server hands the app and which keeps working with the server
 * stopped after that; or through a running server, which is shell and may write these settings itself.
 *
 * The second route is the one that matters on a phone whose shell cannot hand permissions out: `pm grant` answers
 * "neither user 2000 nor current process has GRANT_RUNTIME_PERMISSIONS", so the grant can never arrive (issue #151).
 * Nothing about writing `adb_wifi_enabled` needs the app to hold the permission when the server can write it instead.
 */
fun Context.canWriteSecureSettings(): Boolean = hasWriteSecureSettings() || Shizuku.pingBinder()

/**
 * Whether [startMethod] is going to need a secure setting written before it can work.
 *
 * Only the wireless flow ever does: it may have to switch wireless debugging on, and the TLS port isn't advertised
 * without it. USB and the TCP port need nothing of the sort, and neither does a wireless start where the toggle is
 * already on so those shouldn't be held up for a permission they won't use.
 *
 * Only a toggle that is definitely off is refused here. Android 17 QPR3 hides `adb_wifi_enabled` from apps, so a zero
 * there is unknown rather than off, and refusing it would stop a fresh install before it could even look for a port
 * (issue #224). Unknown starts go ahead, and the start's own timeout reports the missing permission when discovery
 * finds nothing.
 *
 * Starting without a network is a wireless start too, and the one this question matters most for: with the toggle off
 * there is no other way for it to come on, because the Settings switch cannot be reached without a network and the
 * write is what a device that is offline needs.
 */
fun Context.needsWriteSecureSettingsFor(@ShizukuSettings.StartMethod startMethod: Int): Boolean =
    (startMethod == ShizukuSettings.StartMethod.WIRELESS || startMethod == ShizukuSettings.StartMethod.LOOPBACK) &&
        EnvironmentUtils.wirelessDebuggingState() == DebugSwitchState.OFF

/**
 * Grants us WRITE_SECURE_SETTINGS through the already running server.
 *
 * The permission can only be handed out over ADB. A running server *is* ADB, so it can pass the permission on the same
 * way `pm grant` does, and the user never has to run that command.
 *
 * Safe to call whenever a server is seen running: it returns immediately once the permission is there, and grants at
 * most once per install.
 */
fun grantWriteSecureSettingsIfNeeded() = grantThroughServerIfNeeded(WRITE_SECURE_SETTINGS)

/**
 * Writes a global setting, and shrugs when the app isn't allowed to.
 *
 * Every one of these writes is a nudge to adbd switch a debugging toggle on, or bounce it so it re-announces itself and
 * without WRITE_SECURE_SETTINGS the settings provider *throws* instead of ignoring it. A denied nudge should fail the
 * nudge, nothing more.
 */
fun Context.writeGlobalSetting(key: String, value: Int): Boolean =
    writeGlobal(key, value.toString()) { Settings.Global.putInt(contentResolver, key, value) }

fun Context.writeGlobalLongSetting(key: String, value: Long): Boolean =
    writeGlobal(key, value.toString()) { Settings.Global.putLong(contentResolver, key, value) }

/**
 * Writes global setting [key] as [value], directly where the app may and through the server where it may not, answering
 * whether it is now what was asked for.
 *
 * The read back decides for a setting that is readable. Android 17 hides some of them from apps, and there the absence
 * of a SecurityException is the evidence; a redacted 0 must not be mistaken for a successful write of 0.
 *
 * The shell write is skipped on the main thread: it blocks on the server answering, and a server that has stopped
 * answering should be a failed write rather than an ANR.
 */
private fun Context.writeGlobal(key: String, value: String, direct: () -> Unit): Boolean {
    val directWritten = runCatching { direct() }.isSuccess
    val redacted = EnvironmentUtils.isDebugSwitchReadRedacted(key)
    return when {
        if (redacted) directWritten else readGlobalSetting(key) == value -> true
        Looper.myLooper() == Looper.getMainLooper() -> {
            Diag.warn(
                AppConstants.TAG,
                "Could not write the $key setting, and the shell fallback cannot run on the main thread",
            )
            false
        }
        redacted -> writeRedactedThroughShell(key, value)
        else -> writeThroughShell(key, value)
    }
}

/** The marker is needed because `settings put` prints nothing on success, and the value cannot be read back. */
private fun writeRedactedThroughShell(key: String, value: String): Boolean {
    val written =
        runCatching { runShellCommand("settings put global $key $value && echo ok") }.getOrNull()?.trim() == "ok"
    if (!written) Diag.warn(AppConstants.TAG, "Could not write the $key setting (WRITE_SECURE_SETTINGS missing?)")
    return written
}

/** The same fallback the Labs switches use: the server is shell, and shell writes these. */
private fun Context.writeThroughShell(key: String, value: String): Boolean {
    runCatching { runShellCommand("settings put global $key $value") }
    val written = readGlobalSetting(key) == value
    if (!written) Diag.warn(AppConstants.TAG, "Could not write the $key setting (WRITE_SECURE_SETTINGS missing?)")
    return written
}

private fun Context.readGlobalSetting(key: String): String? =
    runCatching { Settings.Global.getString(contentResolver, key) }.getOrNull()
