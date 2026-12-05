package moe.shizuku.manager.receiver

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.WorkManager
import kotlin.time.Duration.Companion.milliseconds
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.service.LockedBootStartService
import moe.shizuku.manager.service.WatchdogGuard
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.StartConfigPolicy
import moe.shizuku.manager.start.StartFailureKind
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.start.StartTransport
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.start.needsWriteSecureSettingsFor
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.utils.BootTimeline
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SettingsPage
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.createChannelCompat
import moe.shizuku.manager.worker.AdbStartWorker

object ShizukuReceiverStarter {

    const val NOTIFICATION_ID = 1447
    private const val CHANNEL_ID = "AdbStartWorker"

    enum class WorkerState {
        AWAITING_WIFI,
        AWAITING_RETRY,
        CONNECTING,
        WAITING_FOR_UNLOCK,
        REQUESTING_WIRELESS,
        RUNNING,
        STOPPED,
    }

    /**
     * Starts Shizuku with [startMethod], defaulting to the method chosen in settings. Every entry point goes through
     * here the Start button, start on boot, the watchdog, the manual-start intent and the pairing flow so they all
     * behave the same instead of guessing from whichever method worked last.
     *
     * [userInitiated] means a person asked for *this* start from a control in front of them, and nothing else counts.
     * It is what decides whether a wireless start with no Wi-Fi fails at once or waits: somebody looking at the screen
     * is owed the answer now, while a start that arrived from another app's intent, from the pairing flow or from a
     * boot is nobody's tap and waits for the network - which is what the unattended starts have to do, since Wi-Fi
     * routinely arrives a few seconds after they try.
     *
     * [reason] names the entry point, for the log only.
     *
     * [replaceInFlight] is for a start that has a reason to replace an attempt already under way without being a user's
     * Restart, such as a pairing that just completed.
     *
     * One start at a time: a request that arrives while another is under way joins it instead of queueing its own,
     * unless somebody tapped a start or the pairing just completed. See [decideStart].
     */
    @Suppress("LongParameterList") // Each entry point names only the options it sets; the defaults do the rest.
    fun start(
        context: Context,
        forceStart: Boolean = false,
        userInitiated: Boolean = false,
        @ShizukuSettings.StartMethod startMethod: Int = ShizukuSettings.getStartMethod(),
        reason: String = "unspecified",
        replaceInFlight: Boolean = false,
    ) = start(context, Request(forceStart, userInitiated, startMethod, reason, replaceInFlight))

    /** What one entry point asked for; see the public [start]. */
    private data class Request(
        val forceStart: Boolean,
        val userInitiated: Boolean,
        val startMethod: Int,
        val reason: String,
        val replaceInFlight: Boolean,
    )

    private fun start(context: Context, request: Request) {
        // Who asked, written down for every request: a server replaced out of the blue has no
        // other trace of what replaced it.
        Diag.info(
            AppConstants.TAG,
            "Start requested by ${request.reason} (forced=${request.forceStart}, user=${request.userInitiated})" +
                BootTimeline.suffix(),
        )

        // A start request from any entry point clears manual-stop suppression.
        ShizukuSettings.setManuallyStopped(false)
        // And it ends the watchdog's boot gate: a server asked for is a server worth keeping
        // alive, so a failed start from here may be retried.
        ShizukuSettings.setServerRanSinceBoot(true)

        // Ask the binder rather than trusting the last thing this process heard: a server stopped
        // from somewhere else, or one that died while the manager was not looking, leaves the
        // belief behind, and a start ignored on that belief is a tap that does nothing at all. A
        // refusal is said out loud, because a tap that quietly does nothing is the worse of the two.
        // Asked before anything is marked or queued: a request that is only joining a start
        // must leave the watchdog's guard, the running method and the status card as that start
        // set them.
        val inFlightAgeMs =
            AdbStartRun.inFlightAgeMs()
                ?: ShizukuStateMachine.startingAgeMs()?.takeIf { it < ShizukuStateMachine.STARTING_GRACE_MS }
        val decision =
            decideStart(
                binderAlive =
                    UserHandleCompat.myUserId() > 0 ||
                        ShizukuStateMachine.update() == ShizukuStateMachine.State.RUNNING,
                forceStart = request.forceStart,
                replacesInFlight = request.userInitiated || request.replaceInFlight,
                startInFlight = inFlightAgeMs != null,
                unlock = unlockState(context, request.startMethod),
            )
        when (decision) {
            StartDecision.IGNORE_RUNNING -> Diag.info(AppConstants.TAG, "Start ignored: the service is already running")
            StartDecision.JOIN_IN_FLIGHT ->
                Diag.info(
                    AppConstants.TAG,
                    "Start requested by ${request.reason} joined the one already in flight " +
                        "(${(inFlightAgeMs ?: 0L).milliseconds.inWholeSeconds} s old)",
                )
            StartDecision.DEFER_UNTIL_UNLOCK ->
                Diag.info(
                    AppConstants.TAG,
                    "Start requested by ${request.reason} deferred: the user has not unlocked yet and " +
                        "method ${request.startMethod} cannot start before that" +
                        BootTimeline.suffix(),
                )
            StartDecision.START -> startReplacing(context, request)
            StartDecision.START_LOCKED -> begin(context, request, lockedStart = true)
        }
    }

    /**
     * Before the first unlock nothing may touch WorkManager: its database is in storage that cannot be read yet, and
     * asking for it takes the process down. A wireless start is made in the foreground service instead; any other waits
     * for the unlock to ask again.
     */
    private fun unlockState(context: Context, startMethod: Int): UnlockState =
        when {
            context.isUserUnlockedCompat() -> UnlockState.UNLOCKED
            // A USB start has the TCP port to reach or it has nothing: the port that is already
            // there is what makes it a locked start rather than one waiting for a cable.
            canStartBeforeUnlock(startMethod, tcpPortOpen = EnvironmentUtils.getAdbTcpPort() > 0) ->
                UnlockState.LOCKED_STARTABLE
            else -> UnlockState.LOCKED
        }

    /**
     * A start somebody tapped, or one following a completed pairing, gets past a start in flight and replaces it by
     * cancelling it: queued work is replaced by enqueueing over it, but a start running in the foreground service is
     * not queued work and nothing below would touch it. Cancelled here, and the new start made once it has really
     * ended - cancelling does not interrupt the blocking calls in an attempt, so "asked to stop" is not yet "will not
     * send its starter", and the second starter is the one that kills the first one's server.
     */
    private fun startReplacing(context: Context, request: Request) {
        if (LockedBootStartService.isRunning()) {
            LockedBootStartService.cancelRun("replaced by a restart requested by ${request.reason}") {
                start(
                    context,
                    request.copy(
                        reason = "${request.reason} (after cancelling the start begun before the unlock)",
                        replaceInFlight = false,
                    ),
                )
            }
        } else {
            begin(context, request, lockedStart = false)
        }
    }

    private fun begin(context: Context, request: Request, lockedStart: Boolean) {
        // A forced start replaces whatever is there, so the binder death on the way is ours,
        // and the watchdog reads a binder death as a crash unless it is told otherwise: it
        // would answer a deliberate Restart with a crash notification and a second start
        // racing this one.
        //
        // Marked for any forced start rather than only when this process can still see the
        // server, because by the time a start request is handled the old server may already
        // be gone: there is nothing left to ping then, and the death it left behind would go
        // through unclaimed. The mark carries a deadline, so the worst a forced start with
        // nothing to replace can do is ignore one genuine death inside the next half minute.
        if (request.forceStart) {
            Diag.info(AppConstants.TAG, "Forced start: the server's death is expected")
            WatchdogGuard.expectDeath()
        }

        StartStatusReporter.starting()
        adbStart(context, request.userInitiated, request.startMethod, lockedStart)
    }

    /** What a start needs of the network, and what it has. */
    private class NetworkPlan(
        val needsNetwork: Boolean,
        val immediate: Boolean,
        val hasWifi: Boolean,
        val television: Boolean,
    ) {
        /** A network the start uses and does not have. A TV has wired networking, so it is never missing Wi-Fi. */
        val missingWifi: Boolean
            get() = needsNetwork && !hasWifi && !television

        /** A start that waits for its network rather than going ahead without it. */
        val waitsForNetwork: Boolean
            get() = needsNetwork && !immediate
    }

    private fun adbStart(context: Context, userInitiated: Boolean, startMethod: Int, lockedStart: Boolean) {
        if (!canStart(context, startMethod)) return

        val plan = networkPlan(userInitiated, startMethod)
        when {
            // A wireless start needs a network: the system turns wireless debugging back off
            // without one, so discovery can never find a port. Only the start the user asked for
            // fails, though: an unattended one (boot, watchdog) keeps trying instead, because
            // Wi-Fi routinely arrives a few seconds after boot. The worker carries a Wi-Fi
            // constraint and retries, so it starts by itself once the network is up.
            userInitiated && plan.missingWifi ->
                StartStatusReporter.failed(
                    context.getString(R.string.start_failed_wifi_required),
                    StartFailureKind.WIFI,
                )
            lockedStart -> startLocked(context, startMethod, plan)
            else -> enqueue(context, startMethod, plan)
        }
    }

    /** Whether a start can be made at all, reporting why not when it cannot. */
    private fun canStart(context: Context, startMethod: Int): Boolean =
        when {
            // Only the start that actually has to switch wireless debugging on is held up, and
            // only when there is no way to write that setting at all: the app's own grant, or a
            // running server, which writes it as shell. A USB start, a TCP-port start and a
            // wireless start whose debugging toggle is already on write nothing.
            context.needsWriteSecureSettingsFor(startMethod) && !context.canWriteSecureSettings() -> {
                StartStatusReporter.failed(
                    context.getString(R.string.start_failed_write_secure_settings, context.packageName),
                    // The card opens Wireless debugging so the user can switch it on by hand
                    // the permission is only how the app would have done it for them.
                    StartFailureKind.SETTINGS,
                )
                showPermissionErrorNotification(context, startMethod)
                false
            }
            else -> true
        }

    private fun networkPlan(userInitiated: Boolean, startMethod: Int): NetworkPlan {
        // Which starts need a network is asked of the same place the worker asks it, rather than
        // read off the method: a Loopback start needs none, and neither does one that TCP mode
        // has left a TCP port to use (issue #79).
        val overLoopback = startMethod == ShizukuSettings.StartMethod.LOOPBACK
        val wirelessStart = startMethod == ShizukuSettings.StartMethod.WIRELESS || overLoopback
        val needsNetwork =
            wirelessStart &&
                StartTransport.wifiRequired(
                    EnvironmentUtils.getAdbTcpPort(),
                    ShizukuSettings.getTcpMode(),
                    overLoopback,
                )

        // User-initiated starts never wait for Wi-Fi; unattended background restarts
        // honour the "wait for Wi-Fi" setting, where the start method uses Wi-Fi at all.
        val waitsForWifi =
            ShizukuSettings.getWaitForWifi() &&
                StartConfigPolicy.evaluate(
                        StartConfigPolicy.Config(
                            method = StartConfigPolicy.TransportMethod.fromInt(startMethod),
                            tcpMode = ShizukuSettings.getTcpMode(),
                        )
                    )
                    .waitForWifi == StartConfigPolicy.Rule.ALLOWED

        return NetworkPlan(
            needsNetwork = needsNetwork,
            immediate = userInitiated || !waitsForWifi,
            hasWifi = EnvironmentUtils.isWifiConnected(),
            television = EnvironmentUtils.isTelevision(),
        )
    }

    private fun startLocked(context: Context, startMethod: Int, plan: NetworkPlan) {
        // The service does not wait for a network the way the queued work does: it makes one
        // attempt. So a start that needs Wi-Fi, has none yet and is meant to wait for it is
        // left for the unlock, where the queued work's own constraint takes over. Wi-Fi
        // routinely associates a few seconds after the boot that started this.
        if (plan.waitsForNetwork && plan.missingWifi) {
            StartStatusReporter.clear()
            Diag.info(
                AppConstants.TAG,
                "Start before the unlock left for the unlock: it needs Wi-Fi and there is none yet",
            )
        } else if (!LockedBootStartService.start(context, startMethod)) {
            StartStatusReporter.clear()
        }
    }

    private fun enqueue(context: Context, startMethod: Int, plan: NetworkPlan) {
        if (AdbStartWorker.enqueue(context, startMethod = startMethod, immediate = plan.immediate)) {
            // "Waiting for Wi-Fi" only when there is a wait: a start that goes ahead without one
            // would say it was waiting for a network it does not use, which is the line the user
            // reads after a tap that already worked.
            updateNotification(
                context,
                if (plan.waitsForNetwork) WorkerState.AWAITING_WIFI else WorkerState.RUNNING,
            )
        } else {
            StartStatusReporter.failed(context.getString(R.string.start_failed))
        }
    }

    /**
     * A server that is up, and a start that was still waiting for a network.
     *
     * The two only meet when the server arrived by another route, such as an `adb` connection from a computer, while
     * this app's own wireless start sat on its Wi-Fi constraint. Nothing took that queued work back, so its
     * notification stayed on the phone saying "Waiting for Wi-Fi" over a service that was already running - and the
     * moment a network did appear, the worker would have started a second server on top of the one that was there.
     *
     * Called from the state machine on every RUNNING transition rather than from the starts themselves, because the
     * start that won need not be one of ours.
     *
     * A worker already in flight is left alone: that one is what brought this server up, it cancels its own
     * notification when it is done, and cancelling it here would end a start mid-connect - the TCP port it opens
     * afterwards, and the settle check that reconnects a server the platform took away again, both run after the binder
     * appears.
     */
    fun onServerRunning(context: Context) {
        if (AdbStartRun.inFlight) return
        // Nothing can be queued before the unlock, and asking WorkManager for its instance then is
        // an exception (a process that woke without credential storage has none). The notification
        // is still ours to take down.
        if (context.isUserUnlockedCompat() && context.ensureWorkManager()) {
            runCatching {
                    WorkManager.getInstance(context).cancelUniqueWork(AdbStartWorker.UNIQUE_WORK_NAME)
                }
                .onFailure { Diag.warn(AppConstants.TAG, "Could not drop the queued start", it) }
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    fun buildNotification(
        context: Context,
        msg: String?,
        @ShizukuSettings.StartMethod startMethod: Int,
    ): Notification {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(
            CHANNEL_ID,
            context.getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW,
        )

        val cancelIntent = Intent(context, NotifCancelReceiver::class.java)
        val cancelPendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val attemptNowIntent =
            Intent(context, NotifAttemptReceiver::class.java)
                // Keep the retry on the same method the start used.
                .putExtra(AppConstants.EXTRA_START_METHOD, startMethod)
        val attemptNowPendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                attemptNowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val restoreIntent = Intent(context, NotifRestoreReceiver::class.java)
        val restorePendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                restoreIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val wifiIntent = SettingsPage.InternetPanel.buildIntent(context)
        val wifiPendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                wifiIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val nb = NotificationCompat.Builder(context, CHANNEL_ID)

        // Say which method this start is using, next to the state, so the notification
        // answers "over wireless or USB?" on its own.
        nb.setContentText(listOfNotNull(context.getString(startMethodLabelRes(startMethod)), msg).joinToString(" · "))

        return nb.setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(context.getString(R.string.wadb_notification_title))
            .setOngoing(true)
            .setSilent(true)
            .addAction(
                R.drawable.ic_server_restart,
                context.getString(R.string.retry),
                attemptNowPendingIntent,
            )
            .addAction(R.drawable.ic_close_24, context.getString(android.R.string.cancel), cancelPendingIntent)
            .setDeleteIntent(restorePendingIntent)
            .setContentIntent(wifiPendingIntent)
            .build()
    }

    fun updateNotification(
        context: Context,
        state: WorkerState,
        @ShizukuSettings.StartMethod startMethod: Int = ShizukuSettings.getStartMethod(),
    ) {
        if (state == WorkerState.STOPPED) return
        val msgId =
            when (state) {
                WorkerState.AWAITING_WIFI -> R.string.wadb_notification_wifi_required
                WorkerState.AWAITING_RETRY -> R.string.wadb_notification_retry
                WorkerState.CONNECTING -> R.string.wadb_notification_connecting
                WorkerState.WAITING_FOR_UNLOCK -> R.string.wadb_notification_waiting_for_unlock
                WorkerState.REQUESTING_WIRELESS -> R.string.wadb_notification_forcing_wireless
                else -> null
            }
        val msg = if (msgId != null) context.getString(msgId) else null
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(context, msg, startMethod))
    }

    private fun showPermissionErrorNotification(
        context: Context,
        @ShizukuSettings.StartMethod startMethod: Int,
    ) {

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(
            CHANNEL_ID,
            context.getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW,
        )

        val webpageIntent =
            Intent(
                Intent.ACTION_VIEW,
                "https://github.com/thedjchi/Shizuku/wiki#shizuku-isnt-starting-on-boot-for-me".toUri(),
            )
        val pendingWebpageIntent =
            PendingIntent.getActivity(
                context,
                0,
                webpageIntent,
                PendingIntent.FLAG_IMMUTABLE,
            )

        // Name the method this start was using, like the other status notifications.
        val msg =
            context.getString(R.string.wadb_permission_error_notification_content) +
                " · " +
                context.getString(startMethodLabelRes(startMethod))

        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_system_icon)
                .setContentTitle(context.getString(R.string.wadb_permission_error_notification_title))
                .setContentText(msg)
                .setSilent(true)
                .setContentIntent(pendingWebpageIntent)
                .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
                .build()

        nm.notify(NOTIFICATION_ID, notification)
    }
}
