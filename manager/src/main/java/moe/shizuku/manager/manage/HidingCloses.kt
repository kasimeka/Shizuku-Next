package moe.shizuku.manager.manage

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import moe.shizuku.manager.ShizukuApplication

/**
 * The user closing an app that was hidden for: when it happened, which exit was our own restart rather than the user,
 * and whether the app has been opened again since.
 */
object HidingCloses {

    /**
     * Whether the user closed [packageName] since [sinceMillis].
     *
     * Needs DUMP, which is one of the two grants the hiding screens set up: without it the platform answers only about
     * this app, and the answer here is quietly empty rather than wrong.
     */
    fun closedByUserSince(packageName: String, sinceMillis: Long): Boolean =
        userCloseSince(packageName, sinceMillis) != null

    /** When the user last closed [packageName] since [sinceMillis], or null. */
    private fun userCloseSince(packageName: String, sinceMillis: Long): Long? {
        if (sinceMillis == 0L) return null

        return runCatching {
                val manager =
                    ShizukuApplication.application.getSystemService(ActivityManager::class.java) ?: return null
                val exits =
                    manager
                        .getHistoricalProcessExitReasons(packageName, 0, EXIT_RECORDS)
                        .filter { info -> info.reason == ApplicationExitInfo.REASON_USER_REQUESTED }
                        .map { it.timestamp }
                // A force-stop is recorded as the user's request, and the one a restart makes is not
                // the user leaving - but only that one exit is ours.
                managerStops.latestUserExit(packageName, exits, sinceMillis)
            }
            .getOrNull()
    }

    /** Enough records to see past an app that was killed for memory and restarted. */
    private const val EXIT_RECORDS = 5

    /** An app the user closed while it was hidden for, and when; taken by the watch. */
    @Volatile private var userClose: Pair<String, Long>? = null

    /** The last user close [Hiding.reconcile] saw end a hide, once. */
    fun takeUserClose(): Pair<String, Long>? = userClose.also { userClose = null }

    /**
     * The last app the user closed while it was hidden for, and when, kept until it is opened again. Unlike [userClose]
     * it is not taken: both the hide and the restart consult it.
     */
    @Volatile private var closedApp: Pair<String, Long>? = null

    /**
     * Whether [packageName], named in front by the last foreground read, may be hidden for or restarted: not while it
     * is the app the user closed and has not opened since.
     */
    fun mayActFor(packageName: String): Boolean =
        openedAgainSinceClose(packageName, closedApp, HidingForeground.foregroundResumedAt)

    /**
     * Whether [packageName] in front is not the app the user [closed], or has been opened again.
     *
     * A swipe out of recents does not always leave a pause behind, so the closed app can go on being named in front.
     * Hiding for it then hides the settings for an app that is not there, and restarting it reopens an app the user
     * just closed. It is acted for again once it is resumed after the close, or when the read is live ([resumedAt]
     * null) and so cannot be naming an app that has gone.
     */
    internal fun openedAgainSinceClose(
        packageName: String,
        closed: Pair<String, Long>?,
        resumedAt: Long?,
    ): Boolean = closed == null || closed.first != packageName || resumedAt == null || resumedAt > closed.second

    /**
     * Drops the close of the app the user closed once it is in front again.
     *
     * An app the user closed counts as gone even when the platform still names it the last app to come to the front: a
     * swipe out of recents does not always leave a pause behind it, and the watch would go on hiding for an app that is
     * not there. That is what DUMP is for, and it is the only reason it is asked for.
     *
     * And it stays gone after this hide ends. The pass that put the settings back also reset the time the exit records
     * are compared against, so on the next pass they no longer say the app was closed - and the same stale report would
     * hide everything again for an app that is not there. The close is kept until the app is opened again; see
     * [openedAgainSinceClose].
     */
    internal fun forgetCloseOnceReopened(foreground: String?) {
        val closed = closedApp ?: return
        if (
            foreground == closed.first &&
                openedAgainSinceClose(closed.first, closed, HidingForeground.foregroundResumedAt)
        ) {
            closedApp = null
        }
    }

    internal val managerStops = Hiding.ManagerStops()

    /**
     * Records that the user closed [packageName] since [sinceMillis], when they did, and answers when.
     *
     * Kept, so the app is neither hidden for nor restarted until it is opened again, and handed to the watch once, so
     * its restart marker goes.
     */
    internal fun recordClose(packageName: String, sinceMillis: Long): Long? {
        val closedAt = userCloseSince(packageName, sinceMillis) ?: return null
        val close = packageName to closedAt
        closedApp = close
        userClose = close
        return closedAt
    }
}
