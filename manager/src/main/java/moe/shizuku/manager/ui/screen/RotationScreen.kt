@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ScreenLockLandscape
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.manage.RotationMode
import moe.shizuku.manager.manage.RotationOverride
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchDialogPanel
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuStateMachine

private fun RotationMode.icon(): ImageVector =
    when (this) {
        RotationMode.OFF -> Icons.Outlined.Block
        RotationMode.AUTO -> Icons.Outlined.ScreenRotation
        RotationMode.PORTRAIT -> Icons.Outlined.ScreenLockPortrait
        RotationMode.LANDSCAPE -> Icons.Outlined.ScreenLockLandscape
    }

/** What the rotation screen holds. Coroutines run in the screen's [scope]. */
private class RotationState(private val context: Context, private val scope: CoroutineScope) {
    var apps by mutableStateOf<List<PackageInfo>>(emptyList())
    var modes by mutableStateOf<Map<String, RotationMode>>(emptyMap())
    var loading by mutableStateOf(true)
    var query by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var showOnlyConfigured by mutableStateOf(false)
    var picking by mutableStateOf<PackageInfo?>(null)
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    var gateOn by mutableStateOf(RotationOverride.isEnabled())

    suspend fun load() {
        loading = true
        val pm = context.packageManager
        apps =
            withContext(Dispatchers.IO) {
                val all = InstalledPackages.all(context, 0)
                val launchable = InstalledPackages.launchable()
                if (launchable != null) {
                    all.filter { it.packageName in launchable }
                } else {
                    all.filter {
                        runCatching { pm.getLaunchIntentForPackage(it.packageName) != null }.getOrDefault(false)
                    }
                }
            }
        gateOn = withContext(Dispatchers.IO) { RotationOverride.isEnabled() }
        modes = withContext(Dispatchers.IO) { RotationOverride.modes() }
        running = ShizukuStateMachine.isRunning()
        loading = false
    }

    fun choose(packageName: String, mode: RotationMode) {
        picking = null
        if (!running || !gateOn) return
        scope.launch {
            val changed =
                withContext(Dispatchers.IO) {
                    runCatching { RotationOverride.setMode(packageName, mode) }.getOrDefault(false)
                }
            if (!changed) {
                Diag.warn(AppConstants.TAG, "rotation: $packageName would not change")
                Toast.makeText(context, R.string.app_action_failed, Toast.LENGTH_SHORT).show()
            }
            // Starting or stopping the watch is what makes a forced mode live. A mode saved
            // without this would look applied and do nothing until the next service pass.
            withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
            modes = withContext(Dispatchers.IO) { RotationOverride.modes() }
        }
    }

    /**
     * Flips the whole feature. The modes stay on the list while it is off; only this switch decides whether the watch
     * and the compat overrides are allowed to run.
     */
    fun setGate(checked: Boolean) {
        if (!running) return
        gateOn = checked
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) { runCatching { RotationOverride.setEnabled(checked) }.getOrDefault(false) }
            withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
            modes = withContext(Dispatchers.IO) { RotationOverride.modes() }
            gateOn = withContext(Dispatchers.IO) { RotationOverride.isEnabled() }
            if (!ok) {
                Diag.warn(AppConstants.TAG, "rotation: could not switch the feature $checked")
                Toast.makeText(context, R.string.app_action_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/**
 * One rotation mode per app.
 *
 * Auto is the compat change from issue #210. It makes an app that requests landscape follow the system rotation, but an
 * app targeting Android 16 can keep its own request, which is why the two forced modes exist. Those hold the display in
 * portrait or landscape for as long as the app is in front and put it back when the app leaves.
 */
@Composable
fun RotationScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    val state = remember { RotationState(context, scope) }
    // The order this list was last left in. Defaults to A-Z with configured apps on top.
    val sort = rememberAppSort("ROTATION")

    LaunchedEffect(Unit) { state.load() }

    val shown =
        remember(state.apps, state.modes, state.query, state.showOnlyConfigured, sort.order, sort.keepInPlace) {
            val byState =
                if (state.showOnlyConfigured) state.apps.filter { it.packageName in state.modes } else state.apps
            val trimmed = state.query.trim()
            val searched =
                if (trimmed.isBlank()) {
                    byState
                } else {
                    byState.filter {
                        appLabel(pm, it).contains(trimmed, ignoreCase = true) ||
                            it.packageName.contains(trimmed, ignoreCase = true)
                    }
                }
            // The chosen order, then the apps this mode applies to on top of it: the app somebody
            // opens this screen for is usually one already set. A stable sort keeps the chosen order
            // inside each group, and keeping them in place is the same list without that second pass.
            val ordered = searched.sortedForDisplay(sort.order) { appLabel(pm, it) }
            if (sort.keepInPlace) ordered else ordered.sortedBy { it.packageName !in state.modes }
        }

    state.picking?.let { app -> ModePicker(state, app) }

    val contentAlpha = if (state.gateOn) 1f else GATE_OFF_ALPHA

    Column(modifier = Modifier.fillMaxSize()) {
        RotationTopBar(state, sort, onBack)

        if (!LocalWatch.current) {
            Text(
                text = stringResource(R.string.rotation_note),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        RotationFilters(state, Modifier.alpha(contentAlpha))
        RotationSearch(state, Modifier.alpha(contentAlpha))

        Box(modifier = Modifier.fillMaxWidth().weight(1f).alpha(contentAlpha)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = 16.dp,
                        top = 4.dp,
                        end = 16.dp,
                        bottom = bottomPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.rowKey() }) { pi -> RotationRow(state, pi) }
            }

            when {
                state.loading -> CenteredMessage { LoadingIndicator() }
                shown.isEmpty() -> CenteredMessage { EmptyRotationMessage(state) }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun ModePicker(state: RotationState, app: PackageInfo) {
    val pm = LocalContext.current.packageManager
    val current = state.modes[app.packageName] ?: RotationMode.OFF
    val choices: @Composable () -> Unit = {
        RotationMode.entries.forEach { option ->
            ChoiceRow(
                selected = current == option,
                label = stringResource(option.labelRes),
                supporting = stringResource(option.noteRes),
                onClick = { state.choose(app.packageName, option) },
            )
        }
    }
    if (LocalWatch.current) {
        WatchDialogPanel(
            title = stringResource(R.string.rotation_mode_title),
            onDismiss = { state.picking = null },
        ) {
            Text(appLabel(pm, app), style = MaterialTheme.typography.titleSmall)
            choices()
        }
        return
    }
    AppAlertDialog(
        onDismissRequest = { state.picking = null },
        title = { Text(stringResource(R.string.rotation_mode_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    appLabel(pm, app),
                    style = MaterialTheme.typography.titleSmall,
                )
                choices()
            }
        },
        confirmButton = {
            PillButtonQuiet(onClick = { state.picking = null }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RotationTopBar(state: RotationState, sort: AppSortState, onBack: () -> Unit) {
    val watch = LocalWatch.current
    TopAppBar(
        title = {
            Column {
                Text(
                    stringResource(R.string.rotation),
                    style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = if (watch) 1 else Int.MAX_VALUE,
                    overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                Text(
                    text =
                        if (state.gateOn) {
                            stringResource(R.string.rotation_count, state.modes.size)
                        } else {
                            stringResource(R.string.rotation_gate_off, state.modes.size)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
        },
        actions = {
            if (!watch) {
                AppSortMenu(
                    onSortOrderChange = { sort.order = it },
                    keepInPlace = sort.keepInPlace,
                    onKeepInPlaceChange = { sort.keepInPlace = it },
                )
            }
            ExpressiveSwitch(
                checked = state.gateOn,
                onCheckedChange = state::setGate,
                enabled = state.running,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
    )
}

@Composable
private fun RotationFilters(state: RotationState, modifier: Modifier) {
    Row(
        modifier = Modifier.fillMaxWidth().then(modifier).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.all),
            count = state.apps.size,
            selected = !state.showOnlyConfigured,
            enabled = state.gateOn,
            onClick = { state.showOnlyConfigured = false },
        )
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.rotation_filter_configured),
            count = state.apps.count { it.packageName in state.modes },
            selected = state.showOnlyConfigured,
            enabled = state.gateOn,
            onClick = { state.showOnlyConfigured = true },
        )
        if (LocalWatch.current) {
            IconButton(
                onClick = {
                    state.searchOpen = !state.searchOpen
                    if (!state.searchOpen) state.query = ""
                }
            ) {
                Icon(
                    if (state.searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                    contentDescription = stringResource(R.string.search_apps),
                )
            }
        }
    }
}

@Composable
private fun RotationSearch(state: RotationState, modifier: Modifier) {
    if (LocalWatch.current) {
        if (state.searchOpen) {
            WatchSearchField(
                query = state.query,
                hint = stringResource(R.string.search_apps),
                enabled = state.gateOn,
                onQuery = { state.query = it },
            )
        }
        return
    }
    OutlinedTextField(
        value = state.query,
        onValueChange = { state.query = it },
        modifier =
            Modifier.fillMaxWidth()
                .then(modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .televisionTextInput(MaterialTheme.shapes.extraLarge),
        enabled = state.gateOn,
        placeholder = { Text(stringResource(R.string.search_apps)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconButton(onClick = { state.query = "" }) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(android.R.string.cancel),
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors =
            OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
    )
}

@Composable
private fun RotationRow(state: RotationState, pi: PackageInfo) {
    val pm = LocalContext.current.packageManager
    val mode = state.modes[pi.packageName] ?: RotationMode.OFF
    SegmentedCard {
        ListItem(
            onClick = { state.picking = pi },
            enabled = state.running && state.gateOn,
            leadingContent = { AppIcon(pi) },
            supportingContent = { AppRowLine(pi.packageLine()) { AppStatusChips(pi, hidden = false) } },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = mode.icon(),
                        contentDescription = stringResource(mode.labelRes),
                        tint =
                            if (mode == RotationMode.OFF) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            verticalAlignment = Alignment.CenterVertically,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) {
            Text(appLabel(pm, pi))
        }
    }
}

@Composable
private fun EmptyRotationMessage(state: RotationState) {
    Text(
        text =
            stringResource(
                when {
                    !state.running -> R.string.rotation_needs_shizuku
                    state.query.isNotBlank() -> R.string.apps_no_match
                    state.showOnlyConfigured -> R.string.rotation_empty
                    else -> R.string.apps_empty
                }
            ),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}
