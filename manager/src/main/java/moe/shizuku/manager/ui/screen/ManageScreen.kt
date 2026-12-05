package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.APP_OPS
import moe.shizuku.manager.manage.AppOpChoice
import moe.shizuku.manager.manage.AppOps
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.manage.OpMode
import moe.shizuku.manager.manage.PinnedApps
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.RefreshBox
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.TelevisionRefreshButton
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch

/** The next filter on a watch, where one chip takes the place of five. */
private fun ManageFilter.next(): ManageFilter =
    when (this) {
        ManageFilter.ALL -> ManageFilter.USER
        ManageFilter.USER -> ManageFilter.SYSTEM
        ManageFilter.SYSTEM -> ManageFilter.DISABLED
        ManageFilter.DISABLED -> ManageFilter.HIDDEN
        ManageFilter.HIDDEN -> ManageFilter.ALL
    }

private data class BulkTarget(
    val packageName: String,
    val label: String,
)

private data class BulkRequest(
    val choice: AppOpChoice,
    val mode: OpMode,
    val targets: List<BulkTarget>,
)

private data class BulkOutcome(
    val packageName: String,
    val label: String,
    val changed: Boolean,
)

private data class BulkReport(
    val choice: AppOpChoice,
    val mode: OpMode,
    val outcomes: List<BulkOutcome>,
)

private sealed interface BulkState {
    data class Confirm(val request: BulkRequest) : BulkState

    data class Running(val request: BulkRequest, val completed: Int) : BulkState

    data class Finished(val report: BulkReport) : BulkState
}

/** What the Manage screen holds. Coroutines run in the screen's [scope]. */
private class ManageState(private val context: Context, private val scope: CoroutineScope) {
    var apps by mutableStateOf<List<PackageInfo>>(emptyList())
    var loading by mutableStateOf(true)
    // Pull-to-refresh. While this is set the list is being read again behind the rows
    // already on screen, so the gesture's own indicator stands in for the page spinner
    // and the list never blinks back to blank.
    var refreshing by mutableStateOf(false)
    var refreshKey by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var sortMenu by mutableStateOf(false)
    var filter by mutableStateOf(ManageFilter.ALL)
    // Bumped whenever something changed, to re-read the list (a removed app belongs under
    // a different filter afterwards).
    var version by mutableIntStateOf(0)
    // Selecting apps is its own mode: while it is open the rows pick apps instead of
    // opening them, and the batch editor applies one app op to the whole set.
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var pinned by mutableStateOf(PinnedApps.all())
    var bulkPicker by mutableStateOf(false)
    var bulkState by mutableStateOf<BulkState?>(null)

    // Which version the list has been read for, so that opening this screen twice cannot read
    // it twice: the second read would put the cost back on a screen that already has an
    // answer.
    private var loadedFor by mutableIntStateOf(-1)

    // Worked out off the main thread, and once per loaded list: it is a package manager
    // question per app, and the chip needs its size before anyone picks it.
    var launcherless by mutableStateOf(emptySet<String>())
    private var derivedFor by mutableIntStateOf(-1)

    suspend fun load() {
        // A pull starts from a list that is already on screen, so it is the one case that
        // skips the guard: reading again is the whole point of the gesture. Every other
        // trigger still waits until its version is the one that was read.
        if (!refreshing && loadedFor == version) return

        loading = true
        if (BuildConfig.DEBUG) Log.d(AppConstants.TAG, "Manage: reading the installed packages")
        apps =
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION") InstalledPackages.all(context, PackageManager.MATCH_UNINSTALLED_PACKAGES)
            }
        loadedFor = version
        loading = false
        refreshing = false
    }

    suspend fun loadLauncherless() {
        val current = apps
        if (current.isEmpty()) {
            launcherless = emptySet()
            return
        }
        if (derivedFor == version) return
        launcherless = withContext(Dispatchers.IO) { InstalledPackages.launcherless(context, current) }
        derivedFor = version
    }

    fun refresh() {
        refreshing = true
        // The hidden set is worked out per list, so a re-read has to ask for it
        // again too: a pull is how you pick up an app installed elsewhere.
        derivedFor = -1
        refreshKey++
    }

    fun endSelection() {
        selecting = false
        selected = emptySet()
    }

    fun toggleSelected(packageName: String) {
        selected = if (packageName in selected) selected - packageName else selected + packageName
    }

    fun togglePin(packageName: String) {
        val nowPinned = PinnedApps.toggle(packageName)
        pinned = if (nowPinned) pinned + packageName else pinned - packageName
        if (nowPinned) selected = selected - packageName
    }

    fun beginBulk(choice: AppOpChoice, mode: OpMode, label: (PackageInfo) -> String) {
        bulkPicker = false
        val targets =
            selected
                .map { packageName ->
                    val info = apps.firstOrNull { it.packageName == packageName }
                    BulkTarget(packageName = packageName, label = info?.let(label) ?: packageName)
                }
                .sortedBy { it.label.lowercase() }
        if (targets.isNotEmpty()) {
            bulkState = BulkState.Confirm(BulkRequest(choice, mode, targets))
        }
    }

    // Runs the reviewed batch one verified write at a time, updating progress after each
    // app and keeping every outcome for the result screen.
    fun applyBulk(request: BulkRequest) {
        if (request.targets.isEmpty()) return
        bulkState = BulkState.Running(request, 0)
        scope.launch {
            val outcomes = mutableListOf<BulkOutcome>()
            for (target in request.targets) {
                val changed =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                AppOps.setOp(target.packageName, request.choice.name, request.mode)
                            }
                            .getOrDefault(false)
                    }
                outcomes += BulkOutcome(target.packageName, target.label, changed)
                bulkState = BulkState.Running(request, outcomes.size)
            }
            endSelection()
            bulkState = BulkState.Finished(BulkReport(request.choice, request.mode, outcomes))
        }
    }
}

/**
 * The Manage tab: every installed app, and behind each one the things that are normally only reachable from a computer
 * system permissions, app ops, run state and battery policy.
 *
 * Unlike the Apps tab this list is read straight from the local package manager, so it works with Shizuku stopped; only
 * the rows that change something need the server, and they say so instead of failing.
 */
@Composable
fun ManageScreen(
    bottomPadding: Dp,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    val state = remember { ManageState(context, scope) }
    // The order this list was last left in. Defaults to A-Z.
    val sort = rememberAppSort("APP_OPS")
    // The open app is remembered across rotation, like the tab itself: coming back should
    // not drop you out of the app you were reading.
    var openPackage by rememberSaveable { mutableStateOf<String?>(null) }

    // Reading every installed package, and then asking about each one, is the most expensive
    // thing this app does, which is why it happens on open rather than for a page nobody asked
    // for: this screen is a tile on the Labs tab, so it exists only once somebody opened it,
    // and the placeholder rows stand in while it reads.
    LaunchedEffect(state.version, state.refreshKey) { state.load() }
    LaunchedEffect(state.apps, state.version) { state.loadLauncherless() }

    val kinds = remember(state.apps) { PackageKinds(state.apps) }
    val removedPackages =
        remember(state.apps) { state.apps.filter { it.applicationInfo == null }.map { it.packageName }.toSet() }

    val shown =
        remember(state.apps, state.query, sort.order, state.filter, kinds, state.launcherless, state.pinned) {
            val byFilter = kinds.select(state.filter, state.launcherless)
            val trimmed = state.query.trim()
            val filtered =
                if (trimmed.isBlank()) {
                    byFilter
                } else {
                    byFilter.filter {
                        appLabel(pm, it).contains(trimmed, ignoreCase = true) ||
                            it.packageName.contains(trimmed, ignoreCase = true)
                    }
                }
            // The chosen order first, then pinned apps on top of it with a stable sort, so the
            // order inside each group is still the one that was asked for.
            filtered.sortedForDisplay(sort.order) { appLabel(pm, it) }.sortedBy { it.packageName !in state.pinned }
        }

    if (state.selecting) BackHandler(onBack = state::endSelection)

    val open = openPackage
    if (open != null) {
        BackHandler { openPackage = null }
        AppDetailScreen(
            packageName = open,
            bottomPadding = bottomPadding,
            onBack = { openPackage = null },
            onChanged = { state.version++ },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ManageTopBar(state, shown, sort, onBack)
        FilterRow(state, kinds)
        ManageSearch(state)

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            RefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = state::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        PaddingValues(
                            start = 16.dp,
                            top = 4.dp,
                            end = 16.dp,
                            bottom = bottomPadding + if (state.selecting) SelectionBarHeight else 0.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shown, key = { it.rowKey() }) { pi ->
                        ManageRow(
                            state,
                            pi,
                            removed = pi.packageName in removedPackages,
                            onOpen = { openPackage = pi.packageName },
                        )
                    }
                }

                // While the first read is in flight the rows are stood in for rather than left
                // as a blank page with a spinner over it; the list keeps its shape and the wait
                // is spent looking at where the content will be. A pull is not this case: the
                // rows already there stay, which is why the skeleton asks for an empty list too.
                if (shown.isEmpty()) {
                    CenteredMessage {
                        if (state.loading) LoadingIndicator() else EmptyManageMessage(state)
                    }
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )

            if (state.selecting) SelectionBar(state, Modifier.align(Alignment.BottomCenter))
        }
    }

    if (state.bulkPicker) {
        BulkOpDialog(
            count = state.selected.size,
            onDismiss = { state.bulkPicker = false },
            onApply = { choice, mode -> state.beginBulk(choice, mode) { appLabel(pm, it) } },
        )
    }

    when (val bulk = state.bulkState) {
        is BulkState.Confirm ->
            BulkConfirmDialog(
                request = bulk.request,
                onDismiss = { state.bulkState = null },
                onConfirm = { state.applyBulk(bulk.request) },
            )

        is BulkState.Running -> BulkProgressDialog(bulk)
        is BulkState.Finished ->
            BulkResultDialog(
                report = bulk.report,
                onDismiss = { state.bulkState = null },
            )

        null -> Unit
    }
}

/** Room left under the list for the selection bar. */
private val SelectionBarHeight = 88.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManageTopBar(
    state: ManageState,
    shown: List<PackageInfo>,
    sort: AppSortState,
    onBack: (() -> Unit)?,
) {
    val watch = LocalWatch.current
    TopAppBar(
        title = {
            Text(
                if (state.selecting) {
                    stringResource(R.string.batch_selected_count, state.selected.size)
                } else {
                    stringResource(R.string.app_ops)
                },
                style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                maxLines = if (watch) 1 else Int.MAX_VALUE,
                overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
        },
        windowInsets = watchTopAppBarInsets(),
        // Shown when this is opened from the Labs list rather than being the page: it is a
        // detail over the tabs then, with no bar underneath to go back to.
        navigationIcon = {
            if (state.selecting) {
                IconButton(onClick = state::endSelection) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.manage_selection_close),
                    )
                }
            } else if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                    )
                }
            }
        },
        actions = {
            if (state.selecting) {
                SelectAllButton(state, shown)
            } else {
                IconButton(
                    onClick = { state.selecting = true },
                    enabled = shown.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Filled.Checklist,
                        contentDescription = stringResource(R.string.manage_select),
                    )
                }
                TelevisionRefreshButton(state.refreshing, state::refresh)
                SortMenu(state, sort)
            }
        },
    )
}

/**
 * Select all is scoped to what is shown, so a search or filter is a way to pick a subset instead of tapping every row.
 */
@Composable
private fun SelectAllButton(state: ManageState, shown: List<PackageInfo>) {
    val selectableNames = shown.mapTo(HashSet()) { it.packageName } - state.pinned
    val allShownSelected = selectableNames.isNotEmpty() && state.selected.containsAll(selectableNames)
    IconButton(
        onClick = {
            state.selected =
                if (allShownSelected) state.selected - selectableNames else state.selected + selectableNames
        },
        enabled = selectableNames.isNotEmpty(),
    ) {
        Icon(
            Icons.Filled.SelectAll,
            contentDescription =
                stringResource(if (allShownSelected) R.string.manage_clear_selection else R.string.manage_select_all),
        )
    }
}

@Composable
private fun SortMenu(state: ManageState, sort: AppSortState) {
    fun choose(order: SortOrder) {
        sort.order = order
        state.sortMenu = false
    }
    IconButton(onClick = { state.sortMenu = true }) { Icon(Icons.Filled.Sort, contentDescription = null) }
    DropdownMenu(expanded = state.sortMenu, onDismissRequest = { state.sortMenu = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.app_management_sort_alphabetical)) },
            onClick = { choose(SortOrder.ALPHABETICAL) },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.app_management_sort_last_added)) },
            onClick = { choose(SortOrder.RECENTLY_INSTALLED) },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.updated)) },
            onClick = { choose(SortOrder.RECENTLY_UPDATED) },
        )
    }
}

/**
 * Each chip gets an equal slot and shrinks its label to fit. A wide font changes the text size, not the number of rows.
 * On a watch the five choices become one chip and a menu: five chips and a search button left the chosen one with no
 * room for its name.
 */
@Composable
private fun FilterRow(state: ManageState, kinds: PackageKinds) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (LocalWatch.current) {
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(state.filter.labelRes()),
                count = kinds.count(state.filter, state.launcherless),
                selected = true,
                onClick = { state.filter = state.filter.next() },
            )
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
        } else {
            ManageFilter.entries.forEach { option ->
                AppFilterChip(
                    modifier = Modifier.weight(1f),
                    label = stringResource(option.labelRes()),
                    count = kinds.count(option, state.launcherless),
                    selected = state.filter == option,
                    onClick = { state.filter = option },
                )
            }
        }
    }
}

@Composable
private fun ManageSearch(state: ManageState) {
    if (LocalWatch.current) {
        if (state.searchOpen) {
            WatchSearchField(
                query = state.query,
                hint = stringResource(R.string.search_apps),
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
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .televisionTextInput(MaterialTheme.shapes.extraLarge),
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
private fun ManageRow(state: ManageState, pi: PackageInfo, removed: Boolean, onOpen: () -> Unit) {
    val pm = LocalContext.current.packageManager
    val isPinned = pi.packageName in state.pinned
    SegmentedCard {
        SegmentedListItem(
            onClick = { if (state.selecting) state.toggleSelected(pi.packageName) else onOpen() },
            leadingContent = {
                // A removed app has no icon to load the row keeps the
                // space so the labels stay aligned with the rest.
                if (removed) Box(modifier = Modifier.padding(20.dp)) else AppIcon(pi)
            },
            headlineContent = { Text(appLabel(pm, pi)) },
            // The name has the whole first line; the package, the chips and the arrow share the
            // line under it, and the package gives way.
            supportingContent = {
                AppRowLine(pi.packageLine()) {
                    // The same chips every app list carries, worked out in one
                    // place: what kind of app it is, and what is worth
                    // knowing about it.
                    AppStatusChips(
                        pi,
                        hidden = pi.packageName in state.launcherless,
                        removed = removed,
                    )
                    IconButton(onClick = { state.togglePin(pi.packageName) }) {
                        Icon(
                            Icons.Outlined.PushPin,
                            contentDescription = stringResource(if (isPinned) R.string.unpin_app else R.string.pin_app),
                            tint =
                                if (isPinned) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                    if (!state.selecting) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            trailingContent =
                if (state.selecting) {
                    { Checkbox(checked = pi.packageName in state.selected, onCheckedChange = null) }
                } else {
                    null
                },
            // Centred, so the chip and the arrow sit against the row rather than
            // level with its first line, and the row's own padding keeps them off
            // the card's edge.
            centerSlots = true,
        )
    }
}

@Composable
private fun EmptyManageMessage(state: ManageState) {
    Text(
        text =
            stringResource(
                when {
                    state.query.isNotBlank() -> R.string.apps_no_match
                    state.filter != ManageFilter.ALL -> R.string.manage_filter_empty
                    else -> R.string.manage_empty
                }
            ),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun SelectionBar(state: ManageState, modifier: Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.batch_selected_count, state.selected.size),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            PillButton(
                onClick = { state.bulkPicker = true },
                enabled = state.selected.isNotEmpty(),
            ) {
                Text(stringResource(R.string.set_app_op))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulkOpDialog(
    count: Int,
    onDismiss: () -> Unit,
    onApply: (AppOpChoice, OpMode) -> Unit,
) {
    var selectedOp by remember { mutableStateOf<AppOpChoice?>(null) }
    var selectedMode by remember { mutableStateOf<OpMode?>(null) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_app_op)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.batch_selected_count, count),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.manage_bulk_note),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.manage_bulk_pinned_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(APP_OPS, key = { it.name }) { choice ->
                        ChoiceRow(
                            selected = selectedOp?.name == choice.name,
                            label = stringResource(choice.label),
                            supporting = stringResource(choice.note),
                            onClick = { selectedOp = choice },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.manage_bulk_mode),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OpMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(opModeLabel(mode)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            PillButton(
                onClick = {
                    val choice = selectedOp
                    val mode = selectedMode
                    if (choice != null && mode != null) onApply(choice, mode)
                },
                enabled = selectedOp != null && selectedMode != null,
            ) {
                Text(stringResource(R.string.manage_bulk_review))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun BulkConfirmDialog(
    request: BulkRequest,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_bulk_confirm_title)) },
        text = {
            Column {
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_op,
                            stringResource(request.choice.label),
                        )
                )
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_mode,
                            opModeLabel(request.mode),
                        )
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_targets,
                            request.targets.size,
                        ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.manage_bulk_confirm_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(request.targets, key = { it.packageName }) { target ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(
                                text = target.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = target.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            PillButton(onClick = onConfirm) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun BulkProgressDialog(state: BulkState.Running) {
    val total = state.request.targets.size
    AppAlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.manage_bulk_progress_title)) },
        text = {
            Column {
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_op,
                            stringResource(state.request.choice.label),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_mode,
                            opModeLabel(state.request.mode),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = {
                        if (total == 0) 0f else state.completed.toFloat() / total
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.labs_bulk_progress, state.completed, total))
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun BulkResultDialog(report: BulkReport, onDismiss: () -> Unit) {
    val changed = report.outcomes.count { it.changed }
    val failed = report.outcomes.size - changed
    var failuresOnly by remember(report) { mutableStateOf(false) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_bulk_result_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.labs_bulk_result_summary, changed, failed),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_op,
                            stringResource(report.choice.label),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text =
                        stringResource(
                            R.string.manage_bulk_confirm_mode,
                            opModeLabel(report.mode),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (failed > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FilterChip(
                        selected = failuresOnly,
                        onClick = { failuresOnly = !failuresOnly },
                        label = { Text(stringResource(R.string.manage_bulk_failures_only)) },
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    val shown =
                        if (failuresOnly) {
                            report.outcomes.filterNot { it.changed }
                        } else {
                            report.outcomes
                        }
                    items(shown, key = { it.packageName }) { outcome ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = outcome.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = outcome.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text =
                                    stringResource(
                                        if (outcome.changed) {
                                            R.string.manage_bulk_result_changed
                                        } else {
                                            R.string.manage_bulk_result_failed
                                        }
                                    ),
                                style = MaterialTheme.typography.labelLarge,
                                color =
                                    if (outcome.changed) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                            )
                        }
                    }
                }
                if (failed > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.manage_bulk_result_failed_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            PillButton(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun opModeLabel(mode: OpMode): String =
    stringResource(
        when (mode) {
            OpMode.DEFAULT -> R.string.default_label
            OpMode.ALLOW -> R.string.allow
            OpMode.IGNORE -> R.string.app_op_mode_ignore
            OpMode.DENY -> R.string.deny
        }
    )
