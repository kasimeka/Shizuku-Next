package moe.shizuku.manager.manage

import androidx.core.content.edit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand

/**
 * Dark for the apps that never got around to it, one app at a time.
 *
 * An app that does not implement a dark theme cannot be given one from outside - the theme is the app's own. What can
 * be done is what the apps that do this all do: hold a *device-wide* "force dark" switch on for exactly as long as the
 * app that needs it is in front, and let go when it leaves. That is the whole trick, and everything here is the
 * bookkeeping around it.
 *
 * There is no single switch to hold. The mechanism was never an API, so over the years every vendor and every one of
 * these apps grew its own copy of it, and which one answers depends on the device:
 *
 *     debug.hwui.force_dark            the platform's own, the property the developer option
 *                                      "override force-dark" sets. setprop needs the shell.
 *     global force_dark_mode_on        the setting DarkSwitch writes when the property is refused
 *     secure hwui_force_dark           Samsung's, the one One UI reads
 *     secure aosp_force_dark_mode      AOSP-shaped builds, and OxygenOS
 *     secure op_force_dark_entire_world  OxygenOS
 *
 * They are written together, all five, on every change: a device ignores the keys it does not know, and which of them a
 * given phone reads is not something this app can find out except by trying. Writing them costs one shell round trip.
 *
 * None of it does anything on a modern phone, and the screen says so rather than pretending: Force Dark is off by
 * default for apps targeting API 29 and up, and every Material theme turns it off explicitly, so on an Android 16
 * device the switches go on and the apps stay as they were. Measured here rather than assumed - the property on, a
 * fresh process, and the system's own Settings app rendering pixel-identical. What still works anywhere is the last
 * resort below, which is why it is offered at all.
 *
 * The last resort is not force dark at all: it is the system's own light/dark theme, switched to dark while the app is
 * in front and put back to whatever it was when it leaves. That darkens any app that implements a dark theme - which on
 * a modern phone is nearly all of them - at the cost of the whole phone going dark with it. It is off by default for
 * that reason.
 */
object ForceDark {

    private const val TAG = "ForceDark"

    private const val PREF_ENABLED = "force_dark_enabled"
    private const val PREF_APPS = "force_dark_apps"
    private const val PREF_SYSTEM_THEME = "force_dark_system_theme"

    private fun prefs() = ShizukuSettings.getPreferences()

    /** Whether the whole feature is switched on. */
    fun isEnabled(): Boolean = prefs().getBoolean(PREF_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs().edit { putBoolean(PREF_ENABLED, enabled) }
    }

    /** The apps to force dark while they are open. */
    fun apps(): Set<String> = prefs().getStringSet(PREF_APPS, emptySet()).orEmpty().toSet()

    fun setForced(packageName: String, forced: Boolean) {
        if (packageName.isBlank()) return
        val apps = if (forced) apps() + packageName else apps() - packageName
        prefs().edit { putStringSet(PREF_APPS, apps) }
    }

    /** Whether the feature is on and names an app - the only state a watch has anything to do in. */
    fun hasWorkToDo(): Boolean = isEnabled() && apps().isNotEmpty()

    /**
     * Whether the system's own theme is used as a last resort.
     *
     * Kept apart from the rest because it is not the same bargain: the switches above change only how unthemed apps are
     * drawn, and this changes the whole phone.
     */
    fun usesSystemTheme(): Boolean = prefs().getBoolean(PREF_SYSTEM_THEME, false)

    fun setUsesSystemTheme(on: Boolean) {
        prefs().edit { putBoolean(PREF_SYSTEM_THEME, on) }
    }

    /**
     * Restarts an app, so the switches it read at start-up are read again.
     *
     * This is what makes the feature usable rather than a puzzle: the switches are read when an app starts, so an app
     * that is already running keeps whatever it found, and the difference between "force dark works" and "force dark
     * does nothing" from the user's seat is whether anything told them to reopen the app. They are on this screen
     * toggling apps, and the app being toggled is behind it rather than in front, so it can be closed out from under
     * them without anything visible happening.
     */
    fun restart(packageName: String) {
        if (packageName.isBlank()) return
        runShellCommand("am force-stop $packageName")
        Diag.info(TAG, "restarted $packageName so it picks the switches up")
    }
}
