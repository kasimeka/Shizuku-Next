package moe.shizuku.manager.start

import moe.shizuku.manager.ShizukuSettings.StartMethod

/**
 * Pure policy for ADB / Wi-Fi / Without-Wi-Fi / TCP / Auto-disable settings.
 *
 * Encodes the Android platform invariant that `adbd` (and `shizuku_server` in its cgroup) stays alive iff at least one
 * of `adb_enabled` or `adb_wifi_enabled` is 1, and that turning Wi-Fi off clears `adb_wifi_enabled` so TCP mode
 * requires `adb_enabled=1`.
 *
 * Only genuinely impossible or self-defeating states are disallowed; every valid combination (including `on stop`
 * auto-disable and `WIRELESS + tcpMode + autoDisableWirelessAfterStart`) stays allowed.
 */
object StartConfigPolicy {

    enum class TransportMethod {
        WIRELESS,
        LOOPBACK,
        USB,
        ROOT,
        SYSTEM;

        companion object {
            fun fromInt(@StartMethod raw: Int): TransportMethod =
                when (raw) {
                    StartMethod.WIRELESS -> WIRELESS
                    StartMethod.LOOPBACK -> LOOPBACK
                    StartMethod.USB -> USB
                    StartMethod.ROOT -> ROOT
                    StartMethod.SYSTEM -> SYSTEM
                    else -> WIRELESS
                }
        }
    }

    enum class Rule {
        ALLOWED,
        REQUIRED,
        IMPOSSIBLE,
        NOT_APPLICABLE,
    }

    data class Config(
        val method: TransportMethod,
        val tcpMode: Boolean,
        val adbFallback: Boolean = false,
        val waitForWifi: Boolean = false,
        val autoDisableUsb: Boolean = false,
        val autoDisableUsbAfterStart: Boolean = false,
        val autoDisableWireless: Boolean = false,
        val autoDisableWirelessAfterStart: Boolean = false,
    )

    data class Constraints(
        val tcpMode: Rule,
        val waitForWifi: Rule,
        val autoDisableUsbAfterStart: Rule,
        val autoDisableWirelessAfterStart: Rule,
    )

    data class RequiredTransports(
        val keepUsb: Boolean,
        val keepWireless: Boolean,
    )

    /** What the running server is, which is what its uid says. */
    enum class ServerKind {
        NOT_RUNNING,

        /** Started through ADB, so a child of adbd, which it dies with. */
        ADB,
        ROOT,
        SYSTEM;

        val dependsOnAdbd: Boolean
            get() = this == ADB
    }

    /**
     * Root and system are their own uids, and anything else running came through ADB. adb root on a debuggable build is
     * uid 0 too, though adbd's child, and is not told apart. Which ADB connection started a server is not knowable:
     * adbd keeps no such link.
     */
    fun serverKind(running: Boolean, serverUid: Int): ServerKind =
        when {
            !running -> ServerKind.NOT_RUNNING
            serverUid == SYSTEM_UID -> ServerKind.SYSTEM
            serverUid == ROOT_UID -> ServerKind.ROOT
            else -> ServerKind.ADB
        }

    private const val ROOT_UID = 0
    private const val SYSTEM_UID = 1000

    fun evaluate(config: Config): Constraints {
        val tcpRule =
            when (config.method) {
                TransportMethod.WIRELESS,
                TransportMethod.LOOPBACK -> Rule.ALLOWED
                TransportMethod.USB,
                TransportMethod.ROOT,
                TransportMethod.SYSTEM -> Rule.NOT_APPLICABLE
            }

        val effectiveTcp =
            when (tcpRule) {
                Rule.REQUIRED -> true
                Rule.ALLOWED -> config.tcpMode
                Rule.IMPOSSIBLE,
                Rule.NOT_APPLICABLE -> false
            }

        val waitForWifiRule =
            when (config.method) {
                TransportMethod.WIRELESS -> Rule.ALLOWED
                TransportMethod.LOOPBACK -> Rule.IMPOSSIBLE
                TransportMethod.USB,
                TransportMethod.ROOT,
                TransportMethod.SYSTEM -> Rule.NOT_APPLICABLE
            }

        val usbAfterStartRule =
            when (config.method) {
                TransportMethod.WIRELESS -> if (effectiveTcp) Rule.IMPOSSIBLE else Rule.ALLOWED
                // Loopback keeps adbd up by itself, without USB debugging, TCP mode or not.
                TransportMethod.LOOPBACK -> Rule.ALLOWED
                TransportMethod.USB -> Rule.IMPOSSIBLE
                TransportMethod.ROOT -> if (config.adbFallback) Rule.IMPOSSIBLE else Rule.ALLOWED
                TransportMethod.SYSTEM -> Rule.ALLOWED
            }

        val wirelessAfterStartRule =
            when (config.method) {
                TransportMethod.WIRELESS -> if (effectiveTcp) Rule.ALLOWED else Rule.IMPOSSIBLE
                // Loopback runs on the wireless debugging setting holding adbd up; turning it off stops the server.
                TransportMethod.LOOPBACK -> Rule.IMPOSSIBLE
                TransportMethod.USB,
                TransportMethod.ROOT,
                TransportMethod.SYSTEM -> Rule.ALLOWED
            }

        return Constraints(
            tcpMode = tcpRule,
            waitForWifi = waitForWifiRule,
            autoDisableUsbAfterStart = usbAfterStartRule,
            autoDisableWirelessAfterStart = wirelessAfterStartRule,
        )
    }

    fun normalize(config: Config): Config {
        val c = evaluate(config)
        return config.copy(
            tcpMode =
                when (c.tcpMode) {
                    Rule.REQUIRED -> true
                    Rule.IMPOSSIBLE -> false
                    Rule.ALLOWED,
                    Rule.NOT_APPLICABLE -> config.tcpMode
                },
            waitForWifi =
                when (c.waitForWifi) {
                    Rule.IMPOSSIBLE -> false
                    Rule.REQUIRED -> true
                    Rule.ALLOWED,
                    Rule.NOT_APPLICABLE -> config.waitForWifi
                },
            autoDisableUsbAfterStart =
                when (c.autoDisableUsbAfterStart) {
                    Rule.IMPOSSIBLE -> false
                    Rule.REQUIRED -> true
                    Rule.ALLOWED,
                    Rule.NOT_APPLICABLE -> config.autoDisableUsbAfterStart
                },
            autoDisableWirelessAfterStart =
                when (c.autoDisableWirelessAfterStart) {
                    Rule.IMPOSSIBLE -> false
                    Rule.REQUIRED -> true
                    Rule.ALLOWED,
                    Rule.NOT_APPLICABLE -> config.autoDisableWirelessAfterStart
                },
        )
    }

    /** Which ADB transport toggles "Disable Developer options" must keep enabled for [config]. */
    fun requiredActiveTransports(config: Config): RequiredTransports {
        val norm = normalize(config)
        return when (norm.method) {
            TransportMethod.WIRELESS ->
                RequiredTransports(
                    keepUsb = norm.tcpMode,
                    keepWireless = true,
                )
            TransportMethod.USB ->
                RequiredTransports(
                    keepUsb = true,
                    keepWireless = false,
                )
            TransportMethod.LOOPBACK ->
                RequiredTransports(
                    keepUsb = false,
                    keepWireless = true,
                )
            TransportMethod.ROOT,
            TransportMethod.SYSTEM ->
                RequiredTransports(
                    keepUsb = true,
                    keepWireless = true,
                )
        }
    }
}
