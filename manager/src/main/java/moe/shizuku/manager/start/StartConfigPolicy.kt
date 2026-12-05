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

    /** What turning a debugging switch off would cut, which is what its warning says. */
    enum class CutReason {
        /** The classic ADB TCP port lives behind USB debugging, and every connection over it goes with it. */
        CLASSIC_PORT_CLOSES,

        /** A server that came through ADB lives as long as adbd, which needs one of the two switches on. */
        ONLY_ACTIVE_ADB_TRANSPORT
    }

    /** How the running server was started, as far as this app's records of its own starts can tell. */
    enum class StartedOver {
        NOT_RUNNING,
        CLASSIC_PORT,
        WIRELESS_DEBUGGING,
        ROOT,
        SYSTEM,

        /** Through ADB, but not by a start of this app's this boot: from a computer, for instance. */
        UNKNOWN;

        /** Whether the server lives in adbd's process tree, so dies with adbd. */
        val dependsOnAdbd: Boolean
            get() = this == CLASSIC_PORT || this == WIRELESS_DEBUGGING || this == UNKNOWN
    }

    /**
     * How the server was started: its uid says system, the Root method says root, and the port this app's last ADB
     * start reached adbd on, if it is from this boot, says which ADB transport.
     */
    fun startedOver(
        running: Boolean,
        serverUid: Int,
        @StartMethod runningMethod: Int,
        lastPort: Int,
        lastPortBoot: Int,
        bootCount: Int,
        classicPort: Int
    ): StartedOver = when {
        !running -> StartedOver.NOT_RUNNING
        serverUid == SYSTEM_UID -> StartedOver.SYSTEM
        // Root through ADB (adb root, on debuggable builds) is still adbd's child, so only the Root method counts.
        serverUid == ROOT_UID && runningMethod == StartMethod.ROOT -> StartedOver.ROOT
        lastPort <= 0 || bootCount < 0 || lastPortBoot != bootCount -> StartedOver.UNKNOWN
        runningMethod == StartMethod.USB || lastPort == classicPort -> StartedOver.CLASSIC_PORT
        runningMethod == StartMethod.WIRELESS || runningMethod == StartMethod.WIRELESS_NO_NETWORK ->
            StartedOver.WIRELESS_DEBUGGING
        else -> StartedOver.UNKNOWN
    }

    private const val ROOT_UID = 0
    private const val SYSTEM_UID = 1000

    sealed interface ToggleImpact {
        data object Safe : ToggleImpact
        data class Cuts(val reason: CutReason) : ToggleImpact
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
            // Offline goes over wireless debugging, like WIRELESS, unless the classic port carries it.
            TransportMethod.WIRELESS_NO_NETWORK ->
                if (effectiveTcp || config.classicPortRequired) Rule.IMPOSSIBLE else Rule.ALLOWED
            TransportMethod.USB -> Rule.IMPOSSIBLE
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
            TransportMethod.WIRELESS_NO_NETWORK -> RequiredTransports(
                keepUsb = norm.tcpMode,
                keepWireless = true
            )
            TransportMethod.ROOT,
            TransportMethod.SYSTEM -> RequiredTransports(
                keepUsb = true,
                keepWireless = true
            )
        }
    }

    /**
     * What turning [toggle] off right now would cut, and why.
     *
     * [classicPortOpen] is whether adbd listens on the classic TCP port. That port closes with USB debugging even while
     * wireless debugging stays on, dropping any computer connected to it, whether Shizuku runs or not. A server that
     * came through ADB lives as long as adbd, which runs while either switch is on. Developer options is safe: writing
     * it leaves adbd running, which is what ADB without Developer options relies on.
     */
    fun turningOffImpact(
        toggle: DebugToggle,
        startedOver: StartedOver,
        usbOn: Boolean,
        wirelessOn: Boolean,
        classicPortOpen: Boolean
    ): ToggleImpact = when (toggle) {
        DebugToggle.DEVELOPER_OPTIONS -> ToggleImpact.Safe

        DebugToggle.USB_DEBUGGING -> when {
            classicPortOpen -> ToggleImpact.Cuts(CutReason.CLASSIC_PORT_CLOSES)
            startedOver.dependsOnAdbd && !wirelessOn -> ToggleImpact.Cuts(CutReason.ONLY_ACTIVE_ADB_TRANSPORT)
            else -> ToggleImpact.Safe
        }

        DebugToggle.WIRELESS_DEBUGGING ->
            if (startedOver.dependsOnAdbd && !usbOn) ToggleImpact.Cuts(CutReason.ONLY_ACTIVE_ADB_TRANSPORT)
            else ToggleImpact.Safe
    }
}
