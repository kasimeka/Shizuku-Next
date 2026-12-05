package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.Helps
import moe.shizuku.manager.R
import moe.shizuku.manager.authorization.AuthorizationManager
import moe.shizuku.manager.authorization.ClientProcessInfo
import moe.shizuku.manager.authorization.GrantAuthenticator
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ProcessCountChip
import moe.shizuku.manager.ui.component.RefreshBox
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.TelevisionRefreshButton
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.ShizukuStateMachine

/** Whether an app is allowed to use the service. Every app that asked for Shizuku is listed, whatever kind it is. */
private enum class AppFilter {
    ALL,

    /** Shizuku's permission is granted to these. */
    GRANTED,

    /** It is not the apps you can still hand it to. */
    REVOKED;

    /** This filter, or back to all when it is the one already in force. */
    fun toggledFrom(current: AppFilter): AppFilter = if (current == this) ALL else this
}

/** The authorised apps, their grants, and what the screen is in the middle of asking. */
@Stable
private class AppsState(
    private val context: Context,
    private val scope: CoroutineScope,
    val snackbarHostState: SnackbarHostState,
) {
    var all by mutableStateOf<List<PackageInfo>>(emptyList())
    var query by mutableStateOf("")
    var selected by mutableStateOf(setOf<String>())
    var version by mutableIntStateOf(0)
    var searchOpen by mutableStateOf(false)
    var filter by mutableStateOf(AppFilter.ALL)
    var pendingBatch by mutableStateOf<Boolean?>(null)
    // Set to the state every listed app should end up in, once the user confirms.
    var pendingToggleAll by mutableStateOf<Boolean?>(null)
    var permissionLimited by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    // Pull-to-refresh. While this is set the list is being read again behind the rows
    // already on screen, so the gesture's own indicator stands in for the page spinner
    // and the list never blinks back to blank.
    var refreshing by mutableStateOf(false)
    var refreshKey by mutableIntStateOf(0)

    // Attached client processes, per app uid. These are read with the app list and expanded
    // inline, so this screen does not need a separate temporary-grants tab or filter.
    var clientProcessesByUid by mutableStateOf<Map<Int, List<ClientProcessInfo>>>(emptyMap())
    var expandedProcessUid by mutableStateOf<Int?>(null)
    var pendingStopProcess by mutableStateOf<ClientProcessInfo?>(null)

    private var loadedFor: Pair<Boolean, Int>? = null
    var permanentGrantedNames by mutableStateOf(emptySet<String>())

    val selectionMode: Boolean
        get() = selected.isNotEmpty()

    suspend fun load() {
        // A pull starts from a list that is already on screen, so it is the one case that
        // skips the guard: reading again is the whole point of the gesture. Every other
        // trigger still waits until its version is the one that was read.
        if (!refreshing && loadedFor == (running to version)) return

        loading = true
        Log.d(AppConstants.TAG, "Apps: reading the authorised apps")
        val loaded =
            withContext(Dispatchers.IO) {
                runCatching { AuthorizationManager.getPackages(exclude = listOf(context.packageName)) }
                    .getOrDefault(emptyList())
            }
        all = loaded
        clientProcessesByUid =
            withContext(Dispatchers.IO) {
                val uids = loaded.mapNotNull { it.applicationInfo?.uid }.distinct().toIntArray()
                if (uids.isEmpty()) emptyMap() else AuthorizationManager.getClientProcesses(uids).groupBy { it.uid }
            }
        expandedProcessUid = null
        loadedFor = running to version
        loading = false
        refreshing = false
    }

    /**
     * Worked out once per loaded list, off the main thread: it is a server round trip per app, and the chips want its
     * size before anyone picks that filter. Recomputed when a toggle changes something (version), which is what keeps
     * the counts honest.
     */
    suspend fun deriveGranted(enabled: Boolean) {
        if (!enabled || all.isEmpty()) {
            permanentGrantedNames = emptySet()
            return
        }
        val apps = all
        permanentGrantedNames =
            withContext(Dispatchers.IO) {
                apps
                    .filter {
                        val uid = it.applicationInfo?.uid ?: return@filter false
                        runCatching { AuthorizationManager.granted(uid) }.getOrDefault(false)
                    }
                    .map { it.packageName }
                    .toSet()
            }
    }

    fun refresh() {
        refreshing = true
        refreshKey++
    }

    fun toggleSelected(packageName: String) {
        selected = if (packageName in selected) selected - packageName else selected + packageName
    }

    fun toggleProcesses(uid: Int) {
        expandedProcessUid = if (expandedProcessUid == uid) null else uid
    }

    fun stopProcess(process: ClientProcessInfo) {
        pendingStopProcess = null
        scope.launch {
            val stopped =
                withContext(Dispatchers.IO) { AuthorizationManager.stopClientProcess(process.uid, process.pid) }
            if (!stopped) {
                snackbarHostState.showSnackbar(context.getString(R.string.apps_process_stop_failed))
                return@launch
            }

            val remaining = clientProcessesByUid[process.uid].orEmpty().filterNot { it.pid == process.pid }
            clientProcessesByUid = clientProcessesByUid + (process.uid to remaining)
            if (remaining.none { it.allowed }) expandedProcessUid = null
            version++
        }
    }

    /**
     * Changes one app's grant, asking for the device's authentication first when that grant is being created. Revoking
     * needs no proof: it only takes access away.
     */
    fun updateGrant(pi: PackageInfo, grant: Boolean) {
        if (!grant) {
            val result = runCatching { AuthorizationManager.revoke(pi.applicationInfo!!.uid) }
            if (result.exceptionOrNull() is SecurityException) permissionLimited = true
            version++
            return
        }

        val host = context as? FragmentActivity ?: return
        scope.launch {
            if (!GrantAuthenticator.authenticate(host)) return@launch
            val result =
                withContext(Dispatchers.IO) {
                    runCatching { AuthorizationManager.grant(pi.applicationInfo!!.uid) }
                }
            if (result.exceptionOrNull() is SecurityException) permissionLimited = true
            version++
        }
    }

    /**
     * Applies a batch and offers to take it back.
     *
     * Flipping every listed app is one tap and one confirmation, which is a lot of permission to change by accident, so
     * the snackbar that follows carries Undo and puts the same apps back the way they were. A batch the server refused
     * is not reversible and gets no offer to undo it.
     */
    fun applyBatch(grant: Boolean, apps: List<PackageInfo>) {
        scope.launch {
            val host = context as? FragmentActivity ?: return@launch
            if (grant && !GrantAuthenticator.authenticate(host)) return@launch
            val limited = withContext(Dispatchers.IO) { setGrants(apps, grant) }
            if (limited) permissionLimited = true
            version++
            if (limited) return@launch

            val result =
                snackbarHostState.showSnackbar(
                    message =
                        context.resources.getQuantityString(
                            if (grant) R.plurals.app_management_batch_granted
                            else R.plurals.app_management_batch_revoked,
                            apps.size,
                            apps.size,
                        ),
                    actionLabel = context.getString(R.string.action_undo),
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                )
            if (result != SnackbarResult.ActionPerformed) return@launch
            // Turning a revoke back into a grant is a new grant, so it is authenticated too.
            if (!grant && !GrantAuthenticator.authenticate(host)) return@launch
            // Back the other way, over the same apps.
            withContext(Dispatchers.IO) { setGrants(apps, !grant) }
            version++
        }
    }

    /** Grants or revokes every one of [apps], answering whether the server refused any for lack of permission. */
    private fun setGrants(apps: List<PackageInfo>, grant: Boolean): Boolean =
        apps
            .map { pi ->
                runCatching {
                    if (grant) AuthorizationManager.grant(pi.applicationInfo!!.uid)
                    else AuthorizationManager.revoke(pi.applicationInfo!!.uid)
                }
            }
            .any { it.exceptionOrNull() is SecurityException }
}

/**
 * A temporary grant lives in the server's attached process, not in the saved flags. Its app is still holding access, so
 * the Granted filter and the tab count include it. The row keeps the switch off because there is no permanent grant to
 * switch off.
 */
private fun oneTimeGrantNames(
    all: List<PackageInfo>,
    clientProcessesByUid: Map<Int, List<ClientProcessInfo>>,
    permanentGrantedNames: Set<String>,
): Set<String> {
    val namesByUid = all.mapNotNull { pi -> pi.applicationInfo?.uid?.let { uid -> uid to pi.packageName } }.toMap()
    return clientProcessesByUid
        .filterValues { processes -> processes.any { it.allowed } }
        .keys
        .mapNotNull { namesByUid[it] }
        .filterNot { it in permanentGrantedNames }
        .toSet()
}

/** The apps the filter and the search leave, in the chosen order. */
private fun List<PackageInfo>.shownFor(
    query: String,
    order: SortOrder,
    appFilter: AppFilter,
    grantedNames: Set<String>,
    pm: PackageManager,
): List<PackageInfo> {
    val q = query.trim()
    val byFilter =
        when (appFilter) {
            AppFilter.ALL -> this
            AppFilter.GRANTED -> this.filter { it.packageName in grantedNames }
            AppFilter.REVOKED -> this.filter { it.packageName !in grantedNames }
        }
    val filtered =
        if (q.isBlank()) {
            byFilter
        } else {
            byFilter.filter {
                val label = runCatching { it.applicationInfo?.loadLabel(pm)?.toString() ?: "" }.getOrDefault("")
                label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
            }
        }
    // The two timestamps the package manager keeps: when it was installed, and when the
    // APK was last replaced. They differ for anything that has been updated.
    return filtered.sortedForDisplay(order) { appLabel(pm, it) }
}

@Composable
fun AppsScreen(
    bottomPadding: Dp,
    active: Boolean = true,
    warmUp: Boolean = false,
    // Reported so the tab bar can carry it as a badge: the count is worked out here, over the
    // list the server just handed over, and nowhere else has that list.
    onGrantedCount: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    // Remembered for the whole screen rather than per batch, so a second batch replaces
    // the first offer to undo instead of stacking snackbars.
    val snackbarHostState = remember { SnackbarHostState() }
    val state = remember { AppsState(context, scope, snackbarHostState) }
    // The order this list was last left in. Defaults to recently added.
    val sort = rememberAppSort("APPS", SortOrder.RECENTLY_INSTALLED)

    // The list comes from the server, so it has to be re-read when that comes or goes
    // (and the answer while it is down is "there is nothing to list", not an empty page).
    DisposableEffect(Unit) {
        val listener: (ShizukuStateMachine.State) -> Unit = {
            state.running = it == ShizukuStateMachine.State.RUNNING
        }
        ShizukuStateMachine.addListener(listener)
        onDispose { ShizukuStateMachine.removeListener(listener) }
    }

    // Read once per version: either when this is the tab on screen, or once the app has
    // settled after launch, so that the swipe towards it stays cheap and the first visit does
    // not wait for the server to be asked about every package.
    LaunchedEffect(state.running, active, warmUp, state.refreshKey, state.version) {
        if (active || warmUp) state.load()
    }
    LaunchedEffect(state.all, state.version, active, warmUp) { state.deriveGranted(enabled = active || warmUp) }

    val oneTimeNames =
        remember(state.all, state.clientProcessesByUid, state.permanentGrantedNames) {
            oneTimeGrantNames(state.all, state.clientProcessesByUid, state.permanentGrantedNames)
        }
    val grantedNames = state.permanentGrantedNames + oneTimeNames

    LaunchedEffect(grantedNames.size) { onGrantedCount(grantedNames.size) }

    val shown =
        remember(state.all, state.query, sort.order, state.filter, grantedNames) {
            state.all.shownFor(state.query, sort.order, state.filter, grantedNames, pm)
        }

    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            AppsTopBar(state, sort, shown, grantedNames)
            AppsFilterAndSearch(state, grantedCount = grantedNames.size)

            RefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = state::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // Every app is its own card, so they need room between them; the padding
                    // keeps the cards off the edges like the cards on the other tabs.
                    contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shown, key = { it.rowKey() }) { pi ->
                        AppRow(state, pi, oneTime = pi.packageName in oneTimeNames)
                    }
                }

                // While the first read is in flight the rows are stood in for rather than left as
                // a blank page with a spinner over it; the list keeps its shape and the wait is
                // spent looking at where the content will be. A pull is not this case: the rows
                // already there stay, which is why the skeleton asks for an empty list as well.
                if (shown.isEmpty()) {
                    if (state.loading) CenteredMessage { LoadingIndicator() } else AppsEmptyState(state)
                }
            }
        }

        // The undo offer sits above the list and above the floating bar, which is drawn over
        // the page rather than beside it, so the same padding the list uses to clear the bar is
        // what keeps the snackbar from appearing underneath it.
        SnackbarHost(
            hostState = snackbarHostState,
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

    AppsDialogs(state, shown)
}

@Composable
private fun AppsTopBar(
    state: AppsState,
    sort: AppSortState,
    shown: List<PackageInfo>,
    grantedNames: Set<String>,
) {
    val watch = LocalWatch.current
    val selectAll = { state.selected = shown.map { it.packageName }.toSet() }
    // A temporary grant is access too, so an app holding one counts as granted here. Otherwise
    // Toggle all offers to grant it permanently instead of taking the access away.
    val toggleAll: (() -> Unit)? =
        if (shown.isEmpty()) null
        else {
            { state.pendingToggleAll = !shown.all { it.packageName in grantedNames } }
        }
    when {
        state.selectionMode && watch -> WatchSelectionBar(state, selectAll)
        state.selectionMode -> SelectionBar(state, selectAll)
        watch -> WatchAppsBar(state, sort, toggleAll, grantedCount = grantedNames.size)
        else -> AppsBar(state, sort, toggleAll)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchSelectionBar(state: AppsState, selectAll: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Text(
                stringResource(R.string.batch_selected_count, state.selected.size),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = { state.selected = emptySet() }) {
                Icon(Icons.Filled.Close, contentDescription = null)
            }
        },
        actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = null) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuItem(R.string.select_all) {
                        selectAll()
                        menu = false
                    }
                    MenuItem(R.string.grant) {
                        state.pendingBatch = true
                        menu = false
                    }
                    MenuItem(R.string.app_management_action_revoke) {
                        state.pendingBatch = false
                        menu = false
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(state: AppsState, selectAll: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.batch_selected_count, state.selected.size)) },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = { state.selected = emptySet() }) {
                Icon(Icons.Filled.Close, contentDescription = null)
            }
        },
        actions = {
            PillButtonQuiet(onClick = selectAll) { Text(stringResource(R.string.select_all)) }
            PillButtonQuiet(onClick = { state.pendingBatch = true }) {
                Text(stringResource(R.string.grant))
            }
            PillButtonQuiet(onClick = { state.pendingBatch = false }) {
                Text(stringResource(R.string.app_management_action_revoke))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchAppsBar(state: AppsState, sort: AppSortState, toggleAll: (() -> Unit)?, grantedCount: Int) {
    TopAppBar(
        title = { Text(stringResource(R.string.apps), style = MaterialTheme.typography.titleMedium) },
        windowInsets = watchTopAppBarInsets(),
        actions = {
            IconButton(
                onClick = {
                    if (state.searchOpen) state.query = ""
                    state.searchOpen = !state.searchOpen
                }
            ) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search_apps))
            }
            WatchFilterMenu(state, grantedCount)
            WatchMoreMenu(sort, toggleAll)
        },
    )
}

@Composable
private fun WatchFilterMenu(state: AppsState, grantedCount: Int) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(
                Icons.Filled.FilterList,
                contentDescription = stringResource(R.string.apps_filter_title),
                tint =
                    if (state.filter != AppFilter.ALL) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_filter_granted) + "  " + grantedCount) },
                onClick = {
                    state.filter = AppFilter.GRANTED.toggledFrom(state.filter)
                    menu = false
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_filter_revoked) + "  " + (state.all.size - grantedCount)) },
                onClick = {
                    state.filter = AppFilter.REVOKED.toggledFrom(state.filter)
                    menu = false
                },
            )
        }
    }
}

@Composable
private fun WatchMoreMenu(sort: AppSortState, toggleAll: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = null) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (toggleAll != null) {
                MenuItem(R.string.app_management_toggle_all) {
                    menu = false
                    toggleAll()
                }
            }
            SortMenuItems {
                sort.order = it
                menu = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsBar(state: AppsState, sort: AppSortState, toggleAll: (() -> Unit)?) {
    var sortMenu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(stringResource(R.string.apps)) },
        windowInsets = watchTopAppBarInsets(),
        actions = {
            // Long-press and Select all exist for picking individual apps; this is
            // the one-tap version for when every listed app should be flipped.
            if (toggleAll != null) {
                PillButtonQuiet(onClick = toggleAll) { Text(stringResource(R.string.app_management_toggle_all)) }
            }
            TelevisionRefreshButton(state.refreshing, state::refresh)
            IconButton(onClick = { sortMenu = true }) { Icon(Icons.Filled.Sort, contentDescription = null) }
            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                SortMenuItems {
                    sort.order = it
                    sortMenu = false
                }
            }
        },
    )
}

@Composable
private fun MenuItem(@StringRes label: Int, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = onClick)
}

/** The three orders, as menu items. */
@Composable
private fun SortMenuItems(onPick: (SortOrder) -> Unit) {
    MenuItem(R.string.app_management_sort_last_added) { onPick(SortOrder.RECENTLY_INSTALLED) }
    MenuItem(R.string.updated) { onPick(SortOrder.RECENTLY_UPDATED) }
    MenuItem(R.string.app_management_sort_alphabetical) { onPick(SortOrder.ALPHABETICAL) }
}

/** Filter first, search within it: the search box alone cannot say "only what is granted". */
@Composable
private fun AppsFilterAndSearch(state: AppsState, grantedCount: Int) {
    val watch = LocalWatch.current
    if (!watch) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.apps_filter_granted),
                count = grantedCount,
                selected = state.filter == AppFilter.GRANTED,
                onClick = { state.filter = AppFilter.GRANTED.toggledFrom(state.filter) },
            )
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.apps_filter_revoked),
                count = state.all.size - grantedCount,
                selected = state.filter == AppFilter.REVOKED,
                onClick = { state.filter = AppFilter.REVOKED.toggledFrom(state.filter) },
            )
        }
        AppsSearchField(state)
    } else if (state.searchOpen) {
        WatchSearchField(
            query = state.query,
            hint = stringResource(R.string.search_apps),
            onQuery = { state.query = it },
        )
    }
}

/**
 * A search field, not just a text field: Material 3 gives search boxes the fully rounded shape and a quieter outline,
 * so this reads as "search" at a glance instead of as a box someone put a magnifier in.
 */
@Composable
private fun AppsSearchField(state: AppsState) {
    OutlinedTextField(
        value = state.query,
        onValueChange = { state.query = it },
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .televisionTextInput(MaterialTheme.shapes.extraLarge),
        placeholder = { Text(stringResource(R.string.search_apps)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            // Clearing a search is the one thing you always end up wanting.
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppRow(state: AppsState, pi: PackageInfo, oneTime: Boolean) {
    val pm = LocalContext.current.packageManager
    val uid = pi.applicationInfo!!.uid
    val permanentGranted =
        remember(pi.packageName, state.version) {
            runCatching { AuthorizationManager.granted(uid) }.getOrDefault(false)
        }
    // The switch is on while either kind of access is held, so turning it off
    // revokes the temporary grant as well as the permanent one.
    val granted = permanentGranted || oneTime
    val selectionMode = state.selectionMode
    val isSelected = pi.packageName in state.selected
    val processes = state.clientProcessesByUid[uid].orEmpty().filter { it.allowed }
    val expanded = state.expandedProcessUid == uid

    SegmentedCard(
        // A selected row tints its card, so a multi-select pass reads at a
        // glance instead of needing the checkbox to be spotted each time.
        color =
            if (selectionMode && isSelected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
    ) {
        Column {
            ListItem(
                modifier =
                    Modifier.combinedClickable(
                        onClick = {
                            if (selectionMode) state.toggleSelected(pi.packageName) else state.updateGrant(pi, !granted)
                        },
                        onLongClick = { state.toggleSelected(pi.packageName) },
                    ),
                leadingContent = { AppIcon(pi) },
                headlineContent = {
                    Text(runCatching { pi.applicationInfo!!.loadLabel(pm).toString() }.getOrDefault(pi.packageName))
                },
                // The name has the whole first line, so the chip and the switch are on the line
                // under it, with the package name giving way instead.
                supportingContent = {
                    AppRowLine(pi.packageLine()) {
                        // The process count comes first when there is one, then the
                        // same chips every app list carries.
                        if (!selectionMode && processes.isNotEmpty()) {
                            ProcessCountChip(
                                count = processes.size,
                                expanded = expanded,
                                onClick = { state.toggleProcesses(uid) },
                            )
                        }
                        AppStatusChips(pi, hidden = false, oneTime = oneTime)
                        if (selectionMode) {
                            Checkbox(checked = isSelected, onCheckedChange = null)
                        } else {
                            ExpressiveSwitch(
                                checked = granted,
                                onCheckedChange = { checked -> state.updateGrant(pi, checked) },
                            )
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            if (expanded && processes.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                processes.forEach { process ->
                    ClientProcessRow(process = process, onStop = { state.pendingStopProcess = process })
                }
            }
        }
    }
}

/** Says why the page is empty: no server to ask, nothing matching the search, or genuinely no apps. */
@Composable
private fun AppsEmptyState(state: AppsState) {
    val context = LocalContext.current
    CenteredMessage {
        if (!state.running) {
            EmptyText(R.string.apps_needs_shizuku)
            Button(
                modifier = Modifier.padding(top = 12.dp),
                onClick = { ShizukuReceiverStarter.start(context, userInitiated = true, reason = "apps-screen") },
            ) {
                Text(stringResource(R.string.start))
            }
        } else {
            EmptyText(
                when {
                    state.query.isNotBlank() -> R.string.apps_no_match
                    // A filter can legitimately hold nothing, which is not the same as there being no apps at all.
                    state.filter != AppFilter.ALL -> R.string.apps_filter_empty
                    else -> R.string.apps_empty
                }
            )
        }
    }
}

@Composable
private fun EmptyText(@StringRes text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun AppsDialogs(state: AppsState, shown: List<PackageInfo>) {
    if (state.permissionLimited) {
        PermissionLimitedDialog(onDismiss = { state.permissionLimited = false })
    }

    state.pendingToggleAll?.let { grant ->
        BatchDialog(
            grant = grant,
            // Only what is listed: searching first is how you narrow this down.
            message = pluralStringResource(R.plurals.app_management_toggle_all_message, shown.size, shown.size),
            onDismiss = { state.pendingToggleAll = null },
            onConfirm = {
                val target = shown.toList()
                state.pendingToggleAll = null
                state.applyBatch(grant, target)
            },
        )
    }

    state.pendingBatch?.let { grant ->
        BatchDialog(
            grant = grant,
            message =
                pluralStringResource(R.plurals.app_management_batch_message, state.selected.size, state.selected.size),
            onDismiss = { state.pendingBatch = null },
            onConfirm = {
                // Same path as Toggle all, so a hand-picked batch can be taken back
                // just as easily.
                val target = state.all.filter { it.packageName in state.selected }
                state.pendingBatch = null
                state.selected = emptySet()
                state.applyBatch(grant, target)
            },
        )
    }

    state.pendingStopProcess?.let { process -> StopProcessDialog(state, process) }
}

@Composable
private fun PermissionLimitedDialog(onDismiss: () -> Unit) {
    val adbUrl = runCatching { Helps.ADB.get() }.getOrNull().orEmpty()
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.app_management_dialog_adb_is_limited_title)) },
        text = {
            // The string is written for the View UI, which parses its markup. It links the document
            // it names, and the link is inside the markup, so the address is printed under the
            // sentence rather than lost with it.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.app_management_dialog_adb_is_limited_message, adbUrl).stripHtmlTags())
                if (adbUrl.isNotEmpty()) {
                    Text(
                        adbUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = { PillButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun BatchDialog(grant: Boolean, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (grant) R.string.grant_permission else R.string.revoke_permission))
        },
        text = { Text(message) },
        confirmButton = { PillButton(onClick = onConfirm) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun StopProcessDialog(state: AppsState, process: ClientProcessInfo) {
    val pm = LocalContext.current.packageManager
    val label =
        state.all
            .firstOrNull { it.applicationInfo?.uid == process.uid }
            ?.let { runCatching { it.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull() }
            ?: process.packageName.ifBlank { "uid ${process.uid}" }
    AppAlertDialog(
        onDismissRequest = { state.pendingStopProcess = null },
        title = { Text(stringResource(R.string.apps_process_stop_title)) },
        text = { Text(stringResource(R.string.apps_process_stop_message, process.pid, label)) },
        confirmButton = {
            PillButton(onClick = { state.stopProcess(process) }) { Text(stringResource(R.string.apps_process_stop)) }
        },
        dismissButton = {
            PillButtonQuiet(onClick = { state.pendingStopProcess = null }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
