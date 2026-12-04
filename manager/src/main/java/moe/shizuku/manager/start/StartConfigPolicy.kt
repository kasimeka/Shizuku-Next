package moe.shizuku.manager.start

import moe.shizuku.manager.ShizukuSettings.StartMethod

/**
 * Pure policy for ADB / Wi-Fi / Without-Wi-Fi / TCP / Auto-disable settings.
 *
 * Encodes the Android platform invariant that `adbd` (and `shizuku_server` in its cgroup)
 * stays alive iff at least one of `adb_enabled` or `adb_wifi_enabled` is 1, and that turning
 * Wi-Fi off clears `adb_wifi_enabled` so TCP mode requires `adb_enabled=1`.
 *
 * Only genuinely impossible or self-defeating states are disallowed; every valid combination
 * (including `on stop` auto-disable and `WIRELESS + tcpMode + autoDisableWirelessAfterStart`)
 * stays allowed.
 */
object StartConfigPolicy {

    enum class TransportMethod {
        WIRELESS,
        WIRELESS_NO_NETWORK,
        USB,
        ROOT,
        SYSTEM;

        companion object {
            fun fromInt(@StartMethod raw: Int): TransportMethod = when (raw) {
                StartMethod.WIRELESS -> WIRELESS
                StartMethod.WIRELESS_NO_NETWORK -> WIRELESS_NO_NETWORK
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
        NOT_APPLICABLE
    }

    data class Config(
        val method: TransportMethod,
        val tcpMode: Boolean,
        val adbFallback: Boolean = false,
        val classicPortRequired: Boolean = false,
        val waitForWifi: Boolean = false,
        val autoDisableUsb: Boolean = false,
        val autoDisableUsbAfterStart: Boolean = false,
        val autoDisableWireless: Boolean = false,
        val autoDisableWirelessAfterStart: Boolean = false
    )

    data class Constraints(
        val tcpMode: Rule,
        val waitForWifi: Rule,
        val autoDisableUsbAfterStart: Rule,
        val autoDisableWirelessAfterStart: Rule
    )

    data class RequiredTransports(
        val keepUsb: Boolean,
        val keepWireless: Boolean
    )

    enum class DebugToggle {
        DEVELOPER_OPTIONS,
        USB_DEBUGGING,
        WIRELESS_DEBUGGING
    }

    enum class StopReason {
        USB_TRANSPORT_ACTIVE,
        TCP_MODE_NEEDS_USB,
        WIRELESS_TRANSPORT_ACTIVE,
        ONLY_ACTIVE_ADB_TRANSPORT
    }

    sealed interface ToggleImpact {
        data object Safe : ToggleImpact
        data class WillStopShizuku(val reason: StopReason) : ToggleImpact
    }

    fun evaluate(config: Config): Constraints {
        val tcpRule = when (config.method) {
            TransportMethod.WIRELESS -> Rule.ALLOWED
            TransportMethod.WIRELESS_NO_NETWORK ->
                if (config.classicPortRequired) Rule.REQUIRED else Rule.ALLOWED
            TransportMethod.USB, TransportMethod.ROOT, TransportMethod.SYSTEM -> Rule.NOT_APPLICABLE
        }

        val effectiveTcp = when (tcpRule) {
            Rule.REQUIRED -> true
            Rule.ALLOWED -> config.tcpMode
            Rule.IMPOSSIBLE, Rule.NOT_APPLICABLE -> false
        }

        val waitForWifiRule = when (config.method) {
            TransportMethod.WIRELESS -> Rule.ALLOWED
            TransportMethod.WIRELESS_NO_NETWORK -> Rule.IMPOSSIBLE
            TransportMethod.USB, TransportMethod.ROOT, TransportMethod.SYSTEM -> Rule.NOT_APPLICABLE
        }

        val usbAfterStartRule = when (config.method) {
            TransportMethod.WIRELESS ->
                if (effectiveTcp) Rule.IMPOSSIBLE else Rule.ALLOWED
            TransportMethod.WIRELESS_NO_NETWORK, TransportMethod.USB -> Rule.IMPOSSIBLE
            TransportMethod.ROOT ->
                if (config.adbFallback) Rule.IMPOSSIBLE else Rule.ALLOWED
            TransportMethod.SYSTEM -> Rule.ALLOWED
        }

        val wirelessAfterStartRule = when (config.method) {
            TransportMethod.WIRELESS, TransportMethod.WIRELESS_NO_NETWORK ->
                if (effectiveTcp) Rule.ALLOWED else Rule.IMPOSSIBLE
            TransportMethod.USB, TransportMethod.ROOT, TransportMethod.SYSTEM -> Rule.ALLOWED
        }

        return Constraints(
            tcpMode = tcpRule,
            waitForWifi = waitForWifiRule,
            autoDisableUsbAfterStart = usbAfterStartRule,
            autoDisableWirelessAfterStart = wirelessAfterStartRule
        )
    }

    fun normalize(config: Config): Config {
        val c = evaluate(config)
        return config.copy(
            tcpMode = when (c.tcpMode) {
                Rule.REQUIRED -> true
                Rule.IMPOSSIBLE -> false
                Rule.ALLOWED, Rule.NOT_APPLICABLE -> config.tcpMode
            },
            waitForWifi = when (c.waitForWifi) {
                Rule.IMPOSSIBLE -> false
                Rule.REQUIRED -> true
                Rule.ALLOWED, Rule.NOT_APPLICABLE -> config.waitForWifi
            },
            autoDisableUsbAfterStart = when (c.autoDisableUsbAfterStart) {
                Rule.IMPOSSIBLE -> false
                Rule.REQUIRED -> true
                Rule.ALLOWED, Rule.NOT_APPLICABLE -> config.autoDisableUsbAfterStart
            },
            autoDisableWirelessAfterStart = when (c.autoDisableWirelessAfterStart) {
                Rule.IMPOSSIBLE -> false
                Rule.REQUIRED -> true
                Rule.ALLOWED, Rule.NOT_APPLICABLE -> config.autoDisableWirelessAfterStart
            }
        )
    }

    /**
     * Which ADB transport toggles "Disable Developer options" must keep enabled for [config].
     */
    fun requiredActiveTransports(config: Config): RequiredTransports {
        val norm = normalize(config)
        return when (norm.method) {
            TransportMethod.WIRELESS -> RequiredTransports(
                keepUsb = norm.tcpMode,
                keepWireless = true
            )
            TransportMethod.USB -> RequiredTransports(
                keepUsb = true,
                keepWireless = false
            )
            TransportMethod.WIRELESS_NO_NETWORK,
            TransportMethod.ROOT,
            TransportMethod.SYSTEM -> RequiredTransports(
                keepUsb = true,
                keepWireless = true
            )
        }
    }

    /**
     * Whether turning [toggle] OFF right now will stop a running Shizuku server, and why.
     */
    fun turningOffImpact(
        toggle: DebugToggle,
        running: Boolean,
        config: Config,
        usbOn: Boolean,
        wirelessOn: Boolean
    ): ToggleImpact {
        if (!running) return ToggleImpact.Safe
        val norm = normalize(config)

        return when (toggle) {
            DebugToggle.DEVELOPER_OPTIONS -> ToggleImpact.Safe

            DebugToggle.USB_DEBUGGING -> when {
                norm.method == TransportMethod.USB ->
                    ToggleImpact.WillStopShizuku(StopReason.USB_TRANSPORT_ACTIVE)
                norm.tcpMode && !wirelessOn ->
                    ToggleImpact.WillStopShizuku(StopReason.TCP_MODE_NEEDS_USB)
                !wirelessOn ->
                    ToggleImpact.WillStopShizuku(StopReason.ONLY_ACTIVE_ADB_TRANSPORT)
                else -> ToggleImpact.Safe
            }

            DebugToggle.WIRELESS_DEBUGGING -> when {
                (norm.method == TransportMethod.WIRELESS ||
                    norm.method == TransportMethod.WIRELESS_NO_NETWORK) &&
                    !norm.tcpMode && !usbOn ->
                    ToggleImpact.WillStopShizuku(StopReason.WIRELESS_TRANSPORT_ACTIVE)
                !usbOn ->
                    ToggleImpact.WillStopShizuku(StopReason.ONLY_ACTIVE_ADB_TRANSPORT)
                else -> ToggleImpact.Safe
            }
        }
    }
}
