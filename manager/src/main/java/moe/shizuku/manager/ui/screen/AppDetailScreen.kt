@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.files.AppDataArchive
import moe.shizuku.manager.files.FileOperations
import moe.shizuku.manager.manage.AppDetail
import moe.shizuku.manager.manage.AppFirewall
import moe.shizuku.manager.manage.AppOp
import moe.shizuku.manager.manage.AppOps
import moe.shizuku.manager.manage.AppPermission
import moe.shizuku.manager.manage.OpMode
import moe.shizuku.manager.manage.PackageTools
import moe.shizuku.manager.manage.PermissionKind
import moe.shizuku.manager.manage.RotationMode
import moe.shizuku.manager.manage.RotationOverride
import moe.shizuku.manager.manage.StandbyBucket
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppStatusLabels
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChipEmphasis
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedColumnScope
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.StatusChip
import moe.shizuku.manager.ui.component.WatchDialogPanel
import moe.shizuku.manager.ui.component.statusChipMinWidth
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.ShizukuStateMachine

/** A destructive action waiting for a yes. */
private class PendingConfirm(
    @param:StringRes val title: Int,
    @param:StringRes val message: Int,
    val name: String,
    @param:StringRes val done: Int,
    val action: () -> Boolean,
)

/** An app-data archive being written or unpacked, with the last thing it touched. */
private data class DataJob(
    val export: Boolean,
    val progress: FileOperations.Progress?,
)

/** The mime types an app-data archive may arrive as from a document picker. */
private val ArchiveMimeTypes =
    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")

/** One app as the screen last read it, and whatever the screen is in the middle of doing to it. */
@Stable
private class AppDetailState(
    private val context: Context,
    private val scope: CoroutineScope,
    val packageName: String,
    private val onChanged: () -> Unit,
) {
    val snackbarHostState = SnackbarHostState()
    var detail by mutableStateOf<AppDetail?>(null)
    var loading by mutableStateOf(true)
    var version by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var confirmGrant by mutableStateOf<AppPermission?>(null)
    var opPicker by mutableStateOf<AppOp?>(null)
    var rotationPicker by mutableStateOf(false)
    var bucketPicker by mutableStateOf(false)
    var confirm by mutableStateOf<PendingConfirm?>(null)
    var pendingImport by mutableStateOf<Uri?>(null)
    var dataJob by mutableStateOf<DataJob?>(null)
    var cancelData by mutableStateOf(false)

    suspend fun load() {
        loading = detail == null
        detail = withContext(Dispatchers.IO) { PackageTools.loadDetail(context, packageName) }
        loading = false
    }

    private fun report(ok: Boolean, @StringRes success: Int) {
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(if (ok) success else R.string.app_action_failed))
        }
    }

    /**
     * Runs something that changes the device, then re-reads the app: the screen shows the state the platform reports
     * afterwards rather than the state we asked for.
     */
    fun runAction(@StringRes done: Int, block: (Context) -> Boolean) {
        scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) { runCatching { block(context) }.getOrDefault(false) }
            busy = false
            version++
            onChanged()
            report(ok, done)
        }
    }

    fun changePermission(permission: AppPermission, grant: Boolean) {
        runAction(if (grant) R.string.app_permission_granted else R.string.app_permission_revoked) {
            PackageTools.setPermission(it, packageName, permission.name, grant)
        }
    }

    /** Saves the mode, then makes sure the foreground watch is running or stopped to match it. */
    fun changeRotationMode(mode: RotationMode) {
        scope.launch {
            busy = true
            val changed =
                withContext(Dispatchers.IO) {
                    runCatching { RotationOverride.setMode(packageName, mode) }.getOrDefault(false)
                }
            withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
            busy = false
            version++
            onChanged()
            report(changed, R.string.app_rotation_changed)
        }
    }

    /** Asks for something to disable, clear or uninstall, which the person confirms first. */
    fun ask(@StringRes message: Int, @StringRes done: Int, action: (Context) -> Boolean) {
        confirm =
            PendingConfirm(
                title = R.string.are_you_sure,
                message = message,
                name = detail?.label ?: packageName,
                done = done,
            ) {
                action(context)
            }
    }

    /**
     * Runs one archive out of the way of the screen, and reports the result in the snackbar.
     *
     * The progress is kept in state rather than in a local: a large OBB takes long enough that the dialog has to be
     * redrawn while the bytes are moving. The cancel flag is read by the archive code between chunks, so cancelling
     * stops at a safe boundary rather than killing the coroutine in the middle of a zip entry.
     */
    fun startDataJob(export: Boolean, uri: Uri) {
        if (busy) return
        busy = true
        cancelData = false
        dataJob = DataJob(export, null)
        scope.launch {
            val onProgress = { progress: FileOperations.Progress -> dataJob = dataJob?.copy(progress = progress) }
            val outcome =
                if (export) {
                    AppDataArchive.export(
                        context,
                        packageName,
                        uri,
                        onProgress = onProgress,
                        cancelled = { cancelData },
                    )
                } else {
                    AppDataArchive.import(
                        context,
                        packageName,
                        uri,
                        onProgress = onProgress,
                        cancelled = { cancelData },
                    )
                }
            busy = false
            dataJob = null
            cancelData = false

            val message =
                when (outcome) {
                    is AppDataArchive.Outcome.Done ->
                        context.getString(if (export) R.string.app_data_exported else R.string.app_data_imported)
                    is AppDataArchive.Outcome.Failed ->
                        context.getString(
                            if (export) R.string.app_data_export_failed else R.string.app_data_import_failed,
                            outcome.message,
                        )
                    AppDataArchive.Outcome.Cancelled -> context.getString(R.string.app_data_cancelled)
                }
            snackbarHostState.showSnackbar(message)
        }
    }

    /** Asks where to write the archive, once it is known there is anything to put in it. */
    fun beginExport(launch: (fileName: String) -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            val sections = withContext(Dispatchers.IO) { AppDataArchive.availableSections(packageName) }
            busy = false
            if (sections.isEmpty()) {
                snackbarHostState.showSnackbar(context.getString(R.string.app_data_none))
            } else {
                launch(AppDataArchive.fileName(packageName))
            }
        }
    }
}

/**
 * One app, and everything about it that normally needs a computer: its system permissions, the app ops the platform
 * runs on, whether it is running, and its battery policy.
 *
 * Every row that changes something says so honestly when it cannot: rows are dimmed while Shizuku is stopped,
 * permissions the platform will not let adb change are read-only, and a change that did not take is reported instead of
 * being shown as done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(
    packageName: String,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnChanged by rememberUpdatedState(onChanged)
    val state = remember(packageName) { AppDetailState(context, scope, packageName) { currentOnChanged() } }

    LaunchedEffect(state, state.version) { state.load() }

    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) state.startDataJob(export = true, uri)
        }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) state.pendingImport = uri
        }

    val loaded = state.detail
    // The dialogs live outside the content column, so the label they show is resolved here
    // rather than from the non-null copy below.
    val label = loaded?.label ?: packageName

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(label, maxLines = 1) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
            },
            actions = {
                // The platform's own page for the app: everything this screen deliberately
                // does not carry notification settings, storage, the uninstall button,
                // granted-at-install permissions. Away from a removed app it is the
                // fastest way to anything the app itself owns.
                if (loaded?.uninstalled != true) {
                    IconButton(onClick = { openAppInfo(context, packageName) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.app_info),
                        )
                    }
                }
            },
        )

        if (loaded == null) {
            CenteredMessage {
                if (state.loading) {
                    LoadingIndicator()
                } else {
                    Text(
                        stringResource(R.string.app_detail_missing),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            AppDetailContent(
                app = loaded,
                state = state,
                bottomPadding = bottomPadding,
                onExport = { state.beginExport { exportLauncher.launch(it) } },
                onImport = { importLauncher.launch(ArchiveMimeTypes) },
            )
        }
    }

    AppDetailDialogs(state, label)
}

@Composable
private fun AppDetailContent(
    app: AppDetail,
    state: AppDetailState,
    bottomPadding: Dp,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    // Read rather than remembered, so a server that comes or goes while this screen is up
    // is picked up by the next recomposition instead of leaving the rows lying.
    val running = ShizukuStateMachine.isRunning()
    val rotationOn = RotationOverride.isEnabled()
    val yes = stringResource(R.string.app_info_yes)
    val no = stringResource(R.string.app_info_no)

    Box(modifier = Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { AppHeader(app) }
            permissionsSection(app, state, enabled = running && !state.busy)
            opsSection(app, state, running)
            rotationSection(app, state, enabled = running && !state.busy && rotationOn, rotationOn)
            actionsSection(app, state, enabled = running && !state.busy)
            if (!app.uninstalled) dataSection(running, busy = state.busy, onExport, onImport)
            batterySection(app, state, running)
            networkSection(app, state, running)
            item { SectionHeader(R.string.app_section_info) }
            item {
                SegmentedColumn {
                    facts(app, yes, no).forEach { (label, value) ->
                        item {
                            SegmentedListItem(
                                headlineContent = { Text(stringResource(label)) },
                                supportingContent = { Text(value) },
                            )
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = state.snackbarHostState,
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = bottomPadding + 16.dp),
        )

        ScrollToTopButton(
            listState = listState,
            bottomPadding = bottomPadding,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

@Composable
private fun AppHeader(app: AppDetail) {
    val status =
        when {
            app.uninstalled -> R.string.manage_status_removed to ChipEmphasis.WARN
            app.suspended -> R.string.manage_status_suspended to ChipEmphasis.SOFT
            !app.enabled -> R.string.disabled to ChipEmphasis.SOFT
            app.systemApp -> R.string.system to ChipEmphasis.NONE
            else -> null
        }
    SegmentedColumn {
        item {
            SegmentedListItem(
                leadingContent = { AppIcon(app.packageName) },
                headlineContent = { Text(app.label) },
                // The same shape the list rows use: the package name is the line,
                // the state is a chip on the right where it cannot be cut off.
                supportingContent = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                    status?.let { (text, emphasis) ->
                        StatusChip(
                            stringResource(text),
                            // The same width the list rows use, so the chip does
                            // not change size as the screen it is on does.
                            minWidth = statusChipMinWidth(AppStatusLabels),
                            emphasis = emphasis,
                        )
                    }
                },
                centerSlots = true,
            )
        }
    }
}

private fun LazyListScope.permissionsSection(app: AppDetail, state: AppDetailState, enabled: Boolean) {
    item { SectionHeader(R.string.app_section_permissions) }
    item { NoteCard(R.string.app_permissions_note) }

    if (app.permissions.isEmpty()) {
        item { NoteCard(R.string.app_permissions_none) }
        return
    }

    val privileged = app.permissions.filter { it.kind == PermissionKind.PRIVILEGED }
    val runtime = app.permissions.filter { it.kind == PermissionKind.RUNTIME }
    if (privileged.isNotEmpty()) {
        item {
            SegmentedColumn {
                privileged.forEach { permission ->
                    item {
                        PermissionRow(permission, enabled) { checked ->
                            // Confirmation is for handing an app adb-level power.
                            // A runtime permission is the user turning on a
                            // switch they can see, and asking again would be
                            // ceremony for a decision they just made.
                            if (checked && permission.dangerous) state.confirmGrant = permission
                            else state.changePermission(permission, checked)
                        }
                    }
                }
            }
        }
    }

    if (runtime.isNotEmpty()) {
        item { SectionHeader(R.string.app_section_runtime) }
        item {
            SegmentedColumn {
                runtime.forEach { permission ->
                    item {
                        // No confirmation here: these are the permissions the
                        // user can also change in system settings, and the
                        // switch they just touched is the whole decision.
                        PermissionRow(permission, enabled) { checked -> state.changePermission(permission, checked) }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.opsSection(app: AppDetail, state: AppDetailState, running: Boolean) {
    item { SectionHeader(R.string.app_ops) }
    item { NoteCard(R.string.app_ops_note) }

    if (!running || app.ops.isEmpty()) {
        item { NoteCard(R.string.app_ops_needs_shizuku) }
        return
    }
    item {
        SegmentedColumn {
            app.ops.forEach { op ->
                item {
                    PickerRow(
                        // Both are strings already: the ones this app
                        // describes are translated, and an op it does not
                        // describe is named the way the platform names it.
                        headline = op.label,
                        supporting = op.note,
                        value = modeLabel(op.mode),
                        changed = op.mode != OpMode.DEFAULT,
                        enabled = !state.busy,
                        onClick = { state.opPicker = op },
                    )
                }
            }
        }
    }
}

/**
 * A rotation mode rather than an app op, so it has a section of its own. Null on a platform without the Android 16
 * feature, and the whole section stays away rather than offering a choice that cannot work.
 */
private fun LazyListScope.rotationSection(
    app: AppDetail,
    state: AppDetailState,
    enabled: Boolean,
    rotationOn: Boolean,
) {
    val rotationMode = app.rotationMode ?: return
    item { SectionHeader(R.string.rotation) }
    item {
        SegmentedColumn {
            item {
                PickerRow(
                    headline = stringResource(R.string.rotation_mode_title),
                    supporting =
                        stringResource(if (rotationOn) rotationMode.noteRes else R.string.rotation_gate_disabled),
                    value = stringResource(rotationMode.labelRes),
                    changed = rotationMode != RotationMode.OFF,
                    enabled = enabled,
                    onClick = { state.rotationPicker = true },
                )
            }
        }
    }
}

/** A row that opens a picker, with the value in force beside the arrow. */
@Composable
private fun PickerRow(
    headline: String,
    supporting: String?,
    value: String,
    changed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        headlineContent = { Text(headline) },
        supportingContent = supporting?.let { note -> { Text(note) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    value,
                    style = MaterialTheme.typography.labelLarge,
                    color =
                        if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = onClick,
        enabled = enabled,
        centerSlots = true,
    )
}

private fun LazyListScope.actionsSection(app: AppDetail, state: AppDetailState, enabled: Boolean) {
    item { SectionHeader(R.string.app_section_actions) }
    item {
        SegmentedColumn {
            if (app.uninstalled) {
                // Nothing to stop or clear: the only thing left to do with a
                // removed app is put it back.
                item {
                    ActionRow(R.string.app_action_restore, R.string.app_action_restore_note, enabled) {
                        state.runAction(R.string.app_action_restore) {
                            PackageTools.restoreSystemApp(it, state.packageName)
                        }
                    }
                }
            } else {
                InstalledAppActions(app, state, enabled)
            }
        }
    }
}

@Composable
private fun SegmentedColumnScope.InstalledAppActions(app: AppDetail, state: AppDetailState, enabled: Boolean) {
    val packageName = state.packageName
    item {
        ActionRow(R.string.force_stop, R.string.app_action_force_stop_note, enabled) {
            state.runAction(R.string.force_stop) { PackageTools.forceStop(packageName) }
        }
    }
    item {
        val suspend = if (app.suspended) R.string.app_action_unsuspend else R.string.app_action_suspend
        ActionRow(suspend, R.string.app_action_suspend_note, enabled) {
            state.runAction(suspend) { PackageTools.setSuspended(packageName, !app.suspended) }
        }
    }
    // Disabling a system app is how a device stops booting, so it is
    // only offered for apps the user brought, or to undo it again.
    if (!app.systemApp || !app.enabled) {
        item {
            ActionRow(
                if (app.enabled) R.string.app_action_disable else R.string.enable,
                R.string.app_action_disable_note,
                enabled,
            ) {
                if (app.enabled) {
                    state.ask(R.string.app_confirm_disable, R.string.app_action_disable) {
                        PackageTools.setDisabled(it, packageName, true)
                    }
                } else {
                    state.runAction(R.string.enable) { PackageTools.setDisabled(it, packageName, false) }
                }
            }
        }
    }
    item {
        ActionRow(R.string.app_action_clear_data, R.string.app_action_clear_data_note, enabled) {
            state.ask(R.string.app_confirm_clear_data, R.string.app_action_clear_data) {
                PackageTools.clearData(packageName)
            }
        }
    }
    item {
        ActionRow(R.string.app_action_uninstall, R.string.app_action_uninstall_note, enabled) {
            state.ask(R.string.app_confirm_uninstall, R.string.app_action_uninstall) {
                PackageTools.uninstallForUser(it, packageName)
            }
        }
    }
}

private fun LazyListScope.dataSection(running: Boolean, busy: Boolean, onExport: () -> Unit, onImport: () -> Unit) {
    item { SectionHeader(R.string.app_section_data) }
    if (!running) {
        item { NoteCard(R.string.app_data_needs_shizuku) }
        return
    }
    item { NoteCard(R.string.app_data_note) }
    item {
        SegmentedColumn {
            item { ActionRow(R.string.app_data_export, R.string.app_data_export_note, !busy, onExport) }
            item { ActionRow(R.string.app_data_import, R.string.app_data_import_note, !busy, onImport) }
        }
    }
}

private fun LazyListScope.batterySection(app: AppDetail, state: AppDetailState, running: Boolean) {
    item { SectionHeader(R.string.battery) }
    if (!running) {
        item { NoteCard(R.string.app_battery_needs_shizuku) }
        return
    }
    item {
        SegmentedColumn {
            item {
                SegmentedListItem(
                    headlineContent = { Text(stringResource(R.string.standby_bucket)) },
                    supportingContent = {
                        Text(app.bucket?.let { stringResource(it.label) } ?: stringResource(R.string.status_value_none))
                    },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    onClick = { state.bucketPicker = true },
                    enabled = !state.busy,
                    centerSlots = true,
                )
            }
            item {
                SwitchRow(
                    headline = R.string.app_battery_unrestricted,
                    supporting = R.string.app_battery_unrestricted_note,
                    checked = app.batteryUnrestricted,
                    enabled = !state.busy,
                ) { checked ->
                    state.runAction(R.string.app_battery_unrestricted) {
                        PackageTools.setBatteryUnrestricted(state.packageName, checked)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.networkSection(app: AppDetail, state: AppDetailState, running: Boolean) {
    item { SectionHeader(R.string.app_section_network) }
    val blocked = app.networkBlocked
    when {
        !running -> item { NoteCard(R.string.app_network_needs_shizuku) }
        // The chain this uses is Android 13 and up, and its own description calls
        // it one for debugging: saying so beats a switch that does nothing.
        blocked == null -> item { NoteCard(R.string.app_network_unsupported) }
        else ->
            item {
                SegmentedColumn {
                    item {
                        SwitchRow(
                            headline = R.string.app_network_block,
                            supporting = R.string.app_network_block_note,
                            checked = blocked,
                            enabled = !state.busy,
                        ) { checked ->
                            state.runAction(R.string.app_network_block) {
                                AppFirewall.setNetworkBlocked(it, state.packageName, checked)
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun SwitchRow(
    @StringRes headline: Int,
    @StringRes supporting: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SegmentedListItem(
        // The switch is the stop on a TV, not the row around it.
        focusableOnTelevision = false,
        headlineContent = { Text(stringResource(headline)) },
        supportingContent = { Text(stringResource(supporting)) },
        trailingContent = {
            ExpressiveSwitch(
                // Keeps a TV's focus while busy or locked.
                focusableWhenDisabled = true,
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
            )
        },
        centerSlots = true,
    )
}

@Composable
private fun AppDetailDialogs(state: AppDetailState, label: String) {
    state.confirmGrant?.let { permission ->
        ConfirmDialog(
            title = stringResource(R.string.app_grant_confirm_title, permission.short, label),
            message = stringResource(R.string.app_grant_confirm_message),
            confirm = stringResource(R.string.grant),
            onDismiss = { state.confirmGrant = null },
        ) {
            state.confirmGrant = null
            state.changePermission(permission, true)
        }
    }

    state.opPicker?.let { op ->
        ModeDialog(
            title = op.label,
            note = op.note.orEmpty(),
            current = op.mode,
            onDismiss = { state.opPicker = null },
        ) { mode ->
            state.opPicker = null
            state.runAction(R.string.app_op_set) { AppOps.setOp(state.packageName, op.name, mode) }
        }
    }

    if (state.rotationPicker) {
        RotationDialog(current = state.detail?.rotationMode ?: RotationMode.OFF, state = state)
    }

    if (state.bucketPicker) {
        BucketDialog(current = state.detail?.bucket, onDismiss = { state.bucketPicker = false }) { bucket ->
            state.bucketPicker = false
            state.runAction(R.string.standby_bucket) { PackageTools.setBucket(state.packageName, bucket) }
        }
    }

    state.confirm?.let { pending ->
        ConfirmDialog(
            title = stringResource(pending.title),
            message = stringResource(pending.message, pending.name),
            confirm = stringResource(android.R.string.ok),
            onDismiss = { state.confirm = null },
        ) {
            state.confirm = null
            state.runAction(pending.done) { pending.action() }
        }
    }

    state.pendingImport?.let { uri ->
        ConfirmDialog(
            title = stringResource(R.string.app_data_import_title),
            message = stringResource(R.string.app_data_import_message, label),
            confirm = stringResource(R.string.app_data_import_action),
            onDismiss = { state.pendingImport = null },
        ) {
            state.pendingImport = null
            state.startDataJob(export = false, uri)
        }
    }

    state.dataJob?.let { job -> DataJobDialog(job, onCancel = { state.cancelData = true }) }
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { PillButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun RotationDialog(current: RotationMode, state: AppDetailState) {
    AppAlertDialog(
        onDismissRequest = { state.rotationPicker = false },
        title = { Text(stringResource(R.string.rotation_mode_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                RotationMode.entries.forEach { option ->
                    ChoiceRow(
                        selected = current == option,
                        label = stringResource(option.labelRes),
                        supporting = stringResource(option.noteRes),
                        onClick = {
                            state.rotationPicker = false
                            state.changeRotationMode(option)
                        },
                    )
                }
            }
        },
        confirmButton = {
            PillButtonQuiet(onClick = { state.rotationPicker = false }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun DataJobDialog(job: DataJob, onCancel: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(if (job.export) R.string.app_data_exporting else R.string.app_data_importing)) },
        text = {
            Column {
                Text(
                    job.progress?.name?.takeIf { it.isNotEmpty() } ?: stringResource(R.string.app_data_preparing),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(12.dp))
                val fraction = job.progress?.fraction
                if (fraction == null) {
                    LoadingIndicator()
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                }
            }
        },
        confirmButton = { PillButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun SectionHeader(@StringRes title: Int) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp, end = 16.dp),
    )
}

@Composable
private fun NoteCard(@StringRes text: Int) {
    SegmentedCard(color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            text = stringResource(text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun PermissionRow(
    permission: AppPermission,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    // Both lines matter: the short name is what reads, and the full name is what decides
    // which permission this actually is a row reading WRITE could be any of several.
    val supporting = buildString {
        append(permission.name)
        append('\n')
        append(
            if (permission.changeable) permission.protection
            else stringResource(R.string.app_permission_locked, permission.protection)
        )
    }

    SegmentedListItem(
        // The switch is the stop on a TV, not the row around it.
        focusableOnTelevision = false,
        headlineContent = { Text(permission.short) },
        supportingContent = { Text(supporting) },
        trailingContent = {
            ExpressiveSwitch(
                // Keeps a TV's focus while busy or locked.
                focusableWhenDisabled = true,
                checked = permission.granted,
                // A permission adb cannot change stays readable but not switchable; the
                // row says why, so it does not look like a bug.
                enabled = enabled && permission.changeable,
                onCheckedChange = onToggle,
            )
        },
        // The protection string can wrap, and a switch level with the headline looks
        // broken rather than deliberate.
        centerSlots = true,
    )
}

@Composable
private fun ActionRow(
    @StringRes label: Int,
    @StringRes note: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        headlineContent = { Text(stringResource(label)) },
        supportingContent = { Text(stringResource(note)) },
        onClick = onClick,
        enabled = enabled,
    )
}

/** The static facts, in the order they are worth reading. */
private fun facts(app: AppDetail, yes: String, no: String): List<Pair<Int, String>> {
    val facts = ArrayList<Pair<Int, String>>()

    fun fact(@StringRes label: Int, value: String?) {
        facts.add(label to (value?.takeIf { it.isNotBlank() } ?: ""))
    }

    fact(R.string.version, app.versionName?.let { "$it (${app.versionCode})" })
    fact(R.string.uid, app.uid.takeIf { it != 0 }?.toString())
    fact(R.string.target_sdk, app.targetSdk.takeIf { it > 0 }?.toString())
    fact(R.string.app_info_min_sdk, app.minSdk.takeIf { it > 0 }?.toString())
    fact(R.string.app_info_abi, app.abi)
    fact(R.string.app_info_data_dir, app.dataDir)
    fact(R.string.app_info_signature, app.signature)
    fact(R.string.app_info_installer, app.installer)
    fact(R.string.installed, date(app.firstInstall))
    fact(R.string.updated, date(app.lastUpdate))
    fact(R.string.app_info_debuggable, if (app.debuggable) yes else no)
    fact(R.string.app_info_backup, if (app.backupAllowed) yes else no)
    fact(R.string.app_info_launcher, if (app.hasLauncher) yes else no)

    return facts
}

/** Opens the system page for [packageName], which is where the platform keeps the rest. */
private fun openAppInfo(context: Context, packageName: String) {
    val intent =
        Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun date(millis: Long): String? =
    if (millis <= 0) null else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

@Composable
private fun modeLabel(mode: OpMode): String =
    stringResource(
        when (mode) {
            OpMode.DEFAULT -> R.string.default_label
            OpMode.ALLOW -> R.string.allow
            OpMode.IGNORE -> R.string.app_op_mode_ignore
            OpMode.DENY -> R.string.deny
        }
    )

/**
 * A picker with radio buttons rather than ticks: these are alternatives where exactly one is in force, which a tick
 * reads as a set and a radio reads as a choice.
 */
@Composable
private fun ModeDialog(
    title: String,
    note: String,
    current: OpMode,
    onDismiss: () -> Unit,
    onPick: (OpMode) -> Unit,
) {
    var selected by remember { mutableStateOf(current) }
    if (LocalWatch.current) {
        WatchDialogPanel(
            title = title,
            onDismiss = onDismiss,
            confirmButton = {
                PillButton(onClick = { onPick(selected) }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        ) {
            Text(note, style = MaterialTheme.typography.bodySmall)
            Spacer(modifier = Modifier.height(8.dp))
            OpMode.entries.forEach { mode ->
                ChoiceRow(
                    selected = selected == mode,
                    label = modeLabel(mode),
                    onClick = { selected = mode },
                )
            }
        }
        return
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(note, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(12.dp))
                OpMode.entries.forEach { mode ->
                    ChoiceRow(
                        selected = selected == mode,
                        label = modeLabel(mode),
                        onClick = { selected = mode },
                    )
                }
            }
        },
        confirmButton = {
            PillButton(onClick = { onPick(selected) }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun BucketDialog(
    current: StandbyBucket?,
    onDismiss: () -> Unit,
    onPick: (StandbyBucket) -> Unit,
) {
    // Only the buckets adb can assign are offered. An exempted app starts with nothing
    // selected and OK disabled, with the reason above, instead of quietly claiming the
    // choice it cannot change.
    val options = StandbyBucket.entries.filter { it.settable }
    var selected by remember { mutableStateOf(current?.takeIf { it.settable }) }
    if (LocalWatch.current) {
        WatchDialogPanel(
            title = stringResource(R.string.standby_bucket),
            onDismiss = onDismiss,
            confirmButton = {
                PillButton(
                    onClick = { selected?.let(onPick) },
                    enabled = selected != null,
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        ) {
            if (current == StandbyBucket.EXEMPTED) {
                Text(
                    stringResource(R.string.app_bucket_exempted_note),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            options.forEach { bucket ->
                ChoiceRow(
                    selected = selected == bucket,
                    label = stringResource(bucket.label),
                    supporting = stringResource(bucket.note),
                    onClick = { selected = bucket },
                )
            }
        }
        return
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.standby_bucket)) },
        text = {
            Column {
                if (current == StandbyBucket.EXEMPTED) {
                    Text(
                        stringResource(R.string.app_bucket_exempted_note),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
                options.forEach { bucket ->
                    ChoiceRow(
                        selected = selected == bucket,
                        label = stringResource(bucket.label),
                        supporting = stringResource(bucket.note),
                        onClick = { selected = bucket },
                    )
                }
            }
        },
        confirmButton = {
            PillButton(
                onClick = { selected?.let(onPick) },
                enabled = selected != null,
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
