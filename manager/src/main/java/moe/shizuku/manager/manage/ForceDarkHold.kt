package moe.shizuku.manager.manage

import androidx.core.content.edit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand

/**
 * The device-wide switches [ForceDark] holds on while a listed app is in front, and lets go of when it leaves.
 *
 * What is held is written down rather than kept in memory, so whichever process makes the next pass can let go.
 */
object ForceDarkHold {

    private const val TAG = "ForceDark"

    private const val PREF_SAVED_NIGHT_MODE = "force_dark_saved_night_mode"

    private fun prefs() = ShizukuSettings.getPreferences()

    /**
     * Every force-dark switch there is, as one shell line.
     *
     * The property is setprop and the rest are settings, and they are written in a single call: one round trip through
     * Shizuku instead of five, which matters because this runs on an app change and a switch that lands half a second
     * late is a switch that lands after the screen it was for has already drawn.
     */
    internal fun switches(on: Boolean): String {
        val value = if (on) "1" else "0"
        return "setprop debug.hwui.force_dark " +
            (if (on) "true" else "false") +
            "; " +
            "settings put global force_dark_mode_on $value; " +
            "settings put secure hwui_force_dark $value; " +
            "settings put secure aosp_force_dark_mode $value; " +
            "settings put secure op_force_dark_entire_world $value"
    }

    /**
     * What the night mode was before this feature touched it, or null when it has not.
     *
     * It has to be remembered rather than assumed, because the value to go back to is the user's, not "light": somebody
     * who keeps their phone dark all day and names one app to force dark should not have the phone come back light when
     * they close it.
     */
    private fun savedNightMode(): String? = prefs().getString(PREF_SAVED_NIGHT_MODE, null)?.takeIf { it.isNotBlank() }

    private fun hasSavedTheme(): Boolean = savedNightMode() != null

    /** `cmd uimode night` takes words where the setting stores numbers. */
    internal fun nightModeArgument(value: String): String =
        when (value.trim()) {
            "2" -> "yes"
            "1" -> "no"
            else -> "auto"
        }

    /**
     * Whether the switches are being held on, as far as this app is the one holding them.
     *
     * Written down rather than kept in memory, and that is the point: a watch process that was killed while the
     * switches were on comes back believing nothing is held, and the device would stay forced dark with nothing left
     * that thinks it has anything to put back. On disk, the next pass - in whichever process that is - reads it and
     * lets go.
     */
    private const val PREF_APPLIED = "force_dark_applied"

    fun isApplied(): Boolean = prefs().getBoolean(PREF_APPLIED, false)

    /**
     * One pass of the rule: the app in front decides.
     *
     * Derived from the foreground every time rather than tracked as state, so the device cannot be left forced dark by
     * a process that died in the middle of a switch - the next pass, in whichever process that is, finds no app on the
     * list in front and lets go.
     */
    fun applyFor(foreground: String?) {
        val wanted = ForceDark.hasWorkToDo() && foreground != null && foreground in ForceDark.apps()
        if (wanted == isApplied()) return
        apply(wanted)
    }

    private fun apply(on: Boolean) {
        val theme = if (ForceDark.usesSystemTheme()) systemTheme(on) else ""
        Diag.info(
            TAG,
            if (on) "forcing dark${if (ForceDark.usesSystemTheme()) " (and the system theme)" else ""}"
            else "letting go",
        )
        runShellCommand(switches(on) + theme)
        prefs().edit { putBoolean(PREF_APPLIED, on) }
    }

    /** The end of the command that takes the system theme dark, or puts it back. */
    private fun systemTheme(on: Boolean): String = if (on) holdTheme() else releaseTheme()

    private fun holdTheme(): String {
        // Read before writing, and only the first time: taking the theme on again while
        // it is already held would save "dark" as the value to go back to.
        if (!hasSavedTheme()) {
            val current = runShellCommand("settings get secure ui_night_mode")?.trim()
            if (!current.isNullOrBlank() && current != "null") {
                prefs().edit { putString(PREF_SAVED_NIGHT_MODE, current) }
            }
        }
        return "; cmd uimode night yes"
    }

    private fun releaseTheme(): String {
        val saved = savedNightMode() ?: return ""
        prefs().edit { remove(PREF_SAVED_NIGHT_MODE) }
        return "; cmd uimode night " + nightModeArgument(saved)
    }

    /**
     * Puts everything back.
     *
     * Only when this app is the one holding it: a watch that stopped while nothing was ever forced has no business
     * writing force-dark switches, and five settings rows for a feature nobody used is a mess somebody else has to
     * explain later.
     */
    fun restore() {
        if (!isApplied() && !hasSavedTheme()) return
        apply(false)
    }

    /**
     * Puts everything back whether or not this app set it - for the switch that turns the feature off, where the user
     * has just asked for exactly that.
     */
    fun restoreAlways() = apply(false)
}
