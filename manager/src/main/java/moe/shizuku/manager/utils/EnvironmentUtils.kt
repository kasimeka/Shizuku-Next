package moe.shizuku.manager.utils

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemProperties
import android.provider.Settings
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings

private val appContext = ShizukuApplication.appContext

private const val DEVELOPMENT_SETTINGS_ENABLED = "development_settings_enabled"
private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

/** Android 17, the first release that redacts the debug switches. */
private const val SDK_REDACTING_DEBUG_SWITCHES = 37

/** What a platform debugging switch says, including when Android hides it. */
enum class DebugSwitchState {
    ON,
    OFF,

    /** The setting was hidden or could not be read, so 0 is not proof that it is off. */
    UNKNOWN,
}

// The one place every slice asks about the platform it runs on; splitting it would only scatter its callers.
@Suppress("TooManyFunctions")
object EnvironmentUtils {

    /**
     * The debug switches Android 17 redacts to 0 for third-party apps.
     *
     * A read of 0 there no longer means off, and neither does a read after this app has written the switch on. Android
     * 17 QPR3 also hides wireless debugging, which the first Android 17 release left readable, so all three have to be
     * treated as unknown rather than off.
     */
    private val REDACTED_DEBUG_SETTINGS =
        setOf(
            Settings.Global.ADB_ENABLED,
            DEVELOPMENT_SETTINGS_ENABLED,
            ADB_WIFI_ENABLED,
        )

    @JvmStatic
    fun isWatch(): Boolean {
        return (appContext.getSystemService(UiModeManager::class.java).currentModeType ==
            Configuration.UI_MODE_TYPE_WATCH)
    }

    @JvmStatic
    fun isTelevision(): Boolean {
        return (appContext.getSystemService(UiModeManager::class.java).currentModeType ==
            Configuration.UI_MODE_TYPE_TELEVISION ||
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
    }

    fun isTlsSupported(): Boolean {
        return !isTelevision() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }

    fun getAdbTcpPort(): Int {
        var port = SystemProperties.getInt("service.adb.tcp.port", -1)
        if (port == -1) port = SystemProperties.getInt("persist.adb.tcp.port", -1)
        if (port == -1 && isTelevision() && !isTlsSupported()) port = ShizukuSettings.getTcpPort()
        return port
    }

    /**
     * The port adbd's wireless (TLS) server listens on, or -1 when the property does not say.
     *
     * The platform sets it when the wireless server comes up and clears it with the daemon, and init resets every
     * `service.*` property at boot, so a value here belongs to this boot - which a remembered port cannot promise.
     * Whether an app may read it is the platform's and the vendor's decision (SELinux), and an unreadable property
     * reads as unset, so -1 means "not known" and not "no wireless server".
     */
    fun getAdbTlsPort(): Int = SystemProperties.getInt("service.adb.tls.port", -1)

    /** The platform's count of boots, or -1 where it is not available. */
    fun getBootCount(): Int = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /**
     * Whether the platform's Developer options switch is on.
     *
     * This is the platform setting, not whether this app makes the screen reachable: the context helper
     * `isDeveloperOptionsEnabled` answers that, including this app's own hiding setting. Android 17 redacts the raw
     * value, so it reads as on there.
     */
    fun isDeveloperOptionsSwitchOn(): Boolean = isDebugSwitchOn(DEVELOPMENT_SETTINGS_ENABLED)

    /**
     * Whether USB debugging is on.
     *
     * Android 17 (SDK 37) redacts `Settings.Global.ADB_ENABLED` to 0 for third-party apps, so a 0 there no longer means
     * the toggle is off. Believing it made the app announce that USB debugging was disabled on devices where it was on,
     * and made the TCP-mode path refuse to run at all. On that platform the setting says nothing and the toggle is
     * assumed on, which is what the redaction is asking apps to do.
     */
    fun isAdbEnabled(): Boolean = isDebugSwitchOn(Settings.Global.ADB_ENABLED)

    /**
     * Whether wireless debugging is switched on, or unknown when the platform hides it.
     *
     * The platform keeps it in the `adb_wifi_enabled` global setting - the one its own Developer options page writes,
     * and the one this app already writes when a start needs it - and offers no API for reading it back. A zero is "not
     * on" only where the setting is still readable; Android 17 QPR3 hides it from third-party apps, so there it is
     * unknown.
     */
    fun wirelessDebuggingState(): DebugSwitchState =
        debugSwitchState(
            ADB_WIFI_ENABLED,
            runCatching {
                    Settings.Global.getInt(appContext.contentResolver, ADB_WIFI_ENABLED, 0) != 0
                }
                .getOrNull(),
            Build.VERSION.SDK_INT,
        )

    /**
     * Whether wireless debugging is switched on.
     *
     * Unknown is treated as on: a redacted zero is not evidence that the toggle is off, and the start paths that ask
     * this question have their own fallback when discovery finds no port.
     */
    fun isWirelessDebuggingEnabled(): Boolean = wirelessDebuggingState() != DebugSwitchState.OFF

    /** The three answers a platform debug switch can give without inventing an off state. */
    internal fun platformDebugSwitchState(
        key: String,
        rawOn: Boolean,
        sdkInt: Int,
    ): DebugSwitchState =
        when {
            rawOn -> DebugSwitchState.ON
            isDebugSwitchReadRedacted(key, sdkInt) -> DebugSwitchState.UNKNOWN
            else -> DebugSwitchState.OFF
        }

    /** Whether [key] is one of the settings Android 17 redacts on this platform. */
    internal fun isDebugSwitchReadRedacted(
        key: String,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean = sdkInt >= SDK_REDACTING_DEBUG_SWITCHES && key in REDACTED_DEBUG_SETTINGS

    private fun debugSwitchState(
        key: String,
        rawOn: Boolean?,
        sdkInt: Int,
    ): DebugSwitchState {
        if (rawOn == null) return DebugSwitchState.UNKNOWN
        return platformDebugSwitchState(key, rawOn, sdkInt)
    }

    private fun isDebugSwitchOn(key: String): Boolean =
        debugSwitchState(
            key,
            runCatching {
                    Settings.Global.getInt(appContext.contentResolver, key, 0) != 0
                }
                .getOrNull(),
            Build.VERSION.SDK_INT,
        ) != DebugSwitchState.OFF

    fun isWifiConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.activeNetwork?.let(cm::getNetworkCapabilities)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ==
            true
    }
}
