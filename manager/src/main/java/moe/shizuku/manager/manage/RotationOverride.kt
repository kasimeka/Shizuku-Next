package moe.shizuku.manager.manage

import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.edit
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.runShellCommand

/** What an app's rotation should do while it is in front. */
enum class RotationMode(
    @param:StringRes val labelRes: Int,
    @param:StringRes val noteRes: Int,
    /** Portrait and Landscape take over the display; Auto only sets the compat override. */
    val forced: Boolean = false,
    /** Surface rotation used for the two forced modes. */
    val rotation: Int = -1,
) {
    OFF(
        R.string.off,
        R.string.rotation_mode_off_note,
    ),
    AUTO(
        R.string.rotation_mode_auto,
        R.string.rotation_mode_auto_note,
    ),
    PORTRAIT(
        R.string.rotation_mode_portrait,
        R.string.rotation_mode_portrait_note,
        forced = true,
        rotation = 0,
    ),
    LANDSCAPE(
        R.string.rotation_mode_landscape,
        R.string.rotation_mode_landscape_note,
        forced = true,
        rotation = 1,
    );

    companion object {
        fun from(value: String?): RotationMode = entries.firstOrNull { it.name == value } ?: OFF
    }
}

/**
 * Per-app rotation, with a compat change for Auto and a temporary display lock for the two forced modes.
 *
 * Auto is the change from issue #210: `OVERRIDE_ANY_ORIENTATION_TO_USER`. It only works where the platform applies that
 * override, and an app targeting Android 16 can keep requesting its own orientation, which is exactly what the 1.1.1.1
 * app does. Portrait and Landscape therefore do the thing AppRotate does: `wm fixed-to-user-rotation enabled` plus a
 * locked `user_rotation`, restored when the app leaves. The display is shared, so the lock only lasts while the named
 * app is in front; the watcher applies and restores it.
 *
 * Everything written here is read back. The compat state comes from `dumpsys platform_compat`, and the display mode
 * comes from `wm` and `settings`, so a command that was accepted but not applied does not leave a row claiming it
 * worked.
 */
object RotationOverride {

    private const val CHANGE = "OVERRIDE_ANY_ORIENTATION_TO_USER"
    private const val PREF_MODES = "rotation_modes"
    private const val PREF_ENABLED = "rotation_enabled"

    private fun prefs() = ShizukuSettings.getPreferences()

    /** The forced display lock arrived with Android 16's rotation behaviour. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

    /**
     * Whether the per-app rules are being applied. The modes stay saved while this is off, so switching it back on
     * restores the list exactly as it was.
     */
    fun isEnabled(): Boolean = prefs().getBoolean(PREF_ENABLED, true)

    /** Every app with a mode other than Off. */
    fun modes(): Map<String, RotationMode> =
        prefs()
            .getStringSet(PREF_MODES, emptySet())
            .orEmpty()
            .mapNotNull { entry ->
                val packageName = entry.substringBefore('=')
                val mode = RotationMode.from(entry.substringAfter('=', ""))
                packageName.takeIf { it.isNotEmpty() && mode != RotationMode.OFF }?.let { it to mode }
            }
            .toMap()

    fun modeFor(packageName: String): RotationMode = modes()[packageName] ?: RotationMode.OFF

    fun hasWorkToDo(): Boolean = isEnabled() && modes().isNotEmpty()

    fun hasForceWork(): Boolean = isEnabled() && modes().values.any { it.forced }

    /**
     * Turns the whole feature on or off.
     *
     * Off restores any display lock and removes the compat override from the Auto apps. On puts the override back; the
     * watch applies the forced modes on its next pass. The saved modes are never touched, which is what lets the switch
     * be flipped back without rebuilding the list.
     */
    fun setEnabled(enabled: Boolean): Boolean {
        if (!isSupported() || !ShizukuStateMachine.isRunning()) return false

        prefs().edit { putBoolean(PREF_ENABLED, enabled) }
        val autos = modes().filterValues { it == RotationMode.AUTO }.keys
        if (!enabled) RotationLock.restore()
        return autos.map { setCompat(it, enabled) }.all { it }
    }

    /**
     * Saves one app's mode and applies the compat half.
     *
     * Forced modes deliberately leave the compat change alone: it does not affect an app that targets Android 16, and
     * the display lock is what makes those modes work. Auto is the one mode that depends on the compat change, so it is
     * the one that fails if the change cannot be enabled.
     */
    fun setMode(packageName: String, mode: RotationMode): Boolean {
        if (!isSupported() || !isEnabled()) return false

        if (mode == RotationMode.AUTO && !setCompat(packageName, true)) return false
        if (mode == RotationMode.OFF && !setCompat(packageName, false)) return false

        val others =
            prefs().getStringSet(PREF_MODES, emptySet()).orEmpty().filterNot {
                it.substringBefore('=') == packageName
            }
        val entries = if (mode == RotationMode.OFF) others else others + "$packageName=${mode.name}"
        prefs().edit { putStringSet(PREF_MODES, entries.toSet()) }
        return modeFor(packageName) == mode
    }

    // ---- compat ------------------------------------------------------------------

    private fun setCompat(packageName: String, enabled: Boolean): Boolean {
        if (!ShizukuStateMachine.isRunning()) return false

        val current = isEnabled(packageName) ?: return false
        if (current == enabled) return true

        val verb = if (enabled) "enable" else "disable"
        runShellCommand("am compat $verb $CHANGE $packageName")
        return isEnabled(packageName) == enabled
    }

    /** Whether [packageName] holds the override, or null when there is no shell to ask. */
    private fun isEnabled(packageName: String): Boolean? {
        val dump = runShellCommand("dumpsys platform_compat") ?: return null
        return packageName in parse(dump)
    }

    /**
     * The packages marked true in the change's `packageOverrides` map.
     *
     * One line of the dump carries the whole map, for example `... packageOverrides={com.example=true};
     * rawOverrides=...`. A package explicitly set to false is present but not enabled, and an absent package is at the
     * platform default.
     */
    private fun parse(dump: String?): Set<String> {
        val line = dump?.lineSequence()?.firstOrNull { it.contains("name=$CHANGE") } ?: return emptySet()

        val overrides = line.substringAfter("packageOverrides={", "").substringBefore("}", "")

        if (overrides.isBlank()) return emptySet()

        return overrides
            .split(',')
            .mapNotNull { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                name.takeIf { it.isNotEmpty() && value == "true" }
            }
            .toSet()
    }
}
