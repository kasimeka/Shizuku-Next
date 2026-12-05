package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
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
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.ForceDark
import moe.shizuku.manager.manage.ForceDarkHold
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.ShizukuStateMachine

/** The launchable apps, which of them are forced dark, and the two switches over the whole mode. */
@Stable
private class ForceDarkState(private val context: Context, private val scope: CoroutineScope) {
    var apps by mutableStateOf<List<PackageInfo>>(emptyList())
    var forced by mutableStateOf<Set<String>>(emptySet())
    var loading by mutableStateOf(true)
    var query by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var showOnlyForced by mutableStateOf(false)
    var version by mutableIntStateOf(0)
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    var gateOn by mutableStateOf(ForceDark.isEnabled())
    var systemTheme by mutableStateOf(ForceDark.usesSystemTheme())
    var justToggled by mutableStateOf<String?>(null)

    suspend fun load() {
        loading = true
        apps = withContext(Dispatchers.IO) { launchableApps(context) }
        forced = withContext(Dispatchers.IO) { ForceDark.apps() }
        running = ShizukuStateMachine.isRunning()
        gateOn = ForceDark.isEnabled()
        systemTheme = ForceDark.usesSystemTheme()
        // Opening the list is as good a reason as any to make sure the watch is up: it may have
        // stood itself down while Shizuku was away, and a list that does nothing looks like a
        // broken switch.
        if (ForceDark.hasWorkToDo()) {
            withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
        }
        loading = false
    }

    /**
     * Flips one app: the list, then the close that makes the list mean something.
     *
     * The close is what the user would otherwise do by hand every single time, and the reason it is here rather than in
     * a note is that a force-dark feature that appears not to work is indistinguishable from one that does not exist.
     */
    fun toggle(packageName: String, wanted: Boolean) {
        forced = if (wanted) forced + packageName else forced - packageName
        justToggled = packageName
        val restart = running
        scope.launch {
            withContext(Dispatchers.IO) {
                ForceDark.setForced(packageName, wanted)
                if (restart) {
                    // The app is closed whether it is being turned on or off: in both directions
                    // the running process is holding the old answer.
                    ForceDark.restart(packageName)
                    HidingWatchService.refresh(context)
                }
            }
        }
    }

    /**
     * One place for what turning the mode on or off does: the setting, the screen's own state and telling the watch to
     * look again are three things that must not drift apart.
     */
    fun applyGate(checked: Boolean) {
        gateOn = checked
        scope.launch {
            withContext(Dispatchers.IO) {
                ForceDark.setEnabled(checked)
                // Turning it off has to put the switches back whether or not this app is the one
                // holding them: the user has just asked for exactly that.
                if (!checked) ForceDarkHold.restoreAlways()
                HidingWatchService.refresh(context)
            }
            version++
        }
    }

    fun applySystemTheme(checked: Boolean) {
        systemTheme = checked
        scope.launch {
            withContext(Dispatchers.IO) {
                ForceDark.setUsesSystemTheme(checked)
                // Off means the theme goes back now, not on the next app
                // change that may never come.
                if (!checked) ForceDarkHold.restoreAlways()
                HidingWatchService.refresh(context)
            }
        }
    }
}

/**
 * Only apps with something in the launcher: force dark applies to an app somebody opens. Which those are is asked of
 * the shell, for the same reason the list is.
 */
internal fun launchableApps(context: Context): List<PackageInfo> {
    val pm = context.packageManager
    val all = InstalledPackages.all(context, 0)
    val launchable = InstalledPackages.launchable()
    return if (launchable != null) {
        all.filter { it.packageName in launchable }
    } else {
        all.filter { runCatching { pm.getLaunchIntentForPackage(it.packageName) != null }.getOrDefault(false) }
    }
}

/**
 * The apps the filter and the search leave, in the chosen order, then the apps this mode applies to on top of it: the
 * rows somebody opens this screen for are the ones already on. A stable sort keeps the chosen order inside each group,
 * and keeping them in place is the same list without that second pass.
 */
private fun ForceDarkState.shownApps(sort: AppSortState, pm: PackageManager): List<PackageInfo> {
    val byState = if (showOnlyForced) apps.filter { it.packageName in forced } else apps
    val trimmed = query.trim()
    val searched =
        if (trimmed.isBlank()) {
            byState
        } else {
            byState.filter {
                appLabel(pm, it).contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
    val ordered = searched.sortedForDisplay(sort.order) { appLabel(pm, it) }
    return if (sort.keepInPlace) ordered else ordered.sortedBy { it.packageName !in forced }
}

/**
 * One switch per app, over the force-dark rule.
 *
 * A list rather than a settings page, because this is a rule about apps and there are hundreds of them: the same shape
 * the hiding lists use, asking a different question. Only apps that can be opened are listed, which is the whole
 * population the question is about - an app with no launcher is an app nobody sits in front of, and the switches below
 * only matter while something is open.
 *
 * Toggling closes the app. Not tidiness: the switches are read when an app starts, so an app that is already running
 * keeps whatever it found, and without the close the feature looks broken until the user works out that they have to
 * reopen things. The app being toggled is behind this screen rather than in front of it, so closing it is invisible.
 */
@Composable
fun ForceDarkScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    val state = remember { ForceDarkState(context, scope) }
    // The order this list was last left in. Defaults to A-Z with forced apps on top.
    val sort = rememberAppSort("FORCE_DARK")

    LaunchedEffect(state.version) { state.load() }

    val shown =
        remember(state.apps, state.forced, state.query, state.showOnlyForced, sort.order, sort.keepInPlace) {
            state.shownApps(sort, pm)
        }

    Column(modifier = Modifier.fillMaxSize()) {
        ForceDarkTopBar(state, sort, onBack)

        SegmentedCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.force_dark_system_theme)) },
                trailingContent = {
                    ExpressiveSwitch(checked = state.systemTheme, onCheckedChange = state::applySystemTheme)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }

        // A mode that is switched off keeps its list, dimmed: the list is what the gate exists to
        // preserve, and the per-app switches on it are one of the reasons to come back to a mode
        // that is off.
        val contentAlpha = if (state.gateOn) 1f else GATE_OFF_ALPHA

        ForceDarkFilters(state, contentAlpha)
        ForceDarkSearch(state, contentAlpha)

        Box(modifier = Modifier.fillMaxSize().alpha(contentAlpha)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.rowKey() }) { pi -> ForceDarkRow(state, pi) }
            }

            if (state.loading) {
                CenteredMessage { LoadingIndicator() }
            } else if (shown.isEmpty()) {
                CenteredMessage {
                    Text(
                        text =
                            stringResource(
                                when {
                                    !state.running -> R.string.apps_needs_shizuku
                                    state.query.isNotBlank() -> R.string.apps_no_match
                                    state.showOnlyForced -> R.string.force_dark_empty
                                    else -> R.string.apps_empty
                                }
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ForceDarkTopBar(state: ForceDarkState, sort: AppSortState, onBack: () -> Unit) {
    val watch = LocalWatch.current
    TopAppBar(
        title = {
            Column {
                Text(
                    stringResource(R.string.tab_force_dark),
                    style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = if (watch) 1 else Int.MAX_VALUE,
                    overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                Text(
                    text =
                        if (!state.gateOn) {
                            stringResource(if (watch) R.string.off else R.string.force_dark_gate_disabled)
                        } else {
                            stringResource(R.string.force_dark_count, state.forced.size)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
        },
        actions = {
            if (!watch) {
                AppSortMenu(
                    onSortOrderChange = { sort.order = it },
                    keepInPlace = sort.keepInPlace,
                    onKeepInPlaceChange = { sort.keepInPlace = it },
                )
            }
            // In the header, where one look at the title says which mode is being switched,
            // and inset the way the title is: this bar has no padding of its own, so a switch
            // put in it without any lands on the glass.
            ExpressiveSwitch(
                checked = state.gateOn,
                onCheckedChange = state::applyGate,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
    )
}

@Composable
private fun ForceDarkFilters(state: ForceDarkState, contentAlpha: Float) {
    Row(
        modifier = Modifier.fillMaxWidth().alpha(contentAlpha).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.force_dark_filter_not),
            count = state.apps.count { it.packageName !in state.forced },
            selected = !state.showOnlyForced,
            enabled = state.gateOn,
            onClick = { state.showOnlyForced = false },
        )
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.force_dark_filter_forced),
            count = state.apps.count { it.packageName in state.forced },
            selected = state.showOnlyForced,
            enabled = state.gateOn,
            onClick = { state.showOnlyForced = true },
        )
        if (LocalWatch.current) {
            IconButton(
                onClick = {
                    state.searchOpen = !state.searchOpen
                    if (!state.searchOpen) state.query = ""
                },
                enabled = state.gateOn,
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
private fun ForceDarkSearch(state: ForceDarkState, contentAlpha: Float) {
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
                .alpha(contentAlpha)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .televisionTextInput(MaterialTheme.shapes.extraLarge),
        // Shut with the list while the gate is off: what is shown then is what is being kept,
        // not something to sieve.
        enabled = state.gateOn,
        placeholder = { Text(stringResource(R.string.search_apps)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconButton(onClick = { state.query = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(android.R.string.cancel))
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
private fun ForceDarkRow(state: ForceDarkState, pi: PackageInfo) {
    val pm = LocalContext.current.packageManager
    SegmentedCard {
        ListItem(
            leadingContent = { AppIcon(pi) },
            headlineContent = { Text(appLabel(pm, pi)) },
            supportingContent = {
                AppRowLine(
                    // The line under the name answers the one question the switch
                    // raises the moment it moves: whether anything happened.
                    text =
                        if (state.justToggled == pi.packageName) {
                            stringResource(R.string.force_dark_toggled)
                        } else {
                            pi.packageName
                        }
                ) {
                    AppStatusChips(pi, hidden = false)
                    ExpressiveSwitch(
                        checked = pi.packageName in state.forced,
                        // Dimmed and inert while the gate is off: the list is being
                        // kept, not applied, and a switch that changes nothing is
                        // one to stop offering.
                        enabled = state.running && state.gateOn,
                        onCheckedChange = { checked -> state.toggle(pi.packageName, checked) },
                    )
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}
