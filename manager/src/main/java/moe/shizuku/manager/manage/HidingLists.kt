package moe.shizuku.manager.manage

import androidx.core.content.edit
import moe.shizuku.manager.ShizukuSettings

/**
 * The hiding lists as settings: which apps each signal is hidden for, which modes are switched on, and whether hiding
 * is suspended. [Hiding] is what applies them.
 */
object HidingLists {

    private const val PREF_PREFIX_APPS = "hiding_apps_"

    private const val PREF_PAUSED = "hiding_paused"

    private const val PREF_DISABLED = "hiding_disabled_signals"

    private fun appsPref(signal: Signal) = "$PREF_PREFIX_APPS${signal.name}"

    /** The apps this signal is hidden for. */
    fun appsFor(signal: Signal): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(appsPref(signal), emptySet()).orEmpty().toSet()

    /** Whether any signal has an app on its list. */
    fun hasAnyApp(): Boolean = Signal.entries.any { appsFor(it).isNotEmpty() }

    /**
     * Whether any list is both switched on and has an app on it - which is when there is something for the watch to do
     * at all.
     *
     * Separate from [hasAnyApp] because a list can be kept while its mode is off: the names of the apps that object are
     * worth keeping, and somebody may want them kept while the hiding itself is turned off for a while. Nothing should
     * be watching in that state, and the notification that says hiding is on should not be there either.
     */
    fun hasWorkToDo(): Boolean = Signal.entries.any { isSignalEnabled(it) && appsFor(it).isNotEmpty() }

    /**
     * Whether hiding is doing anything: a mode is switched on, it names an app, and nobody has suspended it.
     *
     * Asked of the rule rather than of the process, and the difference is another feature entirely: the watch also runs
     * for force dark, which hides nothing, and it runs for a list a mode has been switched off around, which hides
     * nothing either. The home screen's notice is about this question and not that one.
     */
    fun isActive(): Boolean = hasWorkToDo() && !isPaused()

    /**
     * Whether a whole mode is switched on.
     *
     * Off is stored rather than on, so that a list that existed before this switch did is on by default and nothing has
     * to be migrated: only somebody who turns a mode off has a record.
     */
    fun isSignalEnabled(signal: Signal): Boolean = signal.name !in disabledSignals()

    fun setSignalEnabled(signal: Signal, enabled: Boolean) {
        val disabled = if (enabled) disabledSignals() - signal.name else disabledSignals() + signal.name
        ShizukuSettings.getPreferences().edit { putStringSet(PREF_DISABLED, disabled) }
    }

    private fun disabledSignals(): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(PREF_DISABLED, emptySet()).orEmpty().toSet()

    /**
     * Whether hiding is suspended.
     *
     * This is what the notification's Restore leaves behind, and it exists because the list is a rule about an app and
     * not about this moment: a user who asks for their settings back while the app is still open means now, and a watch
     * that put them back within the second would be obeying the rule and ignoring the person.
     */
    fun isPaused(): Boolean = ShizukuSettings.getPreferences().getBoolean(PREF_PAUSED, false)

    fun setPaused(paused: Boolean) {
        ShizukuSettings.getPreferences().edit { putBoolean(PREF_PAUSED, paused) }
    }

    /**
     * Puts one app on or off a signal's list.
     *
     * Membership is a rule, so it is written down whether or not the setting is hidden at this moment: whether it
     * should be hidden is a question only the foreground can answer.
     */
    fun setOnList(signal: Signal, packageName: String, listed: Boolean): Boolean {
        val apps = if (listed) appsFor(signal) + packageName else appsFor(signal) - packageName
        ShizukuSettings.getPreferences().edit { putStringSet(appsPref(signal), apps) }
        // Changing a list is asking for the rule to run, so it also ends a suspension.
        setPaused(false)
        return appsFor(signal).contains(packageName) == listed
    }
}
