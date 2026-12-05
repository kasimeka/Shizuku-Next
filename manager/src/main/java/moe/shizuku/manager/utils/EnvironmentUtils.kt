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
import moe.shizuku.manager.start.StartTransport

private val appContext = ShizukuApplication.appContext

private const val DEVELOPMENT_SETTINGS_ENABLED = "development_settings_enabled"
private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

/** What a platform debugging switch says, including when Android hides it. */
enum class DebugSwitchState {
    ON,
    OFF,

    /** The setting was hidden or could not be read, so 0 is not proof that it is off. */
    UNKNOWN,
}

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
        return if (isTelevision()) Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        else Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    /** Whether a start has to wait for a network before it can reach the TLS port. */
    fun isWifiRequired(): Boolean =
        StartTransport.wifiRequired(
            getAdbTcpPort(),
            ShizukuSettings.getTcpMode(),
            ShizukuSettings.startsOverLoopback(),
        )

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

    fun isUsbDebuggingEnabled(): Boolean = isAdbEnabled()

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

    /**
     * How a platform debugging switch reads when the raw setting is [rawOn].
     *
     * Android 17 redacts these settings to 0, so on that platform a 0 means the value cannot be read rather than off.
     * They read as on, which is the answer the redaction leaves available. Everything else keeps the raw value.
     */
    internal fun platformDebugSwitchOn(key: String, rawOn: Boolean, sdkInt: Int): Boolean =
        platformDebugSwitchState(key, rawOn, sdkInt) != DebugSwitchState.OFF

    /** The three answers a platform debug switch can give without inventing an off state. */
    internal fun platformDebugSwitchState(
        key: String,
        rawOn: Boolean,
        sdkInt: Int,
    ): DebugSwitchState =
        when {
            rawOn -> DebugSwitchState.ON
            sdkInt >= 37 && key in REDACTED_DEBUG_SETTINGS -> DebugSwitchState.UNKNOWN
            else -> DebugSwitchState.OFF
        }

    /** Whether [key] is one of the settings Android 17 redacts on this platform. */
    internal fun isDebugSwitchReadRedacted(
        key: String,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean = sdkInt >= 37 && key in REDACTED_DEBUG_SETTINGS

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

    /**
     * Whether this platform will not run wireless debugging without a wireless network.
     *
     * Android 17 (SDK 37) is that release: its AdbWifiNetworkMonitor answers "Not connected to any wireless network.
     * Not enabling adbwifi." and stops adbd again within milliseconds, measured with this app's own local-only hotspot
     * up. Older releases start the server and stop it only when their own constraint check fires, which is the race a
     * no-network start rides - so the behaviour written for Android 17 is kept to Android 17, and older platforms keep
     * what they had.
     */
    fun isAdbWifiOverhauled(): Boolean = Build.VERSION.SDK_INT >= 37

    fun isWifiConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
