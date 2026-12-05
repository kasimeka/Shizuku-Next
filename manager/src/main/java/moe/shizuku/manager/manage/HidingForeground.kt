package moe.shizuku.manager.manage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.os.Process
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.utils.runShellCommand

/** Which app is in front, asked of the usage events where the platform will answer and of the shell where not. */
object HidingForeground {

    /**
     * Whether the platform will say which app is in front.
     *
     * The grant is an AppOp, so it cannot be asked for with a dialog and is not something the app can give itself: it
     * comes from the usage-access page in Settings, or from Shizuku once.
     */
    fun hasUsageAccess(): Boolean =
        runCatching {
                val appOps = ShizukuApplication.application.getSystemService(AppOpsManager::class.java) ?: return false
                val mode =
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        ShizukuApplication.application.packageName,
                    )
                mode == AppOpsManager.MODE_ALLOWED
            }
            .getOrDefault(false)

    /**
     * The app in the foreground, or null.
     *
     * Asked of the platform rather than the shell, and that difference is the whole reason hiding a debugging transport
     * can work at all. A shell read is the first thing to die when the setting being hidden is the one carrying the
     * shell - measured: with Shizuku over wireless debugging, hiding wireless debugging killed the server mid-write, so
     * the write that was supposed to put it back never ran. Usage events come from the platform, need nothing running,
     * and are answered while Shizuku is gone.
     *
     * Only the events since the last look are read, and the answer is remembered between calls, for a reason worth
     * stating: an app can be in front for longer than any window one could query, so a query that asked "what came to
     * the front in the last ten minutes" would decide nothing is in front exactly when the user has been sitting in the
     * banking app for eleven.
     *
     * [Foreground from the shell][foregroundFromShell] is kept for a device without the grant, where a watch that
     * cannot see is still better than no watch - and where the transport lists are refused for exactly this reason.
     */
    fun foregroundPackage(): String? = if (hasUsageAccess()) foregroundFromUsage() else foregroundFromShell()

    /**
     * The activity last resumed and not paused since, as far as the usage events say.
     *
     * The activity and not only the package, because an app moving between its own activities
     * - a splash handing over to its main screen, a translucent security check closing over it - can have the pause of
     *   the one it is leaving recorded after the resume of the one it is going to. Compared by package alone, that
     *   pause reads as the app leaving, and the watch puts the settings back while the app is still on screen.
     */
    internal data class TopActivity(
        val packageName: String,
        val className: String?,
        /**
         * When this activity was resumed, as a usage-event timestamp, or 0 when not known.
         *
         * Kept so a report can be told apart from a stale one: the top is remembered between passes, so after a
         * restart's force-stop the old top can still name the app until a newer event replaces it. See [openingSeen].
         */
        val resumedAt: Long = 0L,
    )

    /**
     * One usage event applied to what is in front.
     *
     * A pause clears the top only when it is the pause of the activity on top: a pause of another activity of the same
     * app is that app changing screens, not leaving. Where either side has no class name the package is all there is to
     * compare, which is the old behaviour.
     */
    internal fun foldForegroundEvent(
        top: TopActivity?,
        eventType: Int,
        packageName: String?,
        className: String?,
        timeStamp: Long = 0L,
    ): TopActivity? {
        if (packageName == null) return top
        return when (eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> TopActivity(packageName, className, timeStamp)
            // Nothing is in front while an app is on its way out, which is the state a
            // recents swipe and a return to the home screen both pass through.
            UsageEvents.Event.ACTIVITY_PAUSED ->
                when {
                    top == null || top.packageName != packageName -> top
                    top.className == null || className == null -> null
                    top.className == className -> null
                    else -> top
                }

            else -> top
        }
    }

    /**
     * Where the events have been folded up to for good, and what was in front at that point.
     *
     * The platform records usage events on a handler of its own, so an event can become readable a moment after its
     * timestamp. A query that started each time exactly where the last one ended would skip an event that arrived
     * late - its timestamp falls before the new start - and an app whose resume was skipped is an app the watch never
     * sees in front: the hold that opened it runs out and everything is put back while it is on screen. So the last
     * [EVENT_SETTLE_MILLIS] are read again on every pass, from the state before them, and only what is older than that
     * is taken as settled.
     */
    private var settledUntil = 0L

    private var settledTop: TopActivity? = null

    private var cachedForeground: String? = null

    /**
     * When the app the last foreground read named was resumed, or null when that read was live and has no event behind
     * it (the shell's answer, or nothing in front).
     */
    @Volatile
    internal var foregroundResumedAt: Long? = null
        private set

    private const val EVENT_SETTLE_MILLIS = 5_000L

    private fun foregroundFromUsage(): String? {
        val manager =
            ShizukuApplication.application.getSystemService(UsageStatsManager::class.java) ?: return cachedForeground

        val now = System.currentTimeMillis()
        // Ten minutes back the first time, only the unsettled window after that.
        val since = if (settledUntil == 0L) now - FIRST_LOOK_BACK_MILLIS else settledUntil
        val events = runCatching { manager.queryEvents(since, now) }.getOrNull() ?: return cachedForeground

        val settleBefore = now - EVENT_SETTLE_MILLIS
        val event = UsageEvents.Event()
        var top = settledTop
        var settled = settledTop
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            top =
                foldForegroundEvent(
                    top,
                    event.eventType,
                    event.packageName,
                    event.className,
                    event.timeStamp,
                )
            // Events come in time order, so this is the state at the settle line once the
            // events before it are through.
            if (event.timeStamp < settleBefore) settled = top
        }

        settledUntil = maxOf(since, settleBefore)
        settledTop = settled
        cachedForeground = top?.packageName
        foregroundResumedAt = top?.resumedAt?.takeIf { it > 0L }
        return cachedForeground
    }

    /**
     * The same question asked of the shell, for a device with no usage access.
     *
     * One dumpsys, filtered on the device so only the one line comes back over the binder: measured at about twenty
     * milliseconds, which is what makes a poll every second or so affordable.
     */
    private fun foregroundFromShell(): String? {
        // A live read: there is no event, so nothing to call stale.
        foregroundResumedAt = null
        val line =
            runShellCommand(
                "dumpsys activity activities 2>/dev/null | " + "grep -m1 -E 'topResumedActivity|mResumedActivity'"
            ) ?: return null

        // topResumedActivity=ActivityRecord{91967062 u0 com.example/.MainActivity t429}
        return FOREGROUND.find(line)?.groupValues?.get(1)
    }

    private const val FIRST_LOOK_BACK_MILLIS = 10 * 60 * 1000L

    private val FOREGROUND = Regex("""\bu\d+\s+([A-Za-z0-9_.]+)/""")
}
