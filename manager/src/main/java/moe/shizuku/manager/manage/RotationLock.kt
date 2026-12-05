package moe.shizuku.manager.manage

import androidx.core.content.edit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.runShellCommand

/**
 * The display lock behind the two forced rotation modes: `wm fixed-to-user-rotation enabled` plus a locked
 * `user_rotation` while the named app is in front, and the display as the user had it once it leaves.
 *
 * The display mode comes from `wm` and `settings` and is read back, so a lock that was accepted but not applied is not
 * recorded as held.
 */
object RotationLock {

    private const val PREF_BASE = "rotation_base"
    private const val PREF_APPLIED = "rotation_applied"
    private const val FIELD = "\u001f"

    /** Auto-rotate, user rotation, fixed-to-user and the user rotation mode. */
    private const val DISPLAY_FIELDS = 4

    private data class DisplayState(
        val autoRotate: String?,
        val userRotation: String?,
        val fixedToUser: String?,
        val userRotationMode: String?,
    )

    /** The forced mode currently holding the display, if any. */
    data class Applied(val packageName: String, val mode: RotationMode)

    private fun prefs() = ShizukuSettings.getPreferences()

    /**
     * Applies the lock for [foreground], or puts the display back when that app has no forced mode. Called from the
     * watch every pass, so it has to be cheap when nothing changed.
     */
    fun applyFor(foreground: String?) {
        val wanted =
            foreground
                ?.takeIf { RotationOverride.isEnabled() }
                ?.let { packageName ->
                    RotationOverride.modeFor(packageName).takeIf { it.forced }?.let { Applied(packageName, it) }
                }
        when {
            wanted == null -> restore()
            wanted != applied() && ShizukuStateMachine.isRunning() -> lock(wanted)
        }
    }

    private fun lock(wanted: Applied) {
        // The first lock records the display as the user had it. A base left in settings is
        // reused after a process restart: capturing the forced state as the base would make
        // restore put the phone back into the lock it was trying to remove.
        val hasBase = readBase() != null || readDisplayState()?.also(::saveBase) != null
        if (hasBase && applyLock(wanted.mode)) saveApplied(wanted)
    }

    /** The forced mode currently applied, for the notification and for the next pass. */
    fun applied(): Applied? {
        val raw = prefs().getString(PREF_APPLIED, null) ?: return null
        val packageName = raw.substringBefore('=')
        val mode = RotationMode.from(raw.substringAfter('=', ""))
        if (packageName.isEmpty() || !mode.forced) return null
        return Applied(packageName, mode)
    }

    /**
     * Puts the display back exactly as it was before the first lock.
     *
     * Safe to call every pass: with no saved base there is nothing to restore. The order is the one measured on the
     * device: fixed-to-user first, then the two settings, then the user rotation mode that was in force.
     */
    fun restore() {
        val base = readBase()
        if (base == null) {
            clearApplied()
            return
        }

        val commands =
            listOfNotNull(
                base.fixedToUser?.let { "wm fixed-to-user-rotation $it" },
                base.autoRotate?.let { "settings put system accelerometer_rotation $it" },
                base.userRotation?.let { "settings put system user_rotation $it" },
                base.userRotationMode?.let { "wm user-rotation $it" },
            )
        if (commands.isNotEmpty()) {
            // Without a shell the lock cannot be undone. Keeping the saved base is what lets
            // the next watch pass put the display back instead of forgetting what it replaced.
            if (!ShizukuStateMachine.isRunning()) return
            runShellCommand(commands.joinToString("; "))
        }

        clearBase()
        clearApplied()
    }

    private fun readDisplayState(): DisplayState? {
        val output =
            runShellCommand(
                "settings get system accelerometer_rotation; " +
                    "settings get system user_rotation; " +
                    "wm fixed-to-user-rotation; " +
                    "wm user-rotation"
            ) ?: return null

        val lines = output.lineSequence().map { it.trim() }.toList()
        return if (lines.size < DISPLAY_FIELDS) null else displayState(lines)
    }

    private fun applyLock(mode: RotationMode): Boolean {
        val rotation = mode.rotation
        runShellCommand(
            "settings put system accelerometer_rotation 0; " +
                "settings put system user_rotation $rotation; " +
                "wm fixed-to-user-rotation enabled; " +
                "wm user-rotation lock $rotation"
        )

        val state = readDisplayState() ?: return false
        return state.autoRotate == "0" &&
            state.userRotation == rotation.toString() &&
            state.fixedToUser == "enabled" &&
            state.userRotationMode == "lock $rotation"
    }

    /** The four fields, in the order [DisplayState] declares them. */
    private fun displayState(fields: List<String>): DisplayState {
        val (autoRotate, userRotation) = fields
        val (fixedToUser, userRotationMode) = fields.drop(2)
        return DisplayState(
            autoRotate = autoRotate.usable(),
            userRotation = userRotation.usable(),
            fixedToUser = fixedToUser.usable(),
            userRotationMode = userRotationMode.usable(),
        )
    }

    private fun saveBase(state: DisplayState) {
        val fields = listOf(state.autoRotate, state.userRotation, state.fixedToUser, state.userRotationMode)
        prefs().edit { putString(PREF_BASE, fields.joinToString(FIELD) { it ?: "" }) }
    }

    private fun readBase(): DisplayState? {
        val fields = prefs().getString(PREF_BASE, null)?.split(FIELD) ?: return null
        return if (fields.size == DISPLAY_FIELDS) displayState(fields) else null
    }

    private fun clearBase() {
        prefs().edit { remove(PREF_BASE) }
    }

    private fun saveApplied(applied: Applied) {
        prefs().edit { putString(PREF_APPLIED, "${applied.packageName}=${applied.mode.name}") }
    }

    private fun clearApplied() {
        prefs().edit { remove(PREF_APPLIED) }
    }

    /** `settings get` prints "null" for an unset key; that is not a value to write back. */
    private fun String?.usable(): String? = this?.takeIf { it.isNotBlank() && it != "null" }
}
