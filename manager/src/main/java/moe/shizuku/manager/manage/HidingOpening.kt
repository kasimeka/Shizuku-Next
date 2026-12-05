package moe.shizuku.manager.manage

import android.content.Intent
import androidx.core.content.edit
import java.util.concurrent.atomic.AtomicReference
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand

/**
 * Hide, then open: the hold that keeps a listed app's signals hidden while it starts, and the restart that makes an app
 * already running read them again.
 */
object HidingOpening {

    private const val TAG = AppConstants.TAG

    private const val PREF_RESTART_ON_OPEN = "hiding_restart_on_open"

    /**
     * Whether a listed app is closed and opened again the moment it starts.
     *
     * Off by default, because of what it costs: the app is force-stopped, so whatever it had open is gone. It exists
     * because a hiding list cannot help an app that reads its settings during startup - the list is applied once the
     * app is already in front, which is after its first read - and a process that has already looked has to be replaced
     * to look again.
     *
     * This is the part of what Geto does by launching the app itself and what SU_IMD calls auto-hide, without either's
     * detector: the watch already asks which app is in front, and a restart on the first pass that hides something for
     * a newly opened app is the same answer from a poll.
     */
    fun isRestartOnOpenEnabled(): Boolean = ShizukuSettings.getPreferences().getBoolean(PREF_RESTART_ON_OPEN, false)

    fun setRestartOnOpen(enabled: Boolean) {
        ShizukuSettings.getPreferences().edit { putBoolean(PREF_RESTART_ON_OPEN, enabled) }
    }

    /**
     * Applies the hiding for one app and then opens it, which is the order that works.
     *
     * An app that reads the settings while it starts cannot be helped by a watch that reacts to it being in front -
     * that is after its first read. Measured on a Nothing A065: YONO SBI crashed on every launch with the watch's write
     * landing a second in, and started normally when the same write was made before the launch. So the write comes
     * first, and the app is remembered as coming: without that the watch's next pass would see nothing in front and put
     * it straight back, before the app had even drawn.
     */
    fun openWithHiding(signal: Signal, packageName: String): Boolean {
        val hidden = Hiding.hide(signal)

        val intent =
            ShizukuApplication.appContext.packageManager
                .getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            // No way to open it: the hiding was asked for and stays, but nothing is coming for the
            // hold to wait on.
            forgetOpening()
            return hidden
        }

        openingRef.set(packageName to System.currentTimeMillis())
        runCatching { ShizukuApplication.appContext.startActivity(intent) }
            .onFailure {
                Diag.warn(TAG, "could not open $packageName with its settings hidden", it)
                forgetOpening()
            }
        return hidden
    }

    /** Whether [packageName] is the app a hide-then-open is waiting for. */
    fun isOpening(packageName: String): Boolean = openingPackage() == packageName

    /**
     * Hides every signal whose list names [packageName], and takes the hold that keeps them hidden until the platform
     * names the app in front. The first half of a hide-then-open; the caller does the opening.
     */
    fun hideAllFor(packageName: String): Boolean {
        // One signal at a time: hiding one debugging switch changes whether the next carries the session.
        val hidden =
            Signal.entries
                .asSequence()
                .filter {
                    HidingLists.isSignalEnabled(it) &&
                        packageName in HidingLists.appsFor(it) &&
                        !Hiding.carriesSession(it)
                }
                .map { runCatching { Hiding.hide(it) }.getOrDefault(false) }
                .toList()
        openingRef.set(packageName to System.currentTimeMillis())
        return hidden.any { it }
    }

    /**
     * Restarts [packageName] so it starts again with the hidden values.
     *
     * The app in front has already read the visible settings - it read them while starting, before the watch could see
     * it - and only a new process can read the hidden ones.
     *
     * The order is the whole of this. Hiding first and then restarting through the shell cannot work for the transport
     * Shizuku itself runs on: hiding wireless debugging kills adbd, adbd takes the shell with it, and the restart finds
     * no shell. So the shell does only what must happen while it is alive: it stops the app and opens
     * [HidingLaunchActivity]. That activity is in the foreground, so it may open another app under the platform's
     * background-activity rules, and it writes the settings with this app's own WRITE_SECURE_SETTINGS - no shell
     * needed - before it opens the app again. Whatever happens to the shell after that no longer matters.
     *
     * The same hold [openWithHiding] uses is taken first, so the pass after the kill keeps hiding instead of putting
     * the settings back in the gap before the app is up again.
     */
    fun restartForLaunch(packageName: String): Boolean {
        if (!PACKAGE_NAME.matches(packageName)) {
            Diag.warn(TAG, "not restarting $packageName: not a package name")
            return false
        }
        if (!Hiding.shellAvailable()) {
            Diag.warn(TAG, "not restarting $packageName: there is no shell to do it with")
            return false
        }
        if (!launchable(packageName)) {
            Diag.warn(TAG, "not restarting $packageName: it has nothing to launch")
            return false
        }

        openingRef.set(packageName to System.currentTimeMillis())

        // Remembered so the exit this stop leaves behind is not read as the user closing the app.
        // Before the call, so the time cannot be later than the exit record: a stop that took
        // longer than the slack would otherwise have its own exit read as the user's.
        val stopAt = System.currentTimeMillis()
        HidingCloses.managerStops.record(packageName, stopAt)
        // No stop, no restart: reopening an app that is still running would only bring the
        // process that already read the settings back to the front. The pass after this one
        // hides for it in the ordinary way. A stop that did not happen leaves no exit, so its
        // record goes too, or it would take the user's own close a moment later.
        if (!PackageTools.forceStop(packageName)) {
            Diag.warn(TAG, "not restarting $packageName: the force-stop did not succeed")
            HidingCloses.managerStops.forget(packageName, stopAt)
            forgetOpening()
            return false
        }

        val self = ShizukuApplication.appContext.packageName
        val trampoline = "$self/${HidingLaunchActivity::class.java.name}"
        val output = runShellCommand("am start -n $trampoline --es ${HidingLaunchActivity.EXTRA_PACKAGE} $packageName")
        // No output is not a failure here: the trampoline may hide the shell's own transport
        // before `am start` has finished answering.
        val started = output == null || !output.contains("Error")

        if (!started) {
            Diag.warn(TAG, "restart of $packageName did not take: $output")
            forgetOpening()
        }
        return started
    }

    private fun launchable(packageName: String): Boolean =
        runCatching { ShizukuApplication.appContext.packageManager.getLaunchIntentForPackage(packageName) != null }
            .getOrDefault(false)

    private val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

    /**
     * The app a hide-then-open is waiting for, and when it was asked for.
     *
     * Atomic, because it is written from the launch activity's thread and the UI while the watch, the watchdog and the
     * starter read it: a hold is only ever let go of by comparing it with the one that was read, so a newer hold
     * written in between is never lost with it.
     */
    private val openingRef = AtomicReference<Pair<String, Long>?>(null)

    /** How long an app may take to appear before the hold lets go. */
    private const val OPENING_GRACE_MS = 15_000L

    /** The live hold - the app and when it was taken - or null once it has run out. */
    private fun openingHold(): Pair<String, Long>? {
        while (true) {
            val hold = openingRef.get() ?: return null
            if (System.currentTimeMillis() - hold.second <= OPENING_GRACE_MS) return hold
            // Only the hold that ran out; a newer one written meanwhile is read again.
            if (openingRef.compareAndSet(hold, null)) return null
        }
    }

    /** Lets go of [hold], and only of it. */
    private fun releaseOpening(hold: Pair<String, Long>) {
        openingRef.compareAndSet(hold, null)
    }

    private fun openingPackage(): String? = openingHold()?.first

    /**
     * The app a hide-then-open is holding the settings hidden for, or null.
     *
     * Read by whatever would start the server: through the gap between the hide and the next pass of the watch, this
     * hold is the only record that a debugging toggle is being held off.
     */
    fun pendingOpening(): String? = openingPackage()

    private fun forgetOpening() {
        openingRef.set(null)
    }

    /**
     * Whether the foreground report shows the app a hold is waiting for, come to the front after the hold was taken at
     * [openingAt].
     *
     * [foregroundSince] null is a live read with no event behind it, which cannot be stale.
     */
    internal fun openingSeen(
        opening: String,
        openingAt: Long,
        foreground: String?,
        foregroundSince: Long?,
    ): Boolean = foreground == opening && (foregroundSince == null || foregroundSince >= openingAt)

    /**
     * What the watch's restart marker becomes after a pass that saw [foreground].
     *
     * Kept while the restarted app is in front, while this app's own launch activity is (it is the step between the
     * stop and the reopen), and while nothing is named. Dropped once another app is in front, which is the user
     * leaving. Kept even when nothing could be hidden: the app is reopened either way, and dropping the marker then had
     * it force-stopped again on every pass.
     */
    internal fun restartMarkerAfter(marker: String?, foreground: String?, self: String): String? =
        when (foreground) {
            null,
            marker,
            self -> marker
            else -> null
        }

    /**
     * Lets go of the hold once the platform reports the app it waits for in front, after the hold was taken, and
     * answers the app still being waited for.
     *
     * Only by a report newer than the hold: the top is remembered between passes, so right after a restart's force-stop
     * the stopped app can still be named, and releasing on that would let the next pass see the launch activity in
     * front and put everything back while it was still waiting to reopen the app.
     */
    internal fun settle(foreground: String?, foregroundSince: Long?): String? {
        openingHold()?.let { hold ->
            if (openingSeen(hold.first, hold.second, foreground, foregroundSince)) releaseOpening(hold)
        }
        return openingPackage()
    }
}
