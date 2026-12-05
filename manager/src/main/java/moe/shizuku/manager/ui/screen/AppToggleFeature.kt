package moe.shizuku.manager.ui.screen

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.ui.graphics.vector.ImageVector
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.Signal

/**
 * One switch per app, over one state, with the filters that make such a list usable: everything, what is blocked, and
 * what is not.
 *
 * The two features that use it differ only in where that state lives. Autostart is an app op, and the platform will
 * hand over every app in it in a single command. The firewall's deny bit cannot be asked for in bulk - the command
 * takes one package, and six hundred round trips is not a screen anyone waits for - so that list keeps its own record
 * and says so, which is what a firewall without root does, and why the app's own page reads the truth from the platform
 * instead.
 *
 * A row is the row the Apps tab uses, a card per app with its icon and its switch, because this is the same kind of
 * list asking a different question.
 */
enum class AppToggleFeature(
    @param:StringRes val titleRes: Int,
    val icon: ImageVector,
    /** The setting this list hides, or null for the two lists that are about an app op. */
    val signal: Signal? = null,
) {
    FIREWALL(R.string.firewall, Icons.Outlined.Shield),
    AUTOSTART(R.string.tab_autostart, Icons.Outlined.RestartAlt),
    HIDE_DEVELOPER_OPTIONS(
        R.string.hide_developer_options,
        Icons.Outlined.DeveloperMode,
        Signal.DEVELOPER_OPTIONS,
    ),
    HIDE_USB_DEBUGGING(
        R.string.hide_usb_debugging,
        Icons.Outlined.Usb,
        Signal.USB_DEBUGGING,
    ),
    HIDE_WIRELESS_DEBUGGING(
        R.string.hide_wireless_debugging,
        Icons.Outlined.WifiOff,
        Signal.WIRELESS_DEBUGGING,
    ),
    HIDE_ACCESSIBILITY(
        R.string.tab_hide_accessibility,
        Icons.Outlined.AccessibilityNew,
        Signal.ACCESSIBILITY,
    ),
    HIDE_PRIVATE_DNS(
        R.string.tab_hide_private_dns,
        Icons.Outlined.Dns,
        Signal.PRIVATE_DNS,
    ),
    HIDE_VPN(
        R.string.tab_hide_vpn,
        Icons.Outlined.VpnKey,
        Signal.VPN,
    );

    /** The op behind Autostart. The firewall's bit is not an app op at all, so nothing reads this for it. */
    val op: String
        get() = "RUN_ANY_IN_BACKGROUND"

    /** What the count under the title is called: the hiding lists count apps, not blocked ones. */
    @get:StringRes
    val countRes: Int
        get() = if (signal != null) R.string.hiding_hidden_count else R.string.labs_blocked_count

    @get:StringRes
    val emptyRes: Int
        get() = if (signal != null) R.string.hiding_filter_empty else R.string.labs_blocked_empty

    @get:StringRes
    val onLabelRes: Int
        get() = if (signal != null) R.string.hidden else R.string.labs_filter_blocked

    @get:StringRes
    val offLabelRes: Int
        get() = if (signal != null) R.string.hiding_filter_shown else R.string.allowed

    /** Whether the list cannot do anything at all without the shell. */
    val needsShell: Boolean
        get() = signal != null || this == AUTOSTART
}
