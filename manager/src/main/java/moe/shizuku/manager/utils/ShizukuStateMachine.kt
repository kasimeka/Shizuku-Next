package moe.shizuku.manager.utils

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.manage.HidingGrants
import moe.shizuku.manager.manage.HidingLists
import moe.shizuku.manager.manage.LabsReapply
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.start.StartConfigPolicy
import moe.shizuku.manager.start.applyAdbWithoutDeveloperOptions
import moe.shizuku.manager.start.grantLocalHotspotPermissionIfNeeded
import moe.shizuku.manager.start.grantWriteSecureSettingsIfNeeded
import moe.shizuku.manager.start.writeGlobalSetting
import rikka.shizuku.Delivery
import rikka.shizuku.Shizuku

private val appContext = ShizukuApplication.appContext
private val afterStartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

object ShizukuStateMachine {

    enum class State {
        STARTING,
        RUNNING,
        STOPPING,
        STOPPED,
        CRASHED,
    }

    /**
     * How long a poll leaves STARTING alone. The same minute `Starter.waitForBinder` waits for the binder, so a start
     * that is still being waited on is not contradicted by the poll that asks whether it has finished.
     */
    const val STARTING_GRACE_MS = 60_000L

    private var state = AtomicReference<State>(State.STOPPED)

    /** When the state last became STARTING, on the elapsed-realtime clock. */
    @Volatile private var startingSince = 0L
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()

    init {
        Shizuku.addBinderReceivedListener({ set(State.RUNNING) }, Delivery.IncludeCurrent)
        Shizuku.addBinderDeadListener({ setDead() })
    }

    fun get(): State = state.get()

    /**
     * The same one-time handing over, for the two grants the hiding lists need.
     *
     * Only while a list is actually in use, which is where this deliberately differs from the permission granted beside
     * it: that one is needed by the start flow itself, while these two are only ever read by the hiding watch - and
     * usage access is a real special-access grant, not one of the harmless ones. Somebody who has never made a hiding
     * list should not be handing it out.
     *
     * Granted on the server being seen running, because hiding's two have no better trigger: this is the moment the
     * shell becomes available, and without a shell there is nothing to ask with.
     */
    private fun grantHidingAccessIfListsAreInUse() {
        if (!HidingLists.hasAnyApp()) return
        HidingGrants.ensureQuietly()
    }

    private fun transition(transform: (State) -> State) {
        val oldState = state.getAndUpdate(transform)
        val newState = transform(oldState)
        if (oldState != newState) {
            // Every transition, into the log the phone can read: "why did Shizuku stop" is
            // usually answered by the sequence of these rather than by any one line.
            val stamp = if (newState == State.STARTING || newState == State.RUNNING) BootTimeline.suffix() else ""
            Diag.info("ShizukuStateMachine", "${oldState.name} -> ${newState.name}$stamp")
            // After the line, so the RUNNING that ends the first start is itself stamped.
            if (newState == State.RUNNING) BootTimeline.markRunning()
            if (newState == State.STARTING) startingSince = SystemClock.elapsedRealtime()
            // A confirmed running server lifts manual-stop suppression, so a
            // later crash is auto-restarted by the watchdog.
            if (newState == State.RUNNING) {
                ShizukuSettings.setManuallyStopped(false)
                // A server that is up is one the watchdog may keep up: the boot gate is over
                // until the next reboot.
                ShizukuSettings.setServerRanSinceBoot(true)
                // The server is up, so it can hand us the ADB-only permission the wireless
                // flow needs the user shouldn't have to reach for a computer for it.
                grantWriteSecureSettingsIfNeeded()
                // And the one the no-network start's hotspot needs, which Android 17 leaves
                // ungranted on a fresh install because its own ask is for a different
                // permission there - see [localHotspotPermission].
                grantLocalHotspotPermissionIfNeeded()
                grantHidingAccessIfListsAreInUse()
                // And whatever the platform has lost: a block is its state and goes with the
                // framework - a full reboot or a soft one - while the list of what was blocked is
                // this app's. This is the first moment there is a server to run the commands
                // with, and the platform is asked what is still in place rather than a reboot
                // being guessed at.
                LabsReapply.putBack()
                // A start this app queued and is still waiting to make is answered by the server
                // being up, whoever started it: the queued work goes, and with it the "Waiting for
                // Wi-Fi" notification it left behind over a service that is already running. Left
                // there, that work would have come due when a network appeared and started a
                // second server on top of the one that is here now.
                runCatching { ShizukuReceiverStarter.onServerRunning(appContext) }
                    .onFailure { Diag.warn("ShizukuStateMachine", "Could not drop the queued start", it) }
                // Only a start that actually went through STARTING: a server that was already
                // up when this process started is not a start, and applying the after-start
                // toggles then would keep undoing the user's changes.
                if (oldState == State.STARTING) {
                    disableDebuggingTogglesAfterStartIfAsked()
                }
            }
            // A deliberate stop (STOPPING -> STOPPED) is where the debugging toggles get
            // switched off, if the settings ask for it.
            if (oldState == State.STOPPING && newState == State.STOPPED) {
                disableDebuggingTogglesIfAsked()
            }

            // The recorded transport is not cleared when the server stops: it describes how the
            // server was launched, and a transient STOPPED while a start is still coming up would
            // otherwise leave a running server reported as "Unknown".
            //
            // The broadcast goes out first, and the listeners are each guarded: this is the one
            // piece of news that leaves the app (issue #80), and neither a listener's own failure
            // nor its ordering gets to cancel it.
            when (newState) {
                State.RUNNING,
                State.STOPPED,
                State.CRASHED -> sendShizukuChangedBroadcast(newState)
                else -> Unit
            }
            listeners.forEach { listener ->
                runCatching { listener(newState) }
                    .onFailure { Diag.warn("ShizukuStateMachine", "A state listener failed", it) }
            }
        }
    }

    // Broadcast so automation apps (e.g. MacroDroid/Tasker) can react to
    // Shizuku starting or stopping.
    private fun sendShizukuChangedBroadcast(newState: State) {
        val status = if (newState == State.RUNNING) 1 else 0
        val intent =
            Intent("${appContext.packageName}.SHIZUKU_CHANGED").apply {
                putExtra("status", status)
                addFlags(
                    Intent.FLAG_INCLUDE_STOPPED_PACKAGES or
                        // Sent urgently rather than as bookkeeping to catch up on: this is a status
                        // change somebody's automation is waiting on.
                        Intent.FLAG_RECEIVER_FOREGROUND
                )
            }
        // Written down either way round: whether it went, and what it said. A send that fails is
        // the one thing an automation author needs to know about, and without this line it looks
        // exactly like nobody having registered for it.
        runCatching { appContext.sendBroadcast(intent) }
            .onSuccess { Diag.info("ShizukuStateMachine", "status broadcast sent: $status") }
            .onFailure { Diag.warn("ShizukuStateMachine", "Could not send the status broadcast", it) }
    }

    fun set(newState: State) = transition { newState }

    fun setDead() = transition {
        when (it) {
            State.RUNNING -> State.CRASHED
            State.STOPPING -> State.STOPPED
            else -> it
        }
    }

    /**
     * Turns the debugging toggles off after a deliberate stop, when the user asked for that in settings.
     *
     * Called from the transition rather than from [setDead] because the binder dying can be noticed by [update] first,
     * which reaches STOPPED from STOPPING just the same.
     */
    private fun disableDebuggingTogglesIfAsked() {
        try {
            val granted = appContext.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
            if (!granted) return

            if (ShizukuSettings.getAutoDisableUsbDebugging()) {
                Settings.Global.putInt(appContext.contentResolver, Settings.Global.ADB_ENABLED, 0)
            }
            // Wireless debugging is kept on by default that is what lets Shizuku restart
            // with no Wi-Fi so turning it off with Shizuku is opt-in. The opt-in is
            // ignored while starts go without a network, which keep it on that way:
            // stopping Shizuku would otherwise undo the state the whole trick exists to
            // hold, and the next start would have to win it all over again.
            if (ShizukuSettings.getAutoDisableWirelessDebugging() && !ShizukuSettings.startsOverLoopback()) {
                Settings.Global.putInt(appContext.contentResolver, "adb_wifi_enabled", 0)
            }
        } catch (e: SecurityException) {
            Log.w("ShizukuStateMachine", "Failed to disable the debugging toggles", e)
        }
    }

    /**
     * The opt-in half of the debugging rows: switch the settings off again after a real start.
     *
     * The writes run off the main thread because the ones the app may not make directly fall back to the server, which
     * blocks on its answer.
     */
    private fun disableDebuggingTogglesAfterStartIfAsked() {
        val norm =
            StartConfigPolicy.normalize(
                StartConfigPolicy.Config(
                    method = StartConfigPolicy.TransportMethod.fromInt(ShizukuSettings.getStartMethod()),
                    tcpMode = ShizukuSettings.getTcpMode(),
                    autoDisableUsb = ShizukuSettings.getAutoDisableUsbDebugging(),
                    autoDisableUsbAfterStart = ShizukuSettings.getAutoDisableUsbDebuggingAfterStart(),
                    autoDisableWireless = ShizukuSettings.getAutoDisableWirelessDebugging(),
                    autoDisableWirelessAfterStart = ShizukuSettings.getAutoDisableWirelessDebuggingAfterStart(),
                )
            )
        val usb = norm.autoDisableUsb && norm.autoDisableUsbAfterStart
        val wireless = norm.autoDisableWireless && norm.autoDisableWirelessAfterStart
        val developer =
            ShizukuSettings.getAdbWithoutDeveloperOptions() && ShizukuSettings.getAdbWithoutDeveloperOptionsAfterStart()
        if (!usb && !wireless && !developer) return

        afterStartScope.launch { disableDebuggingToggles(usb = usb, wireless = wireless, developer = developer) }
    }

    // The writes fall back to the server, whose binder calls rethrow anything, and an escape here would take the
    // process
    // down: the scope has no handler.
    @Suppress("TooGenericExceptionCaught")
    private fun disableDebuggingToggles(usb: Boolean, wireless: Boolean, developer: Boolean) {
        try {
            // Developer options first: turning them off keeps the active ADB transport(s)
            // on, and the two below may then turn off any non-essential toggle.
            if (developer && !applyAdbWithoutDeveloperOptions(appContext)) {
                Diag.warn("ShizukuStateMachine", "Could not hide Developer options after the start")
            }
            if (usb && !appContext.writeGlobalSetting(Settings.Global.ADB_ENABLED, 0)) {
                Diag.warn("ShizukuStateMachine", "Could not disable USB debugging after the start")
            }
            if (wireless && !appContext.writeGlobalSetting("adb_wifi_enabled", 0)) {
                Diag.warn("ShizukuStateMachine", "Could not disable wireless debugging after the start")
            }
        } catch (e: Exception) {
            Log.w("ShizukuStateMachine", "Failed to disable the debugging toggles after the start", e)
        }
    }

    /**
     * How long the state has been STARTING, or null when it is something else.
     *
     * What lets a caller tell a start that is under way from one that was abandoned, which the state alone cannot: see
     * [STARTING_GRACE_MS].
     */
    fun startingAgeMs(): Long? =
        if (state.get() == State.STARTING) SystemClock.elapsedRealtime() - startingSince else null

    /**
     * Brings the state in line with the binder.
     *
     * A failed ping does not end a start that is still inside [STARTING_GRACE_MS]: the server is expected to be
     * unreachable then, and calling it STOPPED would announce a stop that has not happened. A start that really failed
     * says so itself, through [markStartFailed].
     */
    fun update(): State {
        val alive = Shizuku.pingBinder()
        val state = resolvePolledState(get(), alive, startingAgeMs(), STARTING_GRACE_MS)
        if (state != get()) set(state)
        // Also covers a server that was already running when this process started, or a
        // permission that was revoked behind our back: there is no transition to hook then.
        if (state == State.RUNNING) {
            grantWriteSecureSettingsIfNeeded()
            grantLocalHotspotPermissionIfNeeded()
            grantHidingAccessIfListsAreInUse()
        }
        return state
    }

    /**
     * A start that failed for real: STOPPED, unless the server turns out to be up after all.
     *
     * [update] does not turn a failed ping during STARTING into STOPPED, so the places that know a start is over say so
     * here instead. Not for a cancelled start, which usually means another start took over the work.
     */
    fun markStartFailed(): State {
        val resolved = if (Shizuku.pingBinder()) State.RUNNING else State.STOPPED
        set(resolved)
        return resolved
    }

    fun isRunning(): Boolean {
        return get() == State.RUNNING
    }

    fun addListener(listener: (State) -> Unit) {
        listeners.add(listener)
        listener(state.get())
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun asFlow(): Flow<State> = callbackFlow {
        val listener: (State) -> Unit = { trySend(it).isSuccess }
        addListener(listener)
        awaitClose { removeListener(listener) }
    }
}
