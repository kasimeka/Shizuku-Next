package moe.shizuku.manager.ui.screen

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.accessibility.AccessibilityKeepAlive
import moe.shizuku.manager.accessibility.AccessibilityKeepAliveService
import moe.shizuku.manager.accessibility.AccessibilityServiceEntry
import moe.shizuku.manager.accessibility.AccessibilitySettings
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.BackButton
import moe.shizuku.manager.ui.component.EmptyMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.FilterRow
import moe.shizuku.manager.ui.component.ListSearch
import moe.shizuku.manager.ui.component.LoadingMessage
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SearchToggleButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.TitleWithSubtitle
import moe.shizuku.manager.ui.component.watchTopAppBarInsets
import moe.shizuku.manager.ui.theme.LocalWatch

/** Which services the list is showing, the same two-chip filter its sibling lists use. */
private enum class ServiceFilter {
    ALL,
    OFF,
    ON;

    /** This filter, or back to all when it is the one already in force. */
    fun toggledFrom(current: ServiceFilter): ServiceFilter = if (current == this) ALL else this
}

/** The services, which are on, and the keep-alive over them. */
@Stable
private class AccessibilityState(private val context: Context, private val scope: CoroutineScope) {
    var refresh by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var services by mutableStateOf<List<AccessibilityServiceEntry>>(emptyList())
    var enabled by mutableStateOf<Set<String>>(emptySet())
    var keepAlive by mutableStateOf(false)
    var autoBoot by mutableStateOf(false)
    var query by mutableStateOf("")
    var filter by mutableStateOf(ServiceFilter.ALL)
    var searchOpen by mutableStateOf(false)

    val onCount: Int
        get() = services.count { it.id in enabled }

    /** Opens or closes the watch's search; closing it drops the query, so the whole list is back. */
    fun openSearch(open: Boolean) {
        searchOpen = open
        if (!open) query = ""
    }

    suspend fun load() {
        keepAlive = AccessibilityKeepAlive.isEnabled(context)
        autoBoot = AccessibilityKeepAlive.isAutoBoot(context)
        val loaded =
            withContext(Dispatchers.IO) {
                AccessibilitySettings.installed(context) to AccessibilitySettings.enabled(context)
            }
        services = loaded.first
        enabled = loaded.second
        loading = false
    }

    fun setService(id: String, on: Boolean) {
        val before = enabled
        enabled = if (on) before + id else before - id
        scope.launch {
            val ok = withContext(Dispatchers.IO) { AccessibilitySettings.setEnabled(context, id, on) }
            if (!ok) {
                enabled = before
                Toast.makeText(context, R.string.accessibility_write_failed, Toast.LENGTH_LONG).show()
            } else if (on) {
                // With the lock on, a service switched on here is one of the services it keeps.
                if (keepAlive) AccessibilityKeepAlive.pin(context, id)
            } else {
                // Off here must stay off: a lock left behind would have the watch turn it back on.
                AccessibilityKeepAlive.unpin(context, id)
                AccessibilityKeepAliveService.refresh(context)
            }
        }
    }

    fun applyKeepAlive(checked: Boolean) {
        keepAlive = checked
        AccessibilityKeepAlive.setEnabled(context, checked)
        if (checked) {
            // One switch for every service, so turning it on locks whatever is
            // on at that moment. Services switched on later are locked by
            // [setService].
            AccessibilityKeepAlive.pinAll(context, enabled)
            AccessibilityKeepAliveService.refresh(context)
        } else {
            AccessibilityKeepAlive.clearPinned(context)
            AccessibilityKeepAliveService.stop(context)
        }
    }

    fun applyAutoBoot(checked: Boolean) {
        autoBoot = checked
        AccessibilityKeepAlive.setAutoBoot(context, checked)
    }

    /** The services the filter and the search leave, on first and then by name, like the other lists. */
    fun shown(): List<AccessibilityServiceEntry> {
        val byState =
            when (filter) {
                ServiceFilter.ALL -> services
                ServiceFilter.ON -> services.filter { it.id in enabled }
                ServiceFilter.OFF -> services.filter { it.id !in enabled }
            }
        val trimmed = query.trim()
        val searched =
            if (trimmed.isBlank()) {
                byState
            } else {
                byState.filter {
                    it.label.contains(trimmed, ignoreCase = true) ||
                        it.appLabel.contains(trimmed, ignoreCase = true) ||
                        it.packageName.contains(trimmed, ignoreCase = true)
                }
            }
        return searched.sortedWith(compareBy({ it.id !in enabled }, { it.label.lowercase() }))
    }
}

/**
 * Every accessibility service on the device, in the shape this app's other app lists have.
 *
 * The header switch is the keep-alive, not a service: the services themselves stay switches on their rows, because they
 * exist whether the keep-alive is armed or not. A lock on a row is what makes the keep-alive act on that service, and
 * turning a service off unlocks it so the watch cannot put it back a second later.
 */
@Composable
fun AccessibilityScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { AccessibilityState(context, scope) }

    // The system accessibility screen can switch a service too, so this is read again whenever
    // the page is come back to.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.refresh++ }
    LaunchedEffect(state.refresh) { state.load() }

    val shown = remember(state.services, state.enabled, state.query, state.filter) { state.shown() }

    Column(modifier = Modifier.fillMaxSize()) {
        AccessibilityTopBar(state, onBack)

        // The one setting the keep-alive owns besides the lock, in the same place the force-dark
        // screen puts its own: a single row above the list, not a card in it.
        SegmentedCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.start_on_boot)) },
                supportingContent =
                    if (!LocalWatch.current) {
                        { Text(stringResource(R.string.accessibility_boot_summary)) }
                    } else null,
                trailingContent = {
                    ExpressiveSwitch(
                        checked = state.autoBoot,
                        enabled = state.keepAlive,
                        onCheckedChange = state::applyAutoBoot,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }

        ServiceFilters(state)
        ServiceSearch(state)

        Box(modifier = Modifier.fillMaxSize()) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.id }) { entry ->
                    ServiceRow(entry, on = entry.id in state.enabled) { state.setService(entry.id, it) }
                }
            }

            if (state.loading) {
                LoadingMessage()
            } else if (shown.isEmpty()) {
                EmptyMessage(
                    stringResource(
                        if (state.query.isNotBlank()) R.string.accessibility_no_match else R.string.accessibility_empty
                    )
                )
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
private fun AccessibilityTopBar(state: AccessibilityState, onBack: () -> Unit) {
    TopAppBar(
        title = {
            TitleWithSubtitle(
                stringResource(R.string.tab_accessibility),
                if (!state.keepAlive) {
                    stringResource(R.string.accessibility_gate_off)
                } else {
                    stringResource(R.string.accessibility_count, state.onCount)
                },
            )
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            BackButton(onClick = onBack)
        },
        actions = {
            // The keep-alive lives in the header, where one look says whether the screen is
            // keeping anything on. The per-service switches are the list below it.
            ExpressiveSwitch(
                checked = state.keepAlive,
                onCheckedChange = state::applyKeepAlive,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
    )
}

@Composable
private fun ServiceFilters(state: AccessibilityState) {
    val onCount = state.onCount
    FilterRow {
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.off),
            count = state.services.size - onCount,
            selected = state.filter == ServiceFilter.OFF,
            onClick = { state.filter = ServiceFilter.OFF.toggledFrom(state.filter) },
        )
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.on),
            count = onCount,
            selected = state.filter == ServiceFilter.ON,
            onClick = { state.filter = ServiceFilter.ON.toggledFrom(state.filter) },
        )
        if (LocalWatch.current) {
            SearchToggleButton(
                open = state.searchOpen,
                onOpenChange = state::openSearch,
                contentDescription = stringResource(R.string.search_apps),
            )
        }
    }
}

@Composable
private fun ServiceSearch(state: AccessibilityState) {
    ListSearch(
        query = state.query,
        onQueryChange = { state.query = it },
        hint = stringResource(R.string.search_apps),
        watchOpen = state.searchOpen,
    )
}

@Composable
private fun ServiceRow(entry: AccessibilityServiceEntry, on: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedCard {
        ListItem(
            leadingContent = { AppIcon(entry.packageName) },
            headlineContent = { Text(entry.label) },
            supportingContent = {
                // The app list's own line: package name, then the switch, so a
                // long name gives way on one line instead of wrapping the row.
                AppRowLine(entry.packageName) { ExpressiveSwitch(checked = on, onCheckedChange = onChange) }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}
