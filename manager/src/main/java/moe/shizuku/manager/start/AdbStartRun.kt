package moe.shizuku.manager.start

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbPairingRequiredException
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.adb.StartProgress
import moe.shizuku.manager.adb.WirelessPortHunt
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter.WorkerState
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.settings.BugReportDialogActivity
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.createChannelCompat
import rikka.shizuku.Shizuku

/**
 * One attempt to start the server over ADB, whoever is running it.
 *
 * This is what the start worker used to be: finding the port, opening the classic one in TCP mode, connecting, sending
 * the starter and waiting for the binder. It lives here, independent of WorkManager, because the same attempt has to
 * run in two places: in the worker, once the user has unlocked and WorkManager's database can be read, and in a
 * foreground service before that. What differs between them is small and is the [Host]: how a notification is shown,
 * how the attempt gets to the foreground, and what a cancellation means. Retrying with a backoff is not here
 * either - [execute] makes one attempt and says how it ended.
 *
 * The count of attempts in flight is here too, because it is a fact about attempts and not about the worker: a start is
 * under way whichever host runs it.
 */
class AdbStartRun(
    context: Context,
    private val host: Host,
    /**
     * Whether this attempt began before the first unlock, in the foreground service.
     *
     * What changes is how it fails. Before the unlock a failure is likely to be about the lock - a hotspot the platform
     * will not give an app the user has not unlocked, a key it cannot read yet - and none of it is the user's to act
     * on; it also leaves the way open for the start the unlock makes anyway. So the attempt gives up at the first
     * refusal rather than spending minutes on it, says why in the log and nowhere else, and does not retry: see
     * [execute].
     */
    private val lockedStart: Boolean = false,
) {

    /** What the host provides; the rest of the attempt does not care which host it is. */
    interface Host {
        /** Shows the state of the attempt, for the notification. */
        fun notify(state: WorkerState)

        /**
         * Brings the attempt to the foreground and returns once it is there. The hotspot request is gated on it. A host
         * that is already in the foreground has nothing to do.
         */
        suspend fun promoteToForeground()

        /** The same without waiting, for the attempt that is about to sit on a lock screen. */
        fun promoteToForegroundAsync()

        /** What to show when the attempt is cancelled, for this host's reasons for cancelling. */
        fun stoppedState(): WorkerState

        /** Throws if the attempt was cancelled. */
        suspend fun checkCancelled() {
            currentCoroutineContext().ensureActive()
        }
    }

    /** How an attempt ended. The worker turns it into WorkManager's result. */
    enum class Outcome {
        /** Started, or nothing to do. */
        SUCCESS,

        /** Failed in a way another attempt may get past. */
        RETRY,

        /** Failed in a way another attempt will not get past. */
        FAILURE,
    }

    private val applicationContext: Context = context.applicationContext

    /** The method this start was asked for, so notifications retry the same way. */
    private var requestedMethod = ShizukuSettings.StartMethod.WIRELESS

    private fun notify(state: WorkerState) = host.notify(state)

    /**
     * Makes the attempt for [method] and says how it ended.
     *
     * [reserved] means the caller already counted this attempt as in flight (see [reserveAttempt]), so that a request
     * arriving between its decision to start and this call joins the attempt instead of starting another. The count is
     * released here either way.
     */
    suspend fun execute(method: Int, reserved: Boolean = false): Outcome {
        requestedMethod = method

        // Set before the first thing this attempt does and cleared in the `finally`, so the whole
        // attempt counts as one. See [inFlight] for who reads it and why.
        if (!reserved) reserveAttempt()

        try {
            // A hiding list is holding a debugging toggle off for an app the user has open. Every
            // path below that needs one writes it back on if it finds it off, so an attempt now is
            // not a start that fails - it is a start that undoes the hide and then fails. Deferred
            // instead: the watch asks for a start itself once nothing is hidden.
            if (HidingWatchService.holding()) {
                Diag.info(
                    AppConstants.TAG,
                    "Start deferred: hiding is holding the debugging toggle off",
                )
                return Outcome.SUCCESS
            }

            return startServer()
        } finally {
            releaseReservation()
            // A local-only hotspot is only ever brought up to give discovery an
            // interface, so it goes away with the attempt that needed it: leaving it up
            // would be tethering nobody asked for.
            WirelessDebuggingRequest.releaseHotspot()
            // And the Wi-Fi it may have taken down with it, on a device whose radio cannot do both.
            WirelessDebuggingRequest.restoreClientWifi(applicationContext)
        }
    }

    /** Which transport the method promised, read once at the start of the attempt. */
    private class MethodFacts(method: Int) {
        val overLoopback = method == ShizukuSettings.StartMethod.LOOPBACK

        // A method is a promise about which transport carries the start, so no method hands over
        // to another one: a USB start that cannot use the TCP port says what it needs and stops.
        // Starting without a network is its own method, chosen on purpose.
        val usb = method == ShizukuSettings.StartMethod.USB
        val requestingWireless = !usb && overLoopback
    }

    @Suppress("TooGenericExceptionCaught") // Every failure is reported to the user and answered by the host.
    private suspend fun startServer(): Outcome {
        // The search for a wireless port, once there is one; see where it is made. Held here so
        // that every way out of the attempt ends it.
        var hunt: WirelessPortHunt? = null
        return try {
            attempt { hunt = it }
        } catch (e: CancellationException) {
            notify(host.stoppedState())
            throw e
        } catch (e: Exception) {
            failed(e)
        } finally {
            hunt?.close()
        }
    }

    private suspend fun attempt(onHunt: (WirelessPortHunt) -> Unit): Outcome {
        notify(WorkerState.RUNNING)
        val method = MethodFacts(requestedMethod)
        prepareDebuggingToggles(method)
        val tcpPort = tcpPortFor(method)

        // A USB start is USB only: the TCP port, where the connection authenticates itself and
        // Android asks to allow USB debugging. It never falls back to wireless discovery, which
        // would make a "USB" start depend on Wi-Fi and pairing.
        if (method.usb && tcpPort <= 0) return usbWithoutPort()
        // From here the USB method always has a TCP port to use.

        // The search for a wireless port, kept for the whole attempt rather than for the first
        // answer: for Loopback it is also the requesting that keeps wireless debugging alive, and
        // that has to last until the connection is made (or, in TCP mode, until the TCP port is
        // open). Nothing in it runs until a port is asked for. Closed below once the connection is
        // made, and by [startServer] for every other way out.
        val hunt =
            WirelessPortHunt(
                    applicationContext,
                    requesting = method.requestingWireless,
                    promoteForHotspot = { promoteForHotspot() },
                    onForcing = { notify(WorkerState.REQUESTING_WIRELESS) },
                    onWaitingForUnlock = { waitForUnlockInForeground() },
                    failFastOnHotspot = lockedStart,
                )
                .also(onHunt)

        val choice = choosePort(method, tcpPort, hunt)
        if (method.overLoopback) keepKeyIfTcpPortFallback()

        val wanted = ShizukuSettings.getTcpPort()
        val target =
            if (needsTcpModePort(method.usb, choice.port, wanted)) openTcpModePort(choice, wanted, hunt) else choice
        // The TCP port is open and in use: nothing is left to ask wireless debugging for.
        // Not before - the `tcpip` request above is what the asking had to last until.
        if (target.port == wanted) hunt.close()

        notify(WorkerState.CONNECTING)
        // A start that was replaced while it looked for the port stops here. Cancelling the work
        // does not interrupt the blocking calls below, so without this it would go on to send its
        // own starter, and two starters would run at once.
        host.checkCancelled()
        val startedPort = connectAndStart(hunt, target, method.usb, tcpPort, wanted)
        // Connected, and the starter sent: nothing is left to find a port for.
        hunt.close()
        Starter.waitForBinder()
        // After the binder, not before: asked for sooner, the server is not there yet and the
        // line always reads zero.
        AdbStarter.logStartedPids(ShizukuSettings.getLastAdbPort())

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ShizukuReceiverStarter.NOTIFICATION_ID)
        StartStatusReporter.succeeded()
        reconcilePortLater()
        checkServerStayed(startedPort, method.usb)
        return Outcome.SUCCESS
    }

    /**
     * Which debugging toggle is used is the entire difference between the two ADB start methods, so each one only ever
     * touches its own: USB debugging for USB, never wireless debugging; wireless debugging for the wireless methods,
     * never USB debugging, whose forcing on kills Shizuku on some devices when the USB mode is File Transfer and the
     * screen goes off.
     *
     * All of the writes go through helpers that swallow a permission denial: on a fresh install (or after a re-signed
     * update) the app has no WRITE_SECURE_SETTINGS yet, and a start that can't nudge adbd should still try to connect.
     */
    private suspend fun prepareDebuggingToggles(method: MethodFacts) {
        // Read through the one helper rather than the setting's name again here: the port's own
        // close asks the same question, and two spellings of it would eventually disagree.
        val wirelessAlreadyEnabled = EnvironmentUtils.isWirelessDebuggingEnabled()
        when {
            method.usb -> {
                // Written whether or not it reads as on. On Android 17 (SDK 37) that read is
                // redacted to 0 for third-party apps, so [EnvironmentUtils.isAdbEnabled] answers
                // "on" for a phone that has it off, and skipping the write on that answer would
                // leave a USB start with nothing to connect to. Setting it to 1 when it already is
                // 1 changes nothing.
                applicationContext.writeGlobalSetting(Settings.Global.ADB_ENABLED, 1)
                // Don't let the authorized connection expire while we connect.
                applicationContext.writeGlobalLongSetting(ADB_ALLOWED_CONNECTION_TIME, 0L)
            }
            method.overLoopback -> prepareLoopback(wirelessAlreadyEnabled)
            // Skipped for Loopback, where the framework is reverting the setting every tenth of a
            // second anyway: there is no need to force a change, and writing 0 would only help it
            // stop the daemon.
            wirelessAlreadyEnabled && !method.requestingWireless -> bounceWirelessDebugging()
            // Wireless is off and the start is over it: the search writes adb_wifi_enabled=1.
            else -> Unit
        }
    }

    private suspend fun prepareLoopback(wirelessAlreadyEnabled: Boolean) {
        // With Wi-Fi connected the setting can read 1 while nothing serves: AdbService holds it from earlier
        // asking with no Wi-Fi, and AdbDebuggingManager, which refused then, is never asked again. The 0->1
        // bounce makes it check Wi-Fi now and start the wireless server; without it the start waits out a
        // search for a port nothing advertises.
        if (wirelessAlreadyEnabled && EnvironmentUtils.isWifiConnected()) bounceWirelessDebugging()
        // Android 17 refuses to run adbd's wireless server without a wireless network, so on that
        // platform the TCP port is this method's only transport rather than the faster one: TCP
        // mode is switched on with it, which is the setting that keeps that port open for the
        // restarts the method exists for.
        //
        // The same holds on a device whose start without Wi-Fi rests on the TCP port (see
        // [AdbPortPersistence.needsTcpPortFallback]): a head unit whose one radio drops Wi-Fi for a
        // hotspot, or whose SELinux is not enforced. The port kept across reboots there (see
        // [AdbPortPersistence.reconcile]) needs TCP mode to stay open. Selecting Start without Wi-Fi
        // switches it on; turning it back off afterwards is the user's override and is left alone.
        val displaces = ClientWifi.hotspotDisplacesClient(applicationContext)
        val selinuxNotEnforced = AdbPortPersistence.selinuxNotEnforced()
        val tcpPortFallbackDevice = tcpPortFallback(displaces, selinuxNotEnforced)
        // One line that says why the boot start goes the way it does, for the next log.
        Diag.info(
            AppConstants.TAG,
            "Start without Wi-Fi: hotspot displaces Wi-Fi = ${displaces ?: "unknown"}, " +
                "SELinux enforced = ${!selinuxNotEnforced}, " +
                "TCP port fallback = $tcpPortFallbackDevice, " +
                "TCP port property = ${EnvironmentUtils.getAdbTcpPort().takeIf { it > 0 } ?: "unset"}",
        )
        // There the start rests on the key adbd already trusts, over the TCP port, at every cold
        // boot - and a key that has not connected for a week is dropped by default, which for a
        // car left parked is the start without a network gone until somebody pairs again over
        // Wi-Fi. The USB method keeps the key the same way.
        if (tcpPortFallbackDevice) applicationContext.writeGlobalLongSetting(ADB_ALLOWED_CONNECTION_TIME, 0L)
    }

    /** The TCP port this start has to work with, opened or closed as the method and TCP mode say. */
    private suspend fun tcpPortFor(method: MethodFacts): Int {
        val tcpPort = EnvironmentUtils.getAdbTcpPort()
        // "TCP mode off" means don't keep a port open for wireless restarts, but a USB start exists
        // to use that port, so it opens and keeps it instead of closing the very thing it needs.
        if (tcpPort > 0 && !ShizukuSettings.getTcpMode() && !method.usb) {
            // Unattended, so the answer goes to the log: a port that could not be closed is the
            // kind of thing only this would ever show.
            Diag.info(AppConstants.TAG, "closing the port: ${AdbStarter.stopTcp(tcpPort)}")
        }
        if (!method.usb || tcpPort > 0) return tcpPort

        // A reboot clears the TCP port (it isn't persistent) and the port can only be created by a
        // `tcpip` request over a live connection. Borrow the wireless connection to reopen it, then
        // carry on over the TCP port so a USB start repairs itself instead of needing a computer
        // after every reboot.
        notify(WorkerState.CONNECTING)
        return if (AdbStarter.openTcpPort(applicationContext, ShizukuSettings.getTcpPort())) {
            EnvironmentUtils.getAdbTcpPort()
        } else {
            tcpPort
        }
    }

    private fun usbWithoutPort(): Outcome {
        StartStatusReporter.failed(
            applicationContext.usbStartNoPortMessage(),
            // The card can open the port for the user.
            StartFailureKind.PORT,
        )
        notify(WorkerState.AWAITING_RETRY)
        return Outcome.FAILURE
    }

    /**
     * The port to start over and where it came from.
     *
     * A wireless start goes over the wireless (TLS) port, which discovery has to find - unless TCP mode is keeping the
     * TCP port open, in which case that is the port to use and hunting for a wireless one is asking for the network
     * this start does not need. See [StartTransport.tcpPortInUse] for why Android 17 makes the port the only answer
     * there is.
     *
     * "Kept open" is a question about the phone, not about the setting: the port number is a property that outlives
     * adbd, so the toggles turned off on a stop leave it behind and the start has to look at whether anything is behind
     * it. Discovered instead, the search writes wireless debugging on, and adbd with it, which is how a start brings
     * back a toggle an earlier stop switched off (issue #71).
     *
     * A candidate that answered is used as it is, except for the USB method: that one is the TCP port by promise, and a
     * remembered wireless port is not it. Where nothing answered, the search takes over.
     */
    private suspend fun choosePort(
        method: MethodFacts,
        tcpPort: Int,
        hunt: WirelessPortHunt,
    ): StartTransport.PortCandidate {
        val live = liveCandidate(tcpPort)
        val tcpPortListening = tcpPort > 0 && live?.port == tcpPort
        if (tcpPort > 0 && !tcpPortListening && !method.usb) {
            Diag.info(AppConstants.TAG, "Port $tcpPort is not listening behind the setting; looking for a wireless one")
        }
        val useTcpPort =
            StartTransport.tcpPortInUse(
                usbMethod = method.usb,
                tlsSupported = EnvironmentUtils.isTlsSupported(),
                tcpPort = tcpPort,
                tcpMode = ShizukuSettings.getTcpMode(),
                portListening = tcpPortListening,
            )
        return when {
            method.usb -> StartTransport.PortCandidate(tcpPort, StartTransport.PortSource.TCP_PORT_PROPERTY)
            live != null -> live
            useTcpPort -> StartTransport.PortCandidate(tcpPort, StartTransport.PortSource.TCP_PORT_PROPERTY)
            else -> discover(method, tcpPort, hunt)
        }
    }

    /**
     * The first port worth asking before the search that answers: the one the platform names, the one the last start
     * reached adbd on, and the one this app would open. A wireless port is random per boot, so the remembered one is
     * what makes a wireless restart connect instead of spending fifteen seconds (or the no-network method's two
     * minutes) finding a port that was there all along (issue #84).
     */
    private suspend fun liveCandidate(tcpPort: Int): StartTransport.PortCandidate? {
        WirelessPortLog.reset()
        val tlsProperty = EnvironmentUtils.getAdbTlsPort()
        logTlsPropertyOnce(tlsProperty)

        val candidates =
            StartTransport.candidatePorts(
                configured = tcpPort,
                tlsProperty = tlsProperty,
                remembered = rememberedPort(),
                appTcpPort = ShizukuSettings.getTcpPort(),
            )
        val live = candidates.firstOrNull { candidate ->
            AdbStarter.isPortListening(candidate.port).also { listening ->
                if (!listening) WirelessPortLog.rejected(candidate.port, candidate.source, "nothing answers on it")
            }
        }
        // Said every time, not only when one answers: "the search ran because nothing was
        // listening" and "the search ran because this was never asked" look identical in a log
        // without it, and the watchdog's direct restart path never reaches this at all.
        Diag.info(
            AppConstants.TAG,
            "Ports tried before the search: " +
                candidates.joinToString(", ") { "${it.port} (${it.source.label})" }.ifEmpty { "none" } +
                if (live != null) "; ${live.port} answered" else "; none answered",
        )
        live?.let { WirelessPortLog.resolved(it.port, it.source) }
        return live
    }

    /**
     * The port the last start reached adbd on, if it can still be that port. A wireless one is drawn at random at every
     * boot, so one recorded in an earlier boot is not tried at all.
     */
    private fun rememberedPort(): Int? {
        val lastPort = ShizukuSettings.getLastAdbPort()
        val verdict =
            StartTransport.rememberedPortVerdict(
                lastPort = lastPort,
                lastWasClassic = ShizukuSettings.getLastAdbTransport() == ShizukuSettings.ADB_TRANSPORT_TCP,
                lastBoot = ShizukuSettings.getLastAdbPortBoot(),
                currentBoot = EnvironmentUtils.getBootCount(),
                appTcpPort = ShizukuSettings.getTcpPort(),
            )
        when (verdict) {
            StartTransport.RememberedPort.OTHER_BOOT ->
                WirelessPortLog.rejected(
                    lastPort,
                    StartTransport.PortSource.REMEMBERED,
                    "a wireless port from an earlier boot (boot " +
                        "${ShizukuSettings.getLastAdbPortBoot()}, this is ${EnvironmentUtils.getBootCount()})",
                )
            StartTransport.RememberedPort.UNKNOWN_BOOT ->
                WirelessPortLog.rejected(
                    lastPort,
                    StartTransport.PortSource.REMEMBERED,
                    "a wireless port with no boot recorded for it",
                )
            else -> Unit
        }
        return lastPort.takeIf { verdict == StartTransport.RememberedPort.USABLE }
    }

    /**
     * The port discovery finds. Loopback requests for minutes, so the attempt has to live for minutes: a short deadline
     * would close it moments after the hotspot had come up, which at boot is most of the time gone on bringing the
     * interface up in the first place. The clock starts when discovery does.
     */
    private suspend fun discover(
        method: MethodFacts,
        tcpPort: Int,
        hunt: WirelessPortHunt,
    ): StartTransport.PortCandidate {
        val deadline =
            when {
                lockedStart -> LOCKED_DISCOVERY_TIMEOUT_MS
                method.requestingWireless -> LOOPBACK_DISCOVERY_TIMEOUT_MS
                else -> DISCOVERY_TIMEOUT_MS
            }
        return try {
            firstAnswering(hunt, deadline, probedPort = tcpPort.takeIf { method.overLoopback && it > 0 })
                ?: throw TimeoutException("Timed out during mDNS port discovery")
        } catch (e: TimeoutException) {
            tcpPortAfterNoDiscovery(tcpPort, e)
        }
    }

    /**
     * Nothing advertised a wireless port. TCP mode keeps the TCP port open so that a start can happen without a network
     * at all, and refusing it here would throw the mode away exactly when it is needed: a reboot with no Wi-Fi to
     * associate with.
     */
    private fun tcpPortAfterNoDiscovery(tcpPort: Int, timeout: TimeoutException): StartTransport.PortCandidate {
        val fallback = StartTransport.tcpPortFallback(tcpPort) ?: throw timeout
        Diag.info(AppConstants.TAG, "Wireless discovery found nothing; starting over the TCP port $fallback")
        return StartTransport.PortCandidate(fallback, StartTransport.PortSource.TCP_PORT_PROPERTY)
    }

    /**
     * Discovery can be where the hotspot is first seen to take Wi-Fi down, changing the fallback answer after the
     * decision made before it: asked again so a start that has learned the device needs the TCP port keeps its key. TCP
     * mode is not switched on here: it was switched on when Start without Wi-Fi was selected, and turning it back off
     * is the user's override.
     */
    private fun keepKeyIfTcpPortFallback() {
        val fallbackNow =
            tcpPortFallback(
                ClientWifi.hotspotDisplacesClient(applicationContext),
                AdbPortPersistence.selinuxNotEnforced(),
            )
        // The same key timeout the earlier fallback decision keeps.
        if (fallbackNow) applicationContext.writeGlobalLongSetting(ADB_ALLOWED_CONNECTION_TIME, 0L)
    }

    /**
     * Whether TCP mode needs its port opened before the start. TCP mode promises a TCP port, and only a USB start opens
     * one otherwise: after a reboot with no Wi-Fi a wireless start would have none for the unattended restarts the mode
     * exists for. Asked of the port itself, not of `service.adb.tcp.port`, which outlives adbd (issue #71). When the
     * start is already going over the TCP port there is nothing to open.
     */
    private suspend fun needsTcpModePort(usbMethod: Boolean, port: Int, wanted: Int): Boolean =
        !usbMethod && ShizukuSettings.getTcpMode() && port != wanted && !AdbStarter.isPortListening(wanted)

    /**
     * Opens TCP mode's port over the wireless connection, which still needs the no-network start's hotspot, so it is
     * best effort either way, and answers the port to start over.
     *
     * Before the start, not after it: the `tcpip` request restarts adbd, and the server is a process adbd spawned, so a
     * server started first would go down with it.
     */
    private suspend fun openTcpModePort(
        choice: StartTransport.PortCandidate,
        wanted: Int,
        hunt: WirelessPortHunt,
    ): StartTransport.PortCandidate {
        // The restart can take down a server left from the previous run. That must read as part of
        // this start rather than as a crash: STARTING makes the transition on the binder dying a
        // no-op (see [ShizukuStateMachine.setDead]), where from RUNNING it is CRASHED, which shows
        // the crash notification and asks the watchdog for a restart.
        ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
        val opened = tryOpenTcpPort(wanted, choice.port, hunt)
        logTcpPortReadBack(wanted)
        return if (opened) afterTcpPortOpened(choice, wanted) else choice
    }

    @Suppress("TooGenericExceptionCaught") // A port that cannot be opened leaves the start on the port it has.
    private suspend fun tryOpenTcpPort(wanted: Int, wirelessPort: Int, hunt: WirelessPortHunt): Boolean =
        try {
            AdbStarter.openTcpPort(applicationContext, wanted, knownWirelessPort = wirelessPort, hunt = hunt)
        } catch (e: AdbPairingRequiredException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.warn(AppConstants.TAG, "TCP mode: could not open the TCP port", e)
            false
        }

    /**
     * What the port says, rather than what opening it returned: the call waits for the port to be listening and gives
     * up if it is not listening yet, and adbd can be a moment longer than it waits.
     */
    private suspend fun logTcpPortReadBack(wanted: Int) {
        var readBack = EnvironmentUtils.getAdbTcpPort()
        var waited = 0L
        while (readBack != wanted && waited < TCP_PORT_READBACK_TIMEOUT_MS) {
            delay(TCP_PORT_READBACK_INTERVAL_MS)
            waited += TCP_PORT_READBACK_INTERVAL_MS
            readBack = EnvironmentUtils.getAdbTcpPort()
        }
        Diag.info(
            AppConstants.TAG,
            if (readBack == wanted) {
                "TCP mode: the TCP port $wanted is listening"
            } else {
                "TCP mode: adbd was asked for port $wanted and reads " + if (readBack <= 0) "nothing" else "$readBack"
            },
        )
    }

    /**
     * adbd restarted, so the wireless port is not known to be alive any more. Keep it when it is, and otherwise take
     * the classic one; when neither answers, the port stays and the start reports the failure as it always has.
     */
    private suspend fun afterTcpPortOpened(
        choice: StartTransport.PortCandidate,
        wanted: Int,
    ): StartTransport.PortCandidate {
        val chosen = AdbStarter.firstListening(listOf(choice.port, wanted))
        Diag.info(
            AppConstants.TAG,
            "TCP mode: starting over port ${chosen ?: choice.port}" +
                if (chosen == null) " (neither ${choice.port} nor $wanted answers)" else "",
        )
        return when (chosen) {
            null -> choice
            wanted -> StartTransport.PortCandidate(wanted, StartTransport.PortSource.APP_SETTING)
            else -> StartTransport.PortCandidate(chosen, choice.source)
        }
    }

    /**
     * The port that lets the next cold boot start without any network, on a device where a hotspot cannot (see
     * [AdbPortPersistence.reconcile]). Once the server has settled: the write goes through it, and a server that went
     * away again has [checkServerStayed] to deal with first. Does nothing, and sends no command, on any other device.
     */
    private fun reconcilePortLater() {
        settleScope.launch {
            delay(START_SETTLE_MS + SETTLE_RECHECK_MS)
            if (!Shizuku.pingBinder()) return@launch
            // Read when the work runs: the method may have changed during the settle window, and
            // reconciling against the old one would undo the new choice.
            val method = ShizukuSettings.getStartMethod()
            runCatching { AdbPortPersistence.reconcile(applicationContext, method) }
                .onFailure {
                    if (it is CancellationException) throw it
                    Diag.warn(AppConstants.TAG, "Could not settle the ADB port after a reboot", it)
                }
        }
    }

    /**
     * A start reports success the moment the binder appears, and the case worth covering is the one that appears and
     * then goes away again within seconds: the platform settles a debugging toggle it has just been asked for by
     * restarting adbd, and the server, being a process adbd spawned, goes with it (issue #79's thread) - a second
     * attempt sticks because the state has settled by then.
     *
     * Checked in the background so the success report is not held up by the wait, and connected once more if the server
     * is gone: the same second start, made by the app rather than by the person holding the phone. The watchdog does a
     * check like this for the restarts it makes, but the watchdog is a setting and this has to hold without it.
     */
    private fun checkServerStayed(startedPort: Int, usbMethod: Boolean) {
        settleScope.launch {
            delay(START_SETTLE_MS)
            if (Shizuku.pingBinder()) return@launch
            // A ping that fails right after RUNNING can be momentary, so it is asked twice before
            // the server is taken to be gone.
            delay(SETTLE_RECHECK_MS)
            if (Shizuku.pingBinder()) return@launch
            // A stop asked for in between is an answer of its own: bringing the server back would
            // be undoing what the user just did.
            if (ShizukuSettings.getManuallyStopped()) return@launch
            // Another start is already bringing the server back; connecting once more would start
            // a second one over it.
            if (startInProgress()) {
                Diag.info(
                    AppConstants.TAG,
                    "The server went away again, but another start is under way; not connecting once more",
                )
                return@launch
            }

            Diag.warn(
                AppConstants.TAG,
                "The server went away again within ${START_SETTLE_MS.milliseconds.inWholeSeconds}s; " +
                    "connecting once more",
            )
            runCatching {
                    AdbStarter.startAdb(applicationContext, startedPort, openTcpPort = usbMethod)
                    Starter.waitForBinder()
                    AdbStarter.logStartedPids(ShizukuSettings.getLastAdbPort())
                }
                .onFailure { Diag.warn(AppConstants.TAG, "The second connect did not take either", it) }
        }
    }

    /** Reports a failed attempt, and says whether the host should try again. */
    private fun failed(e: Exception): Outcome {
        if (lockedStart) {
            // Nothing for the user to act on, and no notification to raise about it: the reason
            // goes in the log, and the start the unlock makes (or the service's own follow-up, if
            // the unlock has already come) is the retry.
            Diag.warn(
                AppConstants.TAG,
                "The start before the unlock gave up: ${e.message ?: e.javaClass.simpleName}",
                e,
            )
            ShizukuStateMachine.markStartFailed()
            return Outcome.RETRY
        }
        // Surface the reason in the app; the worker may still retry.
        val (message, kind) = failureMessage(e)
        StartStatusReporter.failed(message, kind)

        val ignored =
            listOf(
                EOFException::class,
                SecurityException::class,
                TimeoutException::class,
                // The app already shows this with a Pair action; a bug-report notification would
                // just be noise.
                AdbPairingRequiredException::class,
            )
        if (ignored.none { it.isInstance(e) }) showErrorNotification(applicationContext, e)

        // The poll does not end a start, so a failure says so itself.
        if (ShizukuStateMachine.markStartFailed() == ShizukuStateMachine.State.RUNNING) return Outcome.SUCCESS
        notify(WorkerState.AWAITING_RETRY)
        return Outcome.RETRY
    }

    private fun failureMessage(e: Exception): Pair<String, StartFailureKind> =
        when (e) {
            is AdbPairingRequiredException ->
                applicationContext.getString(R.string.start_failed_pairing_required) to StartFailureKind.PAIRING
            is TimeoutException -> timeoutMessage()
            is SecurityException ->
                applicationContext.getString(R.string.start_failed_no_auth) to StartFailureKind.GENERIC
            // A bare "Socket closed" (or any other IO failure) tells the user nothing: the
            // connection to adbd went away mid-attempt. Say that instead.
            is IOException ->
                applicationContext.getString(R.string.start_failed_connection_lost) to StartFailureKind.GENERIC
            // Safety net: an adbd path not mapped above can still surface the TLS rejection as a
            // plain SSL string. Never show that raw.
            else ->
                if (TLS_REJECTIONS.any { e.localizedMessage.orEmpty().contains(it, ignoreCase = true) }) {
                    applicationContext.getString(R.string.start_failed_pairing_required) to StartFailureKind.PAIRING
                } else {
                    (e.localizedMessage ?: e.javaClass.simpleName) to StartFailureKind.GENERIC
                }
        }

    private fun timeoutMessage(): Pair<String, StartFailureKind> =
        when (WirelessDebuggingRequest.lastFailure) {
            WirelessDebuggingRequest.HotspotFailure.INCOMPATIBLE_MODE ->
                "Start without Wi-Fi could not start a local-only hotspot (incompatible mode). Turn off Portable Hotspot / tethering and try again." to
                    StartFailureKind.GENERIC

            WirelessDebuggingRequest.HotspotFailure.TETHERING_DISALLOWED ->
                "Start without Wi-Fi could not start a local-only hotspot because tethering is disallowed on this device." to
                    StartFailureKind.GENERIC

            else ->
                // Without WRITE_SECURE_SETTINGS the toggle couldn't be switched on, so the honest
                // reason is the permission, not the network.
                applicationContext.getString(
                    if (applicationContext.hasWriteSecureSettings()) {
                        R.string.start_failed_no_port
                    } else {
                        R.string.start_failed_no_port_no_permission
                    },
                    // The name the app is installed under now: a hidden copy told to grant the
                    // build-time name is told about a package that is not there.
                    applicationContext.packageName,
                ) to StartFailureKind.GENERIC
        }

    /** The port a start is on, and what has been given up on so far. */
    private class PortTries(var current: StartTransport.PortCandidate) {
        var searches = 0
        val failed = mutableSetOf<Int>()
    }

    /**
     * Why a port was given up on: for its log line, for the search line, and for trying it once the search is spent.
     */
    private class Rejection(val reason: String, val searchReason: String, val lastResort: String)

    /**
     * Connects to [start] and sends the starter, turning to a fresh wireless port when the one in hand turns out not to
     * be adbd's. Returns the port the starter was sent over.
     *
     * A wireless port is only good while adbd is running the wireless server it was drawn for, and that can be
     * restarted from under a start - by the framework switching the setting back off, or by a `tcpip` request - so a
     * port that was right when it was found can be wrong a moment later. Two things are asked of it before the starter
     * goes out: that something listens, which costs a connect and spares the ten seconds the connection's own retries
     * would spend on a refused one, and that the handshake completes. A port that fails either way is not asked again,
     * and at most [MAX_FRESH_PORT_SEARCHES] others are tried, within the time one search is given each, before the
     * failure is the start's. Once the starter has gone out nothing is retried: a second start over a server that is
     * coming up is what kills it.
     *
     * When no other port is announced, the port in hand gets its full set of connection attempts: a wireless port that
     * is merely slow to answer is not a reason to give up.
     */
    private suspend fun connectAndStart(
        hunt: WirelessPortHunt,
        start: StartTransport.PortCandidate,
        usbMethod: Boolean,
        tcpPort: Int,
        wanted: Int,
    ): Int {
        val tries = PortTries(start)
        val progress = StartProgress()

        while (true) {
            val port = tries.current.port
            // The USB method is the TCP port by promise, and a start over any port that is
            // neither the one adbd reports nor the one this app opens is a wireless one.
            val wireless = !usbMethod && EnvironmentUtils.isTlsSupported() && port != tcpPort && port != wanted
            val listening = !wireless || AdbStarter.isPortListening(port)
            val rejection =
                if (decideBeforeConnect(wireless, listening, tries.searches) == PortRetryDecision.SEARCH_AGAIN) {
                    Rejection("nothing answers on it", "port $port does not answer", "as it is")
                } else {
                    tryStart(port, usbMethod, wireless, tries.searches, progress) ?: return port
                }
            searchAgain(hunt, tries, rejection)
            host.checkCancelled()
        }
    }

    /** Sends the starter over [port]; null once it is sent, or why another port is worth trying. */
    @Suppress("TooGenericExceptionCaught") // Every failure is classified; one not worth another port is rethrown.
    private suspend fun tryStart(
        port: Int,
        usbMethod: Boolean,
        wireless: Boolean,
        searches: Int,
        progress: StartProgress,
    ): Rejection? =
        try {
            AdbStarter.startAdb(
                applicationContext,
                port,
                openTcpPort = usbMethod,
                progress = progress,
                // Quick to give up while there is another port to turn to; the full set once there
                // is not.
                connectAttempts = if (wireless && searches < MAX_FRESH_PORT_SEARCHES) 2 else 5,
            )
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val kind = classifyConnectFailure(e)
            if (
                decideAfterConnectFailure(wireless, progress.starterSent, kind, searches) !=
                    PortRetryDecision.SEARCH_AGAIN
            ) {
                throw e
            }
            Rejection("the connection failed ($kind)", "the connection on port $port failed ($kind)", "once more")
        }

    private suspend fun searchAgain(hunt: WirelessPortHunt, tries: PortTries, rejection: Rejection) {
        val port = tries.current.port
        WirelessPortLog.rejected(port, tries.current.source, rejection.reason)
        tries.failed += port
        tries.searches++
        WirelessPortLog.searching(rejection.searchReason)
        val fresh =
            AdbStarter.freshWirelessPort(applicationContext, tries.failed, AdbStarter.FRESH_PORT_TIMEOUT_MS, hunt)
        if (fresh != null) {
            tries.current = StartTransport.PortCandidate(fresh, StartTransport.PortSource.MDNS)
        } else {
            Diag.warn(
                AppConstants.TAG,
                "No other wireless port was announced; trying port $port ${rejection.lastResort}",
            )
            tries.searches = MAX_FRESH_PORT_SEARCHES
        }
    }

    /** The start waiting on the lock screen: promoted to the foreground, so its prompt is shown. */
    private fun waitForUnlockInForeground() {
        host.promoteToForegroundAsync()
        notify(WorkerState.WAITING_FOR_UNLOCK)
    }

    /**
     * Puts this attempt in the foreground before it can ask for the hotspot.
     *
     * Android 12 gated the local-only hotspot behind the app being in the foreground, and a WorkManager worker
     * answering a start intent is not. Promoting here rather than leaving it to the locked-screen path is what makes an
     * unlocked offline start possible: the request that used to come back as an incompatible mode is made by an app the
     * platform can see.
     *
     * The failure is logged rather than thrown. A promotion the platform refuses means the hotspot is likely to be
     * refused too, and the start still gets to try and to report what happened, which is more useful than an exception
     * for a start that may yet work over an existing port.
     */
    private suspend fun promoteForHotspot() {
        runCatching { host.promoteToForeground() }
            .onFailure {
                if (it is CancellationException) throw it
                Diag.warn(AppConstants.TAG, "could not promote the start before the hotspot", it)
            }
    }

    private fun showErrorNotification(context: Context, e: Exception) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(
            CHANNEL_ID,
            context.getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW,
        )

        val nb = NotificationCompat.Builder(context, CHANNEL_ID)

        // Name the method this start was using, like the other status notifications.
        val msgNotif =
            "${context.getString(startMethodLabelRes(requestedMethod))} · " +
                "$e. ${context.getString(R.string.wadb_error_notify_dev)}"

        val intent =
            Intent(context, BugReportDialogActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            nb.setSmallIcon(R.drawable.ic_system_icon)
                .setContentTitle(context.getString(R.string.wadb_error_title))
                .setContentText(msgNotif)
                .setContentIntent(pendingIntent)
                .setSilent(true)
                .setStyle(NotificationCompat.BigTextStyle().bigText(msgNotif))
                .build()

        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun wirelessSettingReadsOn(): Boolean =
        runCatching { Settings.Global.getInt(applicationContext.contentResolver, "adb_wifi_enabled", 0) == 1 }
            .getOrDefault(false)

    /**
     * Makes wireless debugging switch on again. Writing adb_wifi_enabled=1 over a 1 is a no-op (SettingsProvider does
     * not notify on the same value), so adbd never reinitialises wireless and mDNS discovery finds nothing: 0 first, so
     * the 1 is a real change. Skipped when it may not write: bouncing the toggle is not worth failing for.
     */
    private suspend fun bounceWirelessDebugging() {
        if (!applicationContext.writeGlobalSetting("adb_wifi_enabled", 0)) return
        try {
            delay(BOUNCE_MS)
        } finally {
            // Restored unconditionally: normally a harmless no-op, and on cancellation it avoids leaving wireless off.
            applicationContext.writeGlobalSetting("adb_wifi_enabled", 1)
        }
    }

    /**
     * The first port that answers: the wireless one the search finds, or, for a start without a network, the classic
     * port that [LoopbackPortSearch] settles adbd on. Asking for wireless debugging with no Wi-Fi can leave adbd up
     * with USB debugging off (AdbService starts it for the setting, AdbDebuggingManager refuses the wireless server),
     * and then no wireless port is ever advertised to wait for.
     */
    private suspend fun firstAnswering(
        hunt: WirelessPortHunt,
        deadlineMs: Long,
        probedPort: Int?,
    ): StartTransport.PortCandidate? = coroutineScope {
        val wireless = async {
            hunt.fresh(emptySet(), deadlineMs)?.let { StartTransport.PortCandidate(it, StartTransport.PortSource.MDNS) }
        }
        if (probedPort == null) return@coroutineScope wireless.await()
        val classic = async { withTimeoutOrNull(deadlineMs) { searchTcpPort(hunt, probedPort) } }
        val first = select {
            wireless.onAwait { it }
            classic.onAwait { it }
        }
        // The classic search closes the hunt when adbd answers, which ends the wireless search with nothing.
        val answer = first ?: if (wireless.isCompleted) classic.await() else wireless.await()
        coroutineContext.cancelChildren()
        answer
    }

    /** Drives [LoopbackPortSearch] for [port]: the port once adbd keeps answering on it, or null when it went quiet. */
    private suspend fun searchTcpPort(hunt: WirelessPortHunt, port: Int): StartTransport.PortCandidate? {
        var state = LoopbackPortSearch.start
        while (true) {
            val tick =
                LoopbackPortSearch.Tick(
                    now = SystemClock.elapsedRealtime(),
                    portAnswers = AdbStarter.isPortListening(port),
                    settingOn = wirelessSettingReadsOn(),
                )
            val step = LoopbackPortSearch.step(state, tick)
            when (step.effect) {
                LoopbackPortSearch.Effect.BOUNCE -> bounceWirelessDebugging()
                LoopbackPortSearch.Effect.STOP_REQUESTING -> hunt.close()
                null -> Unit
            }
            if (step.next::class != state::class)
                Diag.info(AppConstants.TAG, "Loopback port $port: $state -> ${step.next}")
            state = step.next
            when (state) {
                LoopbackPortSearch.AdbdReady ->
                    return StartTransport.PortCandidate(port, StartTransport.PortSource.TCP_PORT_PROPERTY)
                LoopbackPortSearch.AdbdLost -> return null
                else -> delay(LoopbackPortSearch.TICK_MS)
            }
        }
    }

    companion object {
        /**
         * How long a start waits before checking that the server it brought up is still there.
         *
         * Long enough to cover the platform settling the debugging toggle this start just asked for - the reported case
         * was a server gone within about two seconds - and short enough that a first start which has to be made twice
         * is still over quickly.
         */
        private const val START_SETTLE_MS = 8_000L

        /**
         * The scope the settle check runs on. It outlives the worker on purpose: the check is about what happens after
         * the work this worker was asked for has finished.
         */
        private val settleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Whether a start is running in this process at this moment.
         *
         * The watchdog is the one that reads it, and waiting on this is what stops it replacing a start that is still
         * working. A no-network attempt is given minutes to find a port (see [LOOPBACK_DISCOVERY_TIMEOUT_MS]), while
         * the watchdog's recovery poll comes every thirty seconds and forces a start by cancelling the queued work - so
         * the attempt in flight died thirty seconds in, the window it needed never arrived, and the log said the same
         * thing over and over: a start cancelled, a start forced, and still no server.
         *
         * Kept here rather than asked of the watchdog's end, which queries for the work from places that cannot wait on
         * one - a state listener running on the main thread. Both ends are in the same process either way: no service
         * or worker here declares a process of its own, and WorkManager runs a worker in the process that enqueued it.
         */
        private val inFlightCount = AtomicInteger(0)

        /**
         * A count rather than a flag: a replaced worker is cancelled while its successor is already running, and the
         * one that was cancelled clearing a flag would have said that nothing was in flight over a start that was.
         */
        val inFlight: Boolean
            get() = inFlightCount.get() > 0

        /** When the oldest attempt in flight began, for the logs. Zero when none is. */
        @Volatile
        var inFlightSince: Long = 0L
            private set

        /** How long the attempts in flight have been going, or null when none is. */
        fun inFlightAgeMs(): Long? = if (inFlight) SystemClock.elapsedRealtime() - inFlightSince else null

        /**
         * Whether a start is under way by any route: a worker running, or the state machine inside its STARTING grace
         * (which also covers the watchdog's direct start).
         */
        fun startInProgress(): Boolean =
            inFlight ||
                (ShizukuStateMachine.startingAgeMs()?.let { it < ShizukuStateMachine.STARTING_GRACE_MS } == true)

        private val tlsPropertyLogged = AtomicBoolean(false)

        /**
         * Says once per process whether `service.adb.tls.port` gave an answer. Whether an app may read it is SELinux
         * policy and differs by vendor, and an unreadable property reads as unset, so "no value" is the most this can
         * report.
         */
        internal fun logTlsPropertyOnce(value: Int) {
            if (!tlsPropertyLogged.compareAndSet(false, true)) return
            Diag.info(
                AppConstants.TAG,
                if (value > 0) "service.adb.tls.port is readable: $value"
                else "service.adb.tls.port gave no value (unset, or not readable by this app)",
            )
        }

        /**
         * Counts an attempt as in flight before it has begun, for a host that needs time between deciding to start and
         * running: the foreground service is asked for and starts a moment later, and a request that arrived in that
         * moment saw nothing under way and began a second start beside it.
         */
        fun reserveAttempt() {
            if (inFlightCount.getAndIncrement() == 0) inFlightSince = SystemClock.elapsedRealtime()
        }

        /** Gives back a reservation, once its attempt has ended or is never going to run. */
        fun releaseReservation() {
            inFlightCount.updateAndGet { if (it > 0) it - 1 else 0 }
        }

        /** The pause before the second look at a binder that did not answer. */
        private const val SETTLE_RECHECK_MS = 1_000L

        /**
         * Longer than Loopback's own requesting window, so the asking and the interface both see it through rather than
         * being cut off with the attempt.
         */
        private const val LOOPBACK_DISCOVERY_TIMEOUT_MS = 130_000L

        /**
         * How long an attempt begun before the unlock searches for a port. The long window above exists for a framework
         * that keeps switching wireless debugging off and has to be caught in a moment it does not; a search that finds
         * nothing in this time before the unlock is more likely stuck on the lock than about to find it, and the unlock
         * begins an ordinary start in any case. To be checked on a device: an estimate, not a measurement.
         */
        private const val LOCKED_DISCOVERY_TIMEOUT_MS = 30_000L

        /** How long to give adbd to come back in TCP mode before saying what the port reads. */
        private const val TCP_PORT_READBACK_TIMEOUT_MS = 3000L
        private const val TCP_PORT_READBACK_INTERVAL_MS = 200L

        /** How long an ordinary wireless start searches for its port. */
        private const val DISCOVERY_TIMEOUT_MS = 15_000L

        /** How long wireless debugging is left off when it is bounced. */
        private const val BOUNCE_MS = 200L

        /** The setting that keeps an authorized ADB key from expiring. */
        private const val ADB_ALLOWED_CONNECTION_TIME = "adb_allowed_connection_time"

        /** What a TLS rejection by adbd looks like when it arrives as a plain SSL message. */
        private val TLS_REJECTIONS = listOf("CERTIFICATE_UNKNOWN", "CERTIFICATE_VERIFY_FAILED", "SSLV3_ALERT")

        private const val CHANNEL_ID = "AdbStartWorker"
        const val NOTIFICATION_ID = 1448
    }
}
