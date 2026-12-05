package moe.shizuku.manager.ui.screen

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.home.isAccessibilityEnabled
import moe.shizuku.manager.manage.HidingGrants
import moe.shizuku.manager.start.PhantomProcessKiller
import moe.shizuku.manager.start.hasPermission
import moe.shizuku.manager.start.isPermissionPermanentlyDenied
import moe.shizuku.manager.start.localHotspotPermission
import moe.shizuku.manager.start.localNetworkPermission
import moe.shizuku.manager.start.openAppSettings
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import rikka.core.util.ClipboardUtils

// Inlined, so it is the same string on every release; it is only asked for where [notificationsAllowed] says the
// release has it, which lint cannot follow through the row's action.
@SuppressLint("InlinedApi") internal const val NOTIFICATIONS_PERMISSION = android.Manifest.permission.POST_NOTIFICATIONS

/** Notifications need no permission before Android 13, so there they are allowed and nothing is asked. */
internal fun Context.notificationsAllowed(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasPermission(NOTIFICATIONS_PERMISSION)

/**
 * Everything this app is not allowed to do until the user (or adb) says so, and whether each one is currently allowed.
 *
 * Kept in one place because the states are spread across three different mechanisms runtime permissions, an adb-only
 * permission, and the battery whitelist and the app used to ask for them at the moment they were needed, from whatever
 * screen happened to trigger it. The battery row moved here from settings for the same reason: it is the same question.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current

    // Android 16 reports the hotspot through the nearby-devices row; Android 13 to 15 have no
    // local-network permission and Android 17 separates the two. The hotspot exists for the
    // no-network start, which stays available on every version.
    val hotspotPermission = localHotspotPermission()?.takeIf { it != localNetworkPermission() }
    var grants by remember { mutableStateOf(readGrants(context, hotspotPermission)) }

    fun refresh() {
        grants = readGrants(context, hotspotPermission)
    }

    // Which permission the request on screen is for, so the answer can be attributed to it,
    // and which ones this session has learned the system will no longer ask about.
    var askedPermission by remember { mutableStateOf<String?>(null) }
    var stuckPermissions by remember { mutableStateOf(emptySet<String>()) }
    // The two grants below are shell commands rather than dialogs, so they are run from a
    // coroutine rather than through the permission launcher.
    val scope = rememberCoroutineScope()

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val asked = askedPermission
            askedPermission = null
            // A denial with no rationale left means the system will never show the dialog for
            // this permission again: sending them to app settings is the only way forward, and
            // the row below remembers it so the button stops offering a request that can't
            // appear.
            if (!granted && asked != null && context.isPermissionPermanentlyDenied(asked)) {
                stuckPermissions = stuckPermissions + asked
                Toast.makeText(context, resources.getString(R.string.permissions_open_settings_hint), Toast.LENGTH_LONG)
                    .show()
                context.openAppSettings()
            }
            refresh()
        }

    fun askFor(permission: String, action: () -> Unit) {
        if (permission in stuckPermissions) {
            context.openAppSettings()
        } else {
            askedPermission = permission
            action()
        }
    }

    LaunchedEffect(Unit) { refresh() }
    // Coming back from the system's own screens (accessibility, battery) changes these.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val writeSecureSettingsCommand =
        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_permissions)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                item {
                    RuntimePermissionRow(
                        icon = Icons.Rounded.Notifications,
                        headline = R.string.permissions_notifications,
                        reason = R.string.permissions_notifications_summary,
                        granted = grants.notifications,
                        stuck = NOTIFICATIONS_PERMISSION in stuckPermissions,
                        onAction = {
                            askFor(NOTIFICATIONS_PERMISSION) { permissionLauncher.launch(NOTIFICATIONS_PERMISSION) }
                        },
                    )
                }

                // Android 13 to 15 have no local-network permission; their nearby-devices grant
                // is the hotspot row below instead.
                val discoveryPermission = localNetworkPermission()
                if (discoveryPermission != null) {
                    item {
                        RuntimePermissionRow(
                            icon = Icons.Rounded.Wifi,
                            headline = R.string.permissions_nearby,
                            reason = R.string.permissions_nearby_summary,
                            granted = grants.localNetwork,
                            stuck = discoveryPermission in stuckPermissions,
                            onAction = {
                                askFor(discoveryPermission) { permissionLauncher.launch(discoveryPermission) }
                            },
                        )
                    }
                }

                val permission = hotspotPermission
                if (permission != null) {
                    item {
                        RuntimePermissionRow(
                            icon = Icons.Rounded.Wifi,
                            headline = R.string.permissions_hotspot,
                            reason = R.string.permissions_hotspot_summary,
                            granted = grants.hotspot,
                            stuck = permission in stuckPermissions,
                            onAction = {
                                askFor(permission) { permissionLauncher.launch(permission) }
                            },
                        )
                    }
                }

                item {
                    PermissionRow(
                        icon = Icons.Rounded.AdminPanelSettings,
                        headline = stringResource(R.string.permissions_write_secure_settings),
                        reason = stringResource(R.string.permissions_write_secure_settings_summary),
                        granted = grants.writeSecureSettings,
                        // There is no dialog for this one: only adb can grant it, so the action
                        // copies the command to run.
                        actionLabel = stringResource(R.string.copy),
                        onAction = { copyCommand(context, writeSecureSettingsCommand) },
                    )
                }

                // The two the hiding lists need, which have no dialog between them: both are
                // commands, and Shizuku is the one that can run them. The usage access row keeps
                // Android's own page as the way round a device with no running server, because that
                // page is what somebody without Shizuku would use anyway. Read app exit reasons has
                // no such page, so its fallback is the command itself, copied.
                item {
                    PermissionRow(
                        icon = Icons.Rounded.Lock,
                        headline = stringResource(R.string.permissions_usage_access),
                        reason = stringResource(R.string.permissions_usage_access_summary),
                        granted = grants.usageAccess,
                        actionLabel = stringResource(R.string.allow),
                        onAction = {
                            scope.launch {
                                withContext(Dispatchers.IO) { HidingGrants.ensure() }
                                refresh()
                                if (!HidingGrants.usageAccess()) {
                                    SettingsPage.UsageAccess.launch(context)
                                }
                            }
                        },
                    )
                }

                item {
                    PermissionRow(
                        icon = Icons.Rounded.Info,
                        headline = stringResource(R.string.permissions_dump),
                        reason = stringResource(R.string.permissions_dump_summary),
                        granted = grants.dump,
                        actionLabel = stringResource(R.string.allow),
                        onAction = {
                            scope.launch {
                                withContext(Dispatchers.IO) { HidingGrants.ensure() }
                                grants = grants.copy(dump = HidingGrants.dump())
                                if (!HidingGrants.dump()) {
                                    copyCommand(
                                        context,
                                        "adb shell pm grant ${context.packageName} android.permission.DUMP",
                                    )
                                }
                            }
                        },
                    )
                }

                item {
                    PermissionRow(
                        icon = Icons.Rounded.Visibility,
                        headline = stringResource(R.string.permissions_accessibility),
                        reason = stringResource(R.string.permissions_accessibility_summary),
                        granted = grants.accessibility,
                        actionLabel = stringResource(R.string.enable),
                        onAction = { SettingsPage.Accessibility.launch(context) },
                    )
                }

                item {
                    PermissionRow(
                        icon = Icons.Rounded.BatterySaver,
                        headline = stringResource(R.string.battery_optimization),
                        reason = stringResource(R.string.permissions_battery_summary),
                        granted = grants.batteryIgnored,
                        actionLabel = stringResource(R.string.snackbar_action_fix),
                        onAction = {
                            SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context) {
                                refresh()
                            }
                        },
                    )
                }

                // Last, and the only row here that changes the *device* rather than asking for
                // something on this app - see [PhantomProcessKiller]. Both directions are offered:
                // a global setting nobody can put back is one somebody will regret, and the way back
                // is what makes saying yes a decision rather than a trap.
                item { PhantomRow(granted = grants.processesSurvive, refresh = ::refresh) }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = 16.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** Whether each row on the page is allowed, read in one go. */
private data class Grants(
    val notifications: Boolean,
    val writeSecureSettings: Boolean,
    val batteryIgnored: Boolean,
    val accessibility: Boolean,
    val localNetwork: Boolean,
    val hotspot: Boolean,
    val usageAccess: Boolean,
    val dump: Boolean,
    // The one row on this page that is this app's own change to the device rather than a
    // permission the platform holds: the process monitor is on until somebody turns it off.
    val processesSurvive: Boolean,
)

/** A permission a release does not have is one there is nothing to ask for. */
private fun Context.hasOptionalPermission(permission: String?): Boolean =
    permission == null || hasPermission(permission)

private fun readGrants(context: Context, hotspotPermission: String?): Grants =
    Grants(
        notifications = context.notificationsAllowed(),
        writeSecureSettings = context.hasPermission(WRITE_SECURE_SETTINGS),
        batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context),
        accessibility = context.isAccessibilityEnabled(),
        localNetwork = context.hasOptionalPermission(localNetworkPermission()),
        hotspot = context.hasOptionalPermission(hotspotPermission),
        usageAccess = HidingGrants.usageAccess(),
        dump = HidingGrants.dump(),
        processesSurvive = PhantomProcessKiller.isMonitorDisabled(context),
    )

/** A runtime permission's row, which sends somebody to settings once the system will no longer ask. */
@Composable
private fun RuntimePermissionRow(
    icon: ImageVector,
    @StringRes headline: Int,
    @StringRes reason: Int,
    granted: Boolean,
    stuck: Boolean,
    onAction: () -> Unit,
) {
    PermissionRow(
        icon = icon,
        headline = stringResource(headline),
        reason = stringResource(reason),
        granted = granted,
        actionLabel = stringResource(if (stuck) R.string.settings else R.string.allow),
        onAction = onAction,
    )
}

/**
 * Last, and the only row here that changes the *device* rather than asking for something on this app - see
 * [PhantomProcessKiller]. Both directions are offered: a global setting nobody can put back is one somebody will
 * regret, and the way back is what makes saying yes a decision rather than a trap.
 */
@Composable
private fun PhantomRow(granted: Boolean, refresh: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    fun change(change: (Context) -> Boolean) {
        scope.launch {
            val changed = withContext(Dispatchers.IO) { change(context) }
            refresh()
            if (!changed) {
                Toast.makeText(context, resources.getString(R.string.permissions_phantom_failed), Toast.LENGTH_LONG)
                    .show()
            }
        }
    }
    PermissionRow(
        icon = Icons.Rounded.Memory,
        headline = stringResource(R.string.permissions_phantom),
        reason = stringResource(R.string.permissions_phantom_summary),
        granted = granted,
        actionLabel = stringResource(R.string.allow),
        onAction = { change(PhantomProcessKiller::disable) },
        revertLabel = stringResource(R.string.deny),
        onRevert = { change(PhantomProcessKiller::restore) },
    )
}

/** Puts an adb command on the clipboard, for a grant only a computer can make. */
private fun copyCommand(context: Context, command: String) {
    if (ClipboardUtils.put(context, command)) {
        Toast.makeText(context, context.getString(R.string.toast_copied_to_clipboard), Toast.LENGTH_SHORT).show()
    }
}

/**
 * One required permission: what it is for, whether it is allowed, and how to change that.
 *
 * Laid out by hand rather than with a list item, because these reasons run to several lines and a list item puts its
 * trailing content at the top of a tall row the state ended up level with the headline while the text carried on below
 * it, which read as a label for the paragraph rather than the answer for the row.
 */
@Composable
internal fun PermissionRow(
    icon: ImageVector,
    headline: String,
    reason: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    // The way back, for the one row whose "granted" is a change to the device rather than a
    // permission the platform holds. Null everywhere else: a permission that has been given is
    // given, and a button offering to take it back would be an offer that cannot be kept.
    revertLabel: String? = null,
    onRevert: (() -> Unit)? = null,
) {
    SegmentedCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The icon-led badge the KernelSU-style cards use: the icon in a tinted rounded
            // square, so a page of these can be told apart before any of the text is read.
            Box(
                modifier =
                    Modifier.size(40.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(headline, style = MaterialTheme.typography.bodyLarge)
                Text(
                    reason,
                    // A step down from the headline and no more: these are one-line
                    // reminders, and at body size they read as paragraphs to work through.
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            // A tick is enough for "this one is fine": the word beside it only added
            // width to every row on the page.
            if (granted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.allowed),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    if (revertLabel != null && onRevert != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        PillButtonQuiet(onClick = onRevert) { Text(revertLabel) }
                    }
                }
            } else {
                PillButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
