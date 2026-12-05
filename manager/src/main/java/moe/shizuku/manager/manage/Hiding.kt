package moe.shizuku.manager.manage

import android.content.ContentResolver
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.content.edit
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.start.AdbEnvironment
import moe.shizuku.manager.start.liveAdbEnvironment
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku

/**
 * One setting a restrictive app reads, and the value it is unhappy with.
 *
 * [namespace] and [name] are the arguments of `settings put`, and [hidden] is what the app should see instead of the
 * truth. Accessibility is two keys and not one - the switch and the list of what it turns on - so a signal is a list of
 * them and is only hidden when every one of them says so.
 */
data class SettingKey(
    val namespace: String,
    val name: String,
    val hidden: String,
    /**
     * What to write when the setting is hidden and nothing was recorded to put back.
     *
     * Null for the keys where no value can stand in for what the user had: an accessibility service list is theirs and
     * cannot be invented, and a private DNS hostname is theirs too. For those the recorded value is the only way back,
     * which is why it is never thrown away.
     */
    val visible: String? = null,
) {
    val id: String
        get() = "$namespace/$name"
}

/**
 * What a banking app, a payment app or a game looks at to decide this device is not one it will run on.
 *
 * Every one of these is a real setting on the device, and hiding it means really changing it: the shell writes the
 * value and every app that reads it afterwards sees the lie. That is the whole of what can be done without root, and it
 * is worth being plain about the limit. An app that reads its own process can be lied to alone, which is what the
 * Xposed modules do; a setting read through the settings provider is answered for whoever asks, and there is no way
 * from outside the system to answer one caller differently from the next.
 *
 * So a signal is hidden for the device while it is hidden, which is why the lists matter and why the watch exists:
 * hiding is for the length of the app that objects, and no longer.
 */
enum class Signal(
    @param:StringRes val labelRes: Int,
    val keys: List<SettingKey>,
) {
    DEVELOPER_OPTIONS(
        R.string.developer_options,
        listOf(SettingKey("global", "development_settings_enabled", "0", visible = "1")),
    ),
    USB_DEBUGGING(
        R.string.usb_debugging,
        listOf(SettingKey("global", "adb_enabled", "0", visible = "1")),
    ),
    WIRELESS_DEBUGGING(
        R.string.wireless_debugging,
        listOf(SettingKey("global", "adb_wifi_enabled", "0", visible = "1")),
    ),
    ACCESSIBILITY(
        R.string.accessibility_services,
        // The list first in both directions. Hiding empties the list and then turns the master
        // switch off; restoring puts the services back and only then turns the switch on. The
        // other order leaves the switch on with nothing to turn on, which the platform answers
        // by turning it back off - and that is a device whose accessibility stays off after the
        // app that was hidden from is closed.
        listOf(
            SettingKey("secure", "enabled_accessibility_services", ""),
            SettingKey("secure", "accessibility_enabled", "0", visible = "1"),
        ),
    ),

    /**
     * Both keys, because the mode is not the whole answer: a device on a hostname has that hostname written down beside
     * it, and an app that reads settings directly would find it still there while the mode said off. Restoring puts the
     * mode back and the hostname with it, which is the pair the settings screen writes and the pair to write back.
     */
    PRIVATE_DNS(
        R.string.hiding_signal_private_dns,
        listOf(
            SettingKey("global", "private_dns_mode", "off"),
            SettingKey("global", "private_dns_specifier", ""),
        ),
    ),

    /**
     * The tunnel, which is not a setting anywhere and cannot be written as one.
     *
     * There is no value in the settings provider that says a VPN is up: the state lives in a service, as a live
     * session, and an app reads it from the network it is routed over. So this one is not hidden by writing anything -
     * it is turned off by stopping the client that owns the tunnel and has to be started again, which is why it carries
     * no keys and answers [isHidden] from the platform instead.
     *
     * A tunnel is the device's, so this is the device's VPN going down, not one app being lied to.
     */
    VPN(
        R.string.hiding_signal_vpn,
        emptyList(),
    ),
}

/**
 * The settings, what they were before, and the apps that say when to lie.
 *
 * Each signal keeps two things: what its keys said before this app touched them, and the apps it is hidden for. The
 * apps are a rule and not a state - a listed app means "hide this while that app is in front" - and [reconcile] is the
 * whole of the rule: read the app in the foreground, hide the signals that name it, put back the rest.
 *
 * Nothing here trusts a write. Every change is read back and a signal counts as hidden only when the device says it is,
 * which is what lets a list say it did not take instead of showing a state the platform never agreed to. What the
 * values were is remembered per signal and restored exactly, because the point is putting things back: an accessibility
 * list is the user's own services and not something to guess at, and `settings delete` is the only honest way to
 * restore a key that was never set at all.
 */
object Hiding {

    private const val TAG = AppConstants.TAG

    private const val PREF_PREFIX_ORIGINALS = "hiding_originals_"
    private const val PREF_HIDDEN_KEYS = "hiding_hidden_keys"
    private const val PREF_HIDDEN_SINCE = "hiding_since"

    const val ACTION_RESTORE_HIDING = "moe.shizuku.manager.action.RESTORE_HIDING"
    const val ACTION_RESUME_HIDING = "moe.shizuku.manager.action.RESUME_HIDING"

    private fun originalsPref(signal: Signal) = "$PREF_PREFIX_ORIGINALS${signal.name}"

    // ---- reading -----------------------------------------------------------------

    /**
     * What a key says now, or null when it was never set.
     *
     * `settings get` prints `null` for a key that is not there and an empty line for one that is there and empty, and
     * [runShellCommand] reports both as nothing. The empty line is what an emptied accessibility list looks like and
     * the null is what a key nobody ever wrote looks like, so they are told apart here rather than two screens up.
     */
    private fun readKey(key: SettingKey): String? =
        runCatching { resolver.getString(key.namespace, key.name) }.getOrNull()

    /**
     * The settings provider, reached directly.
     *
     * This is the whole reason the feature survives hiding the connection: the app holds WRITE_SECURE_SETTINGS, so a
     * hide or a restore is one call from this process and does not need the shell at all. Done through Shizuku, hiding
     * wireless debugging kills the connection Shizuku is running on, and with it the server that was supposed to put it
     * back. The shell is left with the one job an app cannot do itself: saying which app is in the foreground.
     */
    private val resolver: ContentResolver
        get() = ShizukuApplication.application.contentResolver

    private fun ContentResolver.getString(namespace: String, name: String): String? =
        when (namespace) {
            "global" -> Settings.Global.getString(this, name)
            "secure" -> Settings.Secure.getString(this, name)
            else -> null
        }

    /**
     * Whether the shell can still be asked anything.
     *
     * The watch lives or dies by this, and it is checked before every pass: a server that is gone cannot say which app
     * is in front, and a device left hidden by a watch that stopped watching is the one outcome this feature must never
     * have.
     */
    fun shellAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /**
     * A signal is hidden only when every one of its keys says so, or when the tunnel is down.
     *
     * Android 17 redacts the three debugging switches to 0 for third-party apps, so a read there cannot tell the lie
     * from the truth. The write this app made is remembered instead - see [markHidden] - because otherwise hiding USB
     * debugging would see the redacted zero, decide it was already hidden, and never write anything at all.
     */
    fun isHidden(signal: Signal): Boolean =
        when (signal) {
            Signal.VPN -> HidingVpn.vpnTakenDown()
            else ->
                signal.keys.all { key ->
                    if (isRedacted(key)) key.id in hiddenKeys() else readKey(key) == key.hidden
                }
        }

    /**
     * Whether [key] is one of the debugging switches Android 17 hides from third-party apps.
     *
     * A raw zero there is not a value: it is what a redacted read looks like, and it says nothing about the switch. See
     * [EnvironmentUtils.isDebugSwitchReadRedacted].
     */
    private fun isRedacted(key: SettingKey): Boolean =
        key.namespace == "global" && EnvironmentUtils.isDebugSwitchReadRedacted(key.name)

    private fun hiddenKeys(): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(PREF_HIDDEN_KEYS, emptySet()).orEmpty().toSet()

    /** Remembers a redacted key this app wrote hidden, or forgets one it has put back. */
    private fun markHidden(key: SettingKey, hidden: Boolean) {
        val keys = if (hidden) hiddenKeys() + key.id else hiddenKeys() - key.id
        ShizukuSettings.getPreferences().edit { putStringSet(PREF_HIDDEN_KEYS, keys) }
    }

    /** When the settings were first hidden for the app in front, or 0 when nothing is hidden. */
    private fun hiddenSince(): Long = ShizukuSettings.getPreferences().getLong(PREF_HIDDEN_SINCE, 0L)

    private fun forgetHiddenSince() {
        ShizukuSettings.getPreferences().edit { remove(PREF_HIDDEN_SINCE) }
    }

    // ---- the rule ----------------------------------------------------------------

    /**
     * One pass of the rule: the app in front decides.
     *
     * Everything is derived from the foreground each time rather than tracked as state, which is what makes this
     * recoverable: whatever is hidden and should not be is put back on the next pass, including after the process was
     * killed in the middle of a hide.
     */
    fun reconcile(): String? {
        val foreground = HidingForeground.foregroundPackage()

        // An app this app just launched counts as in front until it really is: the hiding has to be
        // in place before the app reads the settings, and the app being in front is already too late
        // for that. See [HidingOpening.openWithHiding]. Dropped the moment the platform names it, so from there
        // the ordinary rule - hide while it is in front - is what holds it.
        val opening = HidingOpening.settle(foreground, HidingForeground.foregroundResumedAt)

        HidingCloses.forgetCloseOnceReopened(foreground)

        // When a non-Activity system overlay (e.g. BiometricPrompt) pauses a listed app,
        // foreground becomes null with no other app resumed. Keep holding the active hide until
        // another app actually resumes or the user closes the app.
        val candidate = foreground ?: lastHidingFor
        val inFront =
            opening
                ?: candidate?.takeIf {
                    !HidingCloses.closedByUserSince(it, hiddenSince()) && HidingCloses.mayActFor(it)
                }

        val held = Signal.entries.map { applyRule(it, inFront) }
        val hidingFor = if (held.any { it }) inFront else null

        noteHideEnded(hidingFor, foreground, opening)
        lastHidingFor = hidingFor

        if (hidingFor == null) {
            forgetHiddenSince()
            HidingCloses.managerStops.clear()
        }
        return hidingFor
    }

    /** Applies the rule to one signal, answering whether it is hidden for [inFront] afterwards. */
    private fun applyRule(signal: Signal, inFront: String?): Boolean {
        val apps = HidingLists.appsFor(signal)
        return when {
            // A mode somebody switched off is put back and left alone, list and all: turning it
            // off is a statement about now, not about the apps named on it.
            !HidingLists.isSignalEnabled(signal) -> {
                putBack(signal)
                false
            }
            apps.isEmpty() -> false
            // The one thing the watch will not do, whatever a list says: cut the connection it
            // is watching through. A list that names it stays named and is simply not applied.
            carriesSession(signal) -> {
                putBack(signal)
                false
            }
            inFront != null && inFront in apps -> {
                if (!isHidden(signal)) hide(signal)
                // Only a signal that is really hidden names the app, so the notification says
                // what is true rather than what was asked for.
                isHidden(signal)
            }
            // Only signals this app hid are put back; a setting that is already off with no
            // record belongs to the user or to another setting such as "Disable Developer
            // options" and must be left alone.
            else -> {
                putBack(signal)
                false
            }
        }
    }

    /**
     * Says once why a hide ended. The hidden window is the one stretch nobody can watch over adb, so when an app
     * complains that the settings came back while it was open, this line is the only account of what the watch saw at
     * that moment.
     */
    private fun noteHideEnded(hidingFor: String?, foreground: String?, opening: String?) {
        val wasHidingFor = lastHidingFor
        if (wasHidingFor == null || hidingFor != null) return

        val closedAt = HidingCloses.recordClose(wasHidingFor, hiddenSince())
        Diag.info(
            TAG,
            "stopped hiding for $wasHidingFor: foreground=${foreground ?: "nothing"}, " +
                "opening=${opening ?: "none"}, " +
                "closedByUser=${closedAt != null}",
        )
    }

    /** The app the last pass hid for, so the pass that lets go can say why. */
    private var lastHidingFor: String? = null

    // ---- changing ----------------------------------------------------------------

    /**
     * Whether hiding this signal would cut the connection Shizuku itself is running on.
     *
     * The setting hides, and then the server that hid it is gone: the shell is a child of the adb daemon that serves
     * this very toggle, so turning it off kills the shell mid-write, and with it the only thing that could have put the
     * setting back. Measured rather than guessed - with Shizuku started over wireless debugging, hiding it left three
     * writes unwritten and the server dead, the watchdog brought the server back, and the next pass killed it again.
     */
    private fun stopsShizuku(event: AdbEnvironment.Event): Boolean =
        AdbEnvironment.Loss.ShizukuStops in ShizukuApplication.application.liveAdbEnvironment().lossesFrom(event)

    fun carriesSession(signal: Signal): Boolean =
        !HidingForeground.hasUsageAccess() &&
            when (signal) {
                // A server that came through ADB lives as long as adbd, which runs while either
                // switch is on: a switch carries it when it is the only one on.
                Signal.WIRELESS_DEBUGGING -> stopsShizuku(AdbEnvironment.Event.WirelessDebugging(on = false))

                Signal.USB_DEBUGGING -> stopsShizuku(AdbEnvironment.Event.UsbDebugging(on = false))

                else -> false
            }

    /**
     * Whether [packageName] is on a list that is switched on and that the watch will apply.
     *
     * What decides whether an app opened from the launcher is worth restarting: an app no list applies to has nothing
     * to read again.
     */
    fun isListed(packageName: String): Boolean =
        Signal.entries.any { signal ->
            HidingLists.isSignalEnabled(signal) && packageName in HidingLists.appsFor(signal) && !carriesSession(signal)
        }

    /** All packages currently covered by an enabled, applicable hiding signal. */
    fun activeListedPackages(): Set<String> = buildSet {
        Signal.entries.forEach { signal ->
            if (HidingLists.isSignalEnabled(signal) && !carriesSession(signal)) {
                addAll(HidingLists.appsFor(signal))
            }
        }
    }

    /** Whether the accessibility list names [packageName] and is hidden now. */
    fun isAccessibilityHiddenFor(packageName: String): Boolean =
        HidingLists.isSignalEnabled(Signal.ACCESSIBILITY) &&
            packageName in HidingLists.appsFor(Signal.ACCESSIBILITY) &&
            isHidden(Signal.ACCESSIBILITY)

    /**
     * The stops [HidingOpening.restartForLaunch] made in this hiding interval, per app.
     *
     * Per app and not only the last one: a restart of a second listed app in the same interval must not overwrite the
     * first app's stop, or the first app's exit record reads as the user closing it - the settings come back while it
     * is open. Cleared when the interval ends, together with the time it began.
     */
    internal class ManagerStops {
        private val stops = HashMap<String, MutableList<Long>>()

        @Synchronized
        fun record(packageName: String, at: Long) {
            stops.getOrPut(packageName) { mutableListOf() }.add(at)
        }

        /**
         * The exits of [packageName] at [exits] that are not one of our stops, in their order.
         *
         * Each recorded stop accounts for one exit at most, the closest within the slack: a stop leaves exactly one
         * exit record behind, so any other exit near it - the user closing the reopened app a moment later - is still
         * the user's.
         */
        @Synchronized
        fun userExits(packageName: String, exits: List<Long>): List<Long> {
            val unmatched = exits.toMutableList()
            stops[packageName].orEmpty().sorted().forEach { stop ->
                unmatched
                    .filter { kotlin.math.abs(it - stop) <= LOOPBACK_STOP_SLACK_MS }
                    .minByOrNull { kotlin.math.abs(it - stop) }
                    ?.let { unmatched.remove(it) }
            }
            return unmatched
        }

        /**
         * The latest user exit of [packageName] at or after [sinceMillis], or null.
         *
         * Matched against our stops before the time filter, not after: a restart stops the app before the trampoline
         * hides anything, so its exit comes before the hide began. Filtered out first, it was never matched, and the
         * stop left over took the user's own close.
         */
        @Synchronized
        fun latestUserExit(packageName: String, exits: List<Long>, sinceMillis: Long): Long? =
            userExits(packageName, exits).filter { it >= sinceMillis }.maxOrNull()

        /** Drops a stop recorded at [at] that did not happen, so it cannot take a user's exit. */
        @Synchronized
        fun forget(packageName: String, at: Long) {
            stops[packageName]?.remove(at)
        }

        @Synchronized fun clear() = stops.clear()
    }

    /** How far either side of a stop of ours an exit record is taken to be that stop. */
    private const val LOOPBACK_STOP_SLACK_MS = 3_000L

    /**
     * Hides one signal, remembering what each of its keys was first.
     *
     * The originals are written down before the first write and never overwritten, so hiding the same thing twice
     * cannot record the lie as the truth and leave restore with nothing to put back.
     */
    internal fun hide(signal: Signal): Boolean {
        if (signal == Signal.VPN) return HidingVpn.takeVpnDown()
        if (isHidden(signal)) return true

        // When the hiding started, which is what the exit records are compared against: an app
        // closed before this was hidden is not news.
        if (hiddenSince() == 0L) {
            ShizukuSettings.getPreferences().edit { putLong(PREF_HIDDEN_SINCE, System.currentTimeMillis()) }
        }

        val saved = originals(signal)
        signal.keys
            // A redacted read cannot say what the switch was, so it is not recorded at all:
            // restoring a redacted zero as if it were the truth is what would leave the toggle
            // off afterwards.
            .filter { key -> !isRedacted(key) && !saved.containsKey(key.id) }
            .forEach { key ->
                val current = readKey(key)
                // What the setting says now is only an original if it is not already the lie.
                if (trustworthy(key, current)) saved[key.id] = current
            }
        writeOriginals(signal, saved)

        val written =
            signal.keys.map { key ->
                val wrote = writeKey(key, key.hidden)
                if (!wrote) {
                    Diag.warn(TAG, "hiding ${signal.name} would not take: ${key.id}")
                } else if (isRedacted(key)) {
                    markHidden(key, true)
                }
                wrote
            }
        return written.all { it }
    }

    /**
     * Puts [signal] back the way it was found.
     *
     * A key that will not go back keeps its recorded value, so that a restore that did not take is offered again rather
     * than forgotten along with the value that would have put it back.
     */
    private fun restore(signal: Signal): Boolean {
        if (signal == Signal.VPN) return HidingVpn.bringVpnBack()

        val saved = originals(signal)
        val restored = signal.keys.map { restoreKey(it, saved) }
        writeOriginals(signal, saved)
        return restored.all { it }
    }

    /** Puts one key back, leaving its value in [saved] when it would not go. */
    private fun restoreKey(key: SettingKey, saved: MutableMap<String, String?>): Boolean {
        if (!saved.containsKey(key.id)) return bringRedactedBack(key)

        val value = saved.remove(key.id)
        val restored = writeBack(key, value)
        if (!restored) saved[key.id] = value
        return restored
    }

    /**
     * Brings a redacted key back into view. It is never recorded, so the marker is the only record that it was hidden;
     * the switch is put back rather than left off for good.
     */
    private fun bringRedactedBack(key: SettingKey): Boolean {
        if (!isRedacted(key) || key.id !in hiddenKeys()) return true

        val visible = key.visible
        val written = visible != null && writeKey(key, visible)
        if (written) markHidden(key, false) else Diag.warn(TAG, "bringing ${key.id} back would not take")
        return written
    }

    /** Writes the recorded [value] of [key] back, answering false only when a write would not take. */
    private fun writeBack(key: SettingKey, value: String?): Boolean {
        // A stored value for a redacted key cannot be what the switch was, so the value that
        // brings it back is used instead of replaying a redacted zero.
        if (isRedacted(key) && key.visible == null) return true
        if (!isRedacted(key) && !trustworthy(key, value)) {
            // Nothing is written: putting the lie back is not a restore, and the value the
            // setting really had was never recorded, so there is nothing to put back.
            Diag.warn(TAG, "not restoring ${key.id}: the remembered value is the hidden one")
            return true
        }

        val restoreTo = if (isRedacted(key)) key.visible else value
        val written = if (restoreTo == null) deleteKey(key) else writeKey(key, restoreTo)
        if (written) markHidden(key, false) else Diag.warn(TAG, "restoring ${key.id} would not take")
        return written
    }

    /** Puts everything back, which is what anything that stops hiding does. */
    fun restoreAll(): Boolean = Signal.entries.fold(true) { all, signal -> restore(signal) && all }

    /**
     * Puts a signal back only when this app recorded hiding it.
     *
     * Never writes a default visible value for an unrecorded off setting: that overwrote "Disable Developer options"
     * and any debugging switch the user turned off themselves.
     */
    private fun putBack(signal: Signal) {
        if (hasRecord(signal)) restore(signal)
    }

    /**
     * Whether a remembered value can be trusted as an original.
     *
     * A value equal to the hidden one is the lie itself rather than what the setting used to be: the only way to
     * remember it is to read the setting while it was already hidden, which is what a read that failed part way through
     * a hide used to look like. Writing that back is how a device ends up with a setting that is neither what it had
     * nor what was asked of it - measured, once, on the private DNS mode, which came back empty and had to be put right
     * by hand.
     */
    private fun trustworthy(key: SettingKey, value: String?): Boolean = value != key.hidden

    /** Whether this app holds a record (saved originals, VPN client, or redacted marker) for [signal]. */
    private fun hasRecord(signal: Signal): Boolean =
        when (signal) {
            Signal.VPN -> HidingVpn.rememberedVpnClient() != null
            else ->
                originals(signal).isNotEmpty() ||
                    run {
                        val hidden = hiddenKeys()
                        signal.keys.any { isRedacted(it) && it.id in hidden }
                    }
        }

    /** Whether a signal is hidden, or a record says it is being hidden right now. */
    fun isHeld(signal: Signal): Boolean = hasRecord(signal) || isHidden(signal)

    private fun originals(signal: Signal): MutableMap<String, String?> =
        ShizukuSettings.getPreferences()
            .getStringSet(originalsPref(signal), emptySet())
            .orEmpty()
            .associate { entry ->
                val split = entry.indexOf('=')
                // No `=` at all is a key that was not set, which is not the same as one that was
                // set to nothing.
                if (split < 0) entry to null else entry.substring(0, split) to entry.substring(split + 1)
            }
            .toMutableMap()

    private fun writeOriginals(signal: Signal, saved: Map<String, String?>) {
        val entries = saved.entries.map { (id, value) -> if (value == null) id else "$id=$value" }
        ShizukuSettings.getPreferences().edit { putStringSet(originalsPref(signal), entries.toSet()) }
    }

    private fun writeKey(key: SettingKey, value: String): Boolean =
        runCatching {
                val put =
                    when (key.namespace) {
                        "global" -> Settings.Global.putString(resolver, key.name, value)
                        "secure" -> Settings.Secure.putString(resolver, key.name, value)
                        else -> false
                    }
                when {
                    !put -> false
                    // Android 17 will not read a redacted debug switch back, so the accepted write is the
                    // only evidence there is; a read there answers 0 whatever was written.
                    isRedacted(key) -> true
                    // Read back, always: a write the provider accepted is not the same as a setting the
                    // platform is using, and the switches have to be able to say which happened.
                    else -> readKey(key) == value
                }
            }
            .getOrDefault(false)

    /**
     * Removes a key rather than setting it to nothing, which is the only way back to a key that was never there: an
     * empty string is a value somebody chose.
     */
    private fun deleteKey(key: SettingKey): Boolean =
        runCatching {
                val put =
                    when (key.namespace) {
                        "global" -> Settings.Global.putString(resolver, key.name, null)
                        "secure" -> Settings.Secure.putString(resolver, key.name, null)
                        else -> false
                    }
                when {
                    !put -> false
                    isRedacted(key) -> true
                    else -> readKey(key) == null
                }
            }
            .getOrDefault(false)
}
