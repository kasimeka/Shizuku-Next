package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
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
import moe.shizuku.manager.manage.Activities
import moe.shizuku.manager.manage.ActivityFavorites
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.ui.component.ActivityStatusLabels
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChipEmphasis
import moe.shizuku.manager.ui.component.IntentDraft
import moe.shizuku.manager.ui.component.IntentForm
import moe.shizuku.manager.ui.component.IntentOperation
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.StatusChip
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.statusChipMinWidth
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import rikka.core.util.ClipboardUtils

/** Which half of the screen: what apps declare, or an intent written by hand. */
private enum class ActivitiesTab {
    LIST,
    BUILDER,
}

/** What a start came to, as the note to show, or null when it went through. */
@StringRes
internal fun Activities.Outcome.problem(@StringRes refused: Int): Int? =
    when (this) {
        Activities.Outcome.STARTED,
        Activities.Outcome.ELEVATED -> null
        Activities.Outcome.NO_SHELL -> R.string.activities_needs_shizuku
        Activities.Outcome.REFUSED -> refused
    }

/** Both lists, the intent being written, and where on the screen the person is. */
@Stable
private class ActivitiesState(
    private val context: Context,
    private val scope: CoroutineScope,
    tabState: MutableState<ActivitiesTab>,
) {
    var apps by mutableStateOf<List<PackageInfo>>(emptyList())
    var chosen by mutableStateOf<String?>(null)
    var activities by mutableStateOf<List<Activities.Activity>>(emptyList())
    var loading by mutableStateOf(true)
    var activitiesLoading by mutableStateOf(false)
    var query by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var message by mutableStateOf<Int?>(null)
    val saved = SavedActivities(scope)
    // The activity whose whole name is being shown. A row has one line for a package and a class,
    // which is not enough for either of them, and the name is the thing needed to find the
    // activity anywhere else - in a manifest, in another log, in a bug report.
    var details by mutableStateOf<Activities.Activity?>(null)
    var version by mutableIntStateOf(0)

    // Saved by the caller, because it is a place somebody chose to be rather than a step in a flow.
    var tab by tabState
    val draft = IntentDraft()

    // Whether the builder has sent the list out to fetch it a component. The list is the picker:
    // it browses and searches every activity on the device already, and a second one inside a
    // dialog would be the same screen with less room.
    var picking by mutableStateOf(false)

    suspend fun loadApps() {
        loading = true
        apps =
            withContext(Dispatchers.IO) {
                InstalledPackages.all(context, PackageManager.GET_ACTIVITIES)
                    // An app with no activities has nothing to show here, and there are a few.
                    .filter { !it.activities.isNullOrEmpty() }
            }
        loading = false
    }

    suspend fun loadActivities(packageName: String) {
        activitiesLoading = true
        message = null
        activities = withContext(Dispatchers.IO) { Activities.of(context, packageName) }
        activitiesLoading = false
    }

    fun choose(packageName: String) {
        query = ""
        message = null
        chosen = packageName
    }

    fun leaveApp() {
        chosen = null
        query = ""
        message = null
    }

    fun backToBuilder() {
        picking = false
        tab = ActivitiesTab.BUILDER
    }

    fun pick() {
        picking = true
        tab = ActivitiesTab.LIST
    }

    /**
     * Fills the builder from an activity, and goes back to it.
     *
     * Both halves of the component, because the class name on its own is ambiguous and the package on its own is not an
     * activity.
     */
    fun prefill(activity: Activities.Activity) {
        draft.prefill(activity.packageName, activity.name)
        backToBuilder()
    }

    /** Sends what the form holds, and says what happened when it is worth saying. */
    fun send() {
        if (!draft.sendable()) {
            draft.message = R.string.intent_nothing
            return
        }
        val intent = draft.build()
        val broadcast = draft.operation == IntentOperation.BROADCAST
        scope.launch {
            val outcome =
                withContext(Dispatchers.IO) {
                    if (broadcast) Activities.broadcast(context, intent) else Activities.launch(context, intent)
                }
            draft.message =
                outcome.problem(if (broadcast) R.string.intent_broadcast_refused else R.string.intent_refused)
        }
    }

    fun start(activity: Activities.Activity) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { Activities.launch(context, activity) }
            message = outcome.problem(R.string.activities_refused)
        }
    }

    /**
     * Opens a saved activity.
     *
     * Read back first, because what a row needs to open one is not the name alone: an exported activity is started
     * directly and one the app kept to itself goes by way of the assistant, and which of the two it is lives in the
     * manifest rather than in the saved record.
     */
    fun startSaved(entry: ActivityFavorites.Saved) {
        scope.launch {
            val activity = withContext(Dispatchers.IO) { Activities.one(context, entry.packageName, entry.name) }

            // While the builder is waiting for a component this list is its picker here too.
            if (activity != null && picking) {
                prefill(activity)
                return@launch
            }

            val text =
                if (activity == null) {
                    R.string.activities_gone
                } else {
                    withContext(Dispatchers.IO) { Activities.launch(context, activity) }
                        .problem(R.string.activities_refused)
                }

            // A toast rather than the note row inside the other list: this one is tapped from the
            // apps list, where there is no line reserved for an answer.
            text?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        }
    }
}

/**
 * The activities somebody saved, newest first. Shown above the apps, because the reason to save one is to reach it
 * again without finding its app first.
 */
@Stable
private class SavedActivities(private val scope: CoroutineScope) {
    var list by mutableStateOf<List<ActivityFavorites.Saved>>(emptyList())
        private set

    suspend fun load() {
        list = withContext(Dispatchers.IO) { ActivityFavorites.all() }
    }

    /** Saves an activity, or takes it out of the saved list when it is already there. */
    fun toggle(activity: Activities.Activity) {
        scope.launch { list = withContext(Dispatchers.IO) { ActivityFavorites.toggle(activity) } }
    }

    fun remove(entry: ActivityFavorites.Saved) {
        scope.launch { list = withContext(Dispatchers.IO) { ActivityFavorites.remove(entry.packageName, entry.name) } }
    }
}

/** What the intent would reach, asked of the package manager rather than guessed. */
private suspend fun lookUpTargets(context: Context, draft: IntentDraft) {
    val intent = if (draft.sendable()) draft.build() else null
    val broadcast = draft.operation == IntentOperation.BROADCAST
    draft.targets =
        if (intent == null) emptyList()
        else withContext(Dispatchers.IO) { Activities.targets(context, intent, broadcast) }
}

private fun copyName(context: Context, text: String) {
    if (ClipboardUtils.put(context, text)) {
        Toast.makeText(context, R.string.activities_copied, Toast.LENGTH_SHORT).show()
    }
}

private fun List<PackageInfo>.sortedMatching(query: String, pm: PackageManager): List<PackageInfo> {
    val trimmed = query.trim()
    val filtered =
        if (trimmed.isBlank()) {
            this
        } else {
            this.filter {
                appLabel(pm, it).contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
    return filtered.sortedBy { appLabel(pm, it).lowercase() }
}

/**
 * Two lists: the apps, then the activities one of them declares.
 *
 * A level rather than a screen of its own, because the second list means nothing without the app it belongs to, and
 * going back should land on the picker rather than on the grid.
 *
 * The chips are the whole point of the second list. "Not exported" is the interesting case and the reason this screen
 * exists: it is an activity the app never meant anybody else to open, and it is the one that cannot be started the
 * ordinary way.
 */
@Composable
fun ActivitiesScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tabState = rememberSaveable { mutableStateOf(ActivitiesTab.LIST) }
    val state = remember { ActivitiesState(context, scope, tabState) }

    LaunchedEffect(state.version) { state.loadApps() }
    LaunchedEffect(state.chosen) { state.chosen?.let { state.loadActivities(it) } }

    // Read again whenever the first list is what is on screen, which is where the saved rows are:
    // a star toggled inside one app is only visible there once somebody comes back to it.
    LaunchedEffect(state.chosen == null) { if (state.chosen == null) state.saved.load() }

    // Keyed on the fields, because the answer only changes when one of them does.
    LaunchedEffect(state.draft.lookupKey()) { lookUpTargets(context, state.draft) }

    // Back leaves the activities before it leaves the screen, which is the order the two lists
    // were walked in. On the form there is no level to leave, so the screen is what back closes -
    // and a picker that was opened from the form goes back to it rather than closing it.
    BackHandler(enabled = state.tab == ActivitiesTab.LIST && (state.chosen != null || state.picking)) {
        if (state.picking) state.backToBuilder() else state.leaveApp()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ActivitiesTopBar(state, onBack)

        // Two halves of one question, so one screen with two tabs rather than two doors on the
        // grid: what this app can open, and what to open.
        PrimaryTabRow(selectedTabIndex = state.tab.ordinal) {
            Tab(
                selected = state.tab == ActivitiesTab.LIST,
                onClick = { state.tab = ActivitiesTab.LIST },
                text = { Text(stringResource(R.string.tab_activities)) },
            )
            Tab(
                selected = state.tab == ActivitiesTab.BUILDER,
                // Reached by hand, so the picker that may have been opened from the form is
                // no longer being waited on.
                onClick = state::backToBuilder,
                text = { Text(stringResource(R.string.tab_intent_builder)) },
            )
        }

        if (state.tab == ActivitiesTab.BUILDER) {
            // The list is the picker: it already browses and searches every activity on the
            // device, and a second one inside a dialog would be the same screen with less room.
            IntentForm(draft = state.draft, bottomPadding = bottomPadding, onPick = state::pick)
        } else {
            ActivitiesSearch(state)
            ActivitiesLists(state, bottomPadding)
        }
    }

    state.details?.let { activity ->
        ActivityDetailsDialog(
            activity = activity,
            onOpen = {
                state.details = null
                state.start(activity)
            },
            onCopy = { copyName(context, activity.name) },
            onBuild = {
                state.details = null
                state.prefill(activity)
            },
            onDismiss = { state.details = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActivitiesTopBar(state: ActivitiesState, onBack: () -> Unit) {
    val pm = LocalContext.current.packageManager
    val packageName = state.chosen
    val apps = state.apps
    val appLabelText =
        remember(packageName, apps) {
            packageName?.let { name -> apps.firstOrNull { it.packageName == name } }?.let { appLabel(pm, it) }
                ?: packageName.orEmpty()
        }
    val onList = state.tab == ActivitiesTab.LIST
    TopAppBar(
        title = {
            Column {
                Text(
                    when {
                        !onList -> stringResource(R.string.tab_intent_builder)
                        state.picking -> stringResource(R.string.intent_choose_activity)
                        packageName == null -> stringResource(R.string.tab_activities)
                        else -> appLabelText
                    },
                    style =
                        if (LocalWatch.current) MaterialTheme.typography.titleSmall
                        else MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The count belongs to the list; the form has nothing to count.
                if (onList) {
                    Text(
                        text =
                            if (packageName == null) {
                                pluralStringResource(R.plurals.activities_apps_count, apps.size, apps.size)
                            } else {
                                pluralStringResource(
                                    R.plurals.activities_count,
                                    state.activities.size,
                                    state.activities.size,
                                )
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(
                onClick = {
                    when {
                        state.picking -> state.backToBuilder()
                        !onList || packageName == null -> onBack()
                        else -> state.leaveApp()
                    }
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
        },
        actions = { ActivitiesActions(state) },
    )
}

@Composable
private fun ActivitiesActions(state: ActivitiesState) {
    if (LocalWatch.current && state.tab == ActivitiesTab.LIST && !state.picking) {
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
    // Only where there is something to send.
    if (state.tab == ActivitiesTab.BUILDER) {
        IconButton(onClick = state::send) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription =
                    stringResource(
                        if (state.draft.operation == IntentOperation.BROADCAST) {
                            R.string.intent_send_broadcast
                        } else {
                            R.string.start
                        }
                    ),
            )
        }
    }
}

@Composable
private fun ActivitiesSearch(state: ActivitiesState) {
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
private fun ActivitiesLists(state: ActivitiesState, bottomPadding: Dp) {
    val pm = LocalContext.current.packageManager
    val query = state.query
    val shownApps = remember(state.apps, query) { state.apps.sortedMatching(query, pm) }
    val shownActivities =
        remember(state.activities, query) {
            val trimmed = query.trim()
            if (trimmed.isBlank()) {
                state.activities
            } else {
                state.activities.filter {
                    it.title.contains(trimmed, ignoreCase = true) || it.name.contains(trimmed, ignoreCase = true)
                }
            }
        }
    val shownSaved =
        remember(state.saved.list, query) {
            val trimmed = query.trim()
            if (trimmed.isBlank()) {
                state.saved.list
            } else {
                state.saved.list.filter {
                    it.title.contains(trimmed, ignoreCase = true) ||
                        it.name.contains(trimmed, ignoreCase = true) ||
                        it.packageName.contains(trimmed, ignoreCase = true)
                }
            }
        }
    val savedKeys = remember(state.saved.list) { state.saved.list.mapTo(HashSet()) { it.key } }
    val onApps = state.chosen == null

    Box(modifier = Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onApps) appsList(state, shownSaved, shownApps) else activitiesList(state, shownActivities, savedKeys)
        }

        val busy = if (onApps) state.loading else state.activitiesLoading
        // The saved rows are part of the first list, so a query that only finds one of those
        // has found something, and the empty answer is only right when both are empty.
        val nothing = if (onApps) shownApps.isEmpty() && shownSaved.isEmpty() else shownActivities.isEmpty()
        when {
            busy -> CenteredMessage { LoadingIndicator() }
            nothing ->
                CenteredMessage {
                    Text(
                        text =
                            stringResource(
                                when {
                                    query.isNotBlank() -> R.string.apps_no_match
                                    onApps -> R.string.apps_empty
                                    else -> R.string.activities_empty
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

private fun LazyListScope.appsList(
    state: ActivitiesState,
    shownSaved: List<ActivityFavorites.Saved>,
    shownApps: List<PackageInfo>,
) {
    if (shownSaved.isNotEmpty()) {
        item(key = "saved_heading") { Note(stringResource(R.string.activities_saved)) }

        items(shownSaved, key = { "saved:" + it.key }) { entry ->
            SavedRow(entry, pi = state.apps.firstOrNull { it.packageName == entry.packageName }, state)
        }

        // Named, because a saved row and an app row are different things and the
        // first one under the wrong heading would read as an app.
        item(key = "apps_heading") { Note(stringResource(R.string.apps)) }
    }

    items(shownApps, key = { it.rowKey() }) { pi -> AppPickRow(pi, onClick = { state.choose(pi.packageName) }) }
}

private fun LazyListScope.activitiesList(
    state: ActivitiesState,
    shownActivities: List<Activities.Activity>,
    savedKeys: Set<String>,
) {
    state.message?.let { text -> item { Note(stringResource(text), error = true) } }

    item { Note(stringResource(if (state.picking) R.string.intent_picking else R.string.activities_long_press)) }

    items(shownActivities, key = { it.name }) { activity ->
        ActivityRow(
            activity = activity,
            saved = activity.key in savedKeys,
            // While the builder is waiting for a component this list is
            // its picker, so a tap fills the form instead of starting the
            // activity: the same list answering the question that is open.
            onClick = { if (state.picking) state.prefill(activity) else state.start(activity) },
            onLongClick = { state.details = activity },
            onToggleSaved = { state.saved.toggle(activity) },
        )
    }
}

@Composable
private fun SavedRow(entry: ActivityFavorites.Saved, pi: PackageInfo?, state: ActivitiesState) {
    SegmentedCard {
        ListItem(
            modifier = Modifier.clickable { state.startSaved(entry) },
            leadingContent = {
                if (pi != null) AppIcon(pi) else Icon(Icons.Filled.Star, contentDescription = null)
            },
            headlineContent = { Text(entry.title) },
            supportingContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingContent = {
                IconButton(onClick = { state.saved.remove(entry) }) {
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = stringResource(R.string.activities_unsave),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun AppPickRow(pi: PackageInfo, onClick: () -> Unit) {
    val pm = LocalContext.current.packageManager
    SegmentedCard {
        ListItem(
            modifier = Modifier.clickable(onClick = onClick),
            leadingContent = { AppIcon(pi) },
            headlineContent = { Text(appLabel(pm, pi)) },
            supportingContent = { Text(pi.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // A count, not a state: left to size to its own digits
                    // rather than given the status chips' width.
                    StatusChip(text = (pi.activities?.size ?: 0).toString())
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@StringRes
private fun Activities.Activity.stateLabel(): Int =
    when {
        launcher -> R.string.activities_launcher
        exported -> R.string.activities_exported
        else -> R.string.activities_not_exported
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActivityRow(
    activity: Activities.Activity,
    saved: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSaved: () -> Unit,
) {
    SegmentedCard {
        ListItem(
            modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
            headlineContent = { Text(activity.title) },
            supportingContent = { Text(activity.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StatusChip(
                        // Launcher, Exported and Not exported are the labels
                        // this list can show, and the chips are all as wide as
                        // the longest of them so the column lines up.
                        minWidth = statusChipMinWidth(ActivityStatusLabels),
                        text = stringResource(activity.stateLabel()),
                        emphasis =
                            if (activity.launcher || !activity.exported) ChipEmphasis.SOFT else ChipEmphasis.NONE,
                    )
                    IconButton(onClick = onToggleSaved) {
                        Icon(
                            if (saved) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription =
                                stringResource(if (saved) R.string.activities_unsave else R.string.save),
                            tint =
                                if (saved) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/**
 * The whole of one activity: the names that do not fit on a row, and the two things worth doing with them.
 *
 * The class name is the point of it. A row can only ever show the front of a package name, and the full one is what
 * identifies the activity - it is what goes in `am start -n`, what a manifest is searched for, and what somebody
 * pasting this into a bug report needs.
 */
@Composable
private fun ActivityDetailsDialog(
    activity: Activities.Activity,
    onOpen: () -> Unit,
    onCopy: (String) -> Unit,
    onBuild: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(activity.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailLine(stringResource(R.string.package_label), activity.packageName)
                DetailLine(stringResource(R.string.activities_detail_activity), activity.name)
                DetailLine(
                    stringResource(R.string.activities_detail_state),
                    stringResource(activity.stateLabel()),
                )
            }
        },
        confirmButton = {
            PillButton(onClick = onOpen) { Text(stringResource(R.string.activities_open)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButtonQuiet(onClick = { onCopy(activity.name) }) {
                    Text(stringResource(R.string.copy))
                }
                // The way from here into the builder: this dialog is where the whole component
                // name is readable, so it is where somebody decides they want to send it
                // something rather than just open it.
                PillButtonQuiet(onClick = onBuild) {
                    Text(stringResource(R.string.activities_edit_as_intent))
                }
            }
        },
    )
}

/** One line of the dialog: what the value is, then the value, whole and wrapping. */
@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color =
            if (error) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
    )
}
