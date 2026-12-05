package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageInfo
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.AppFirewall
import moe.shizuku.manager.manage.AppOps
import moe.shizuku.manager.manage.AutoStartGate
import moe.shizuku.manager.manage.BlockedGates
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.FirewallList
import moe.shizuku.manager.manage.Hiding
import moe.shizuku.manager.manage.HidingGrants
import moe.shizuku.manager.manage.HidingLists
import moe.shizuku.manager.manage.HidingOpening
import moe.shizuku.manager.manage.HidingVpn
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.manage.PinnedApps
import moe.shizuku.manager.manage.Signal
import moe.shizuku.manager.manage.firewallKey
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * Whether the app is blocked. Its two named states are the only two there are, so the row holds exactly those two and
 * neither being chosen means both: unlike the kind of app, which has a list to choose from, this has nothing else to
 * offer.
 */
private enum class ToggleFilter {
    ALL,
    ALLOWED,
    BLOCKED,
}

/** What one bulk change will write, and how many pinned apps it leaves alone. */
private data class BulkToggleRequest(
    val block: Boolean,
    val packages: List<String>,
    val pinnedSkipped: Int,
)

private sealed interface BulkToggleState {
    data class Confirm(val request: BulkToggleRequest) : BulkToggleState

    data class Running(
        val request: BulkToggleRequest,
        val completed: Int,
        val failed: Int,
    ) : BulkToggleState

    data class Finished(val request: BulkToggleRequest, val failed: Int) : BulkToggleState
}

/**
 * How much of itself a list keeps while its mode is switched off.
 *
 * Dimmed rather than absent: the list is *kept* while the gate is off - that is what the gate is for - and what is kept
 * is work somebody came back for, so it is shown as what it is, out of effect rather than gone. Far enough down to read
 * as out of effect, far enough up to read.
 */
internal const val GATE_OFF_ALPHA = 0.45f

/**
 * What one list screen holds, and what it does to the platform. Coroutines run in the screen's [scope], so a write is
 * not cancelled by a dialog or a row that leaves the screen.
 */
private class ToggleListState(
    val feature: AppToggleFeature,
    private val context: Context,
    private val scope: CoroutineScope,
) {
    var apps by mutableStateOf<List<PackageInfo>>(emptyList())
    var blocked by mutableStateOf<Set<String>>(emptySet())
    var mobileOnly by mutableStateOf<Set<String>>(emptySet())
    var launcherless by mutableStateOf<Set<String>>(emptySet())
    var loading by mutableStateOf(true)
    var query by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    var filter by mutableStateOf(ToggleFilter.ALL)
    // The other question the list answers, and the one the app-ops list already asked: what
    // kind of app it is, so a system package can be told from something you installed.
    // Hiding lists default to user apps so system packages do not bury them, while still allowing
    // switching to System/All when a payment or banking flow depends on system apps (e.g. NFC/GMS).
    var kind by mutableStateOf(if (feature.signal != null) ManageFilter.USER else ManageFilter.ALL)
    var version by mutableIntStateOf(0)
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    var vpnClient by mutableStateOf(HidingVpn.chosenVpnClient())
    var gateOn by mutableStateOf(readGate())
    var pickingVpn by mutableStateOf(false)
    var pinned by mutableStateOf(PinnedApps.all())
    var bulkMenu by mutableStateOf(false)
    var bulkToggle by mutableStateOf<BulkToggleState?>(null)

    // The one list that cannot be applied: the setting hides, and takes the shell that hid it
    // with it, so nothing is left to notice the app is gone. Saying so beats a switch that
    // appears to work and an app that dies on it.
    val carriesSession: Boolean
        get() = feature.signal?.let { Hiding.carriesSession(it) } == true

    /** Whether the shell this list needs, if it needs one, is there. */
    val canReachPlatform: Boolean
        get() = !feature.needsShell || running

    private fun readGate(): Boolean =
        feature.signal?.let { HidingLists.isSignalEnabled(it) } ?: BlockedGates.isEnabled(feature.name)

    /** The key one row's state is kept under: a package, or a package under another user. */
    fun slotKey(pi: PackageInfo): String =
        if (feature == AppToggleFeature.FIREWALL) pi.firewallKey() else pi.packageName

    /** What putting one app on or off this list writes, whichever kind of list it is. */
    private suspend fun writeBlocked(packageName: String, shouldBlock: Boolean): Boolean =
        when {
            feature.signal != null -> HidingLists.setOnList(feature.signal, packageName, shouldBlock)
            feature == AppToggleFeature.AUTOSTART -> AppOps.setOpBlocked(packageName, feature.op, shouldBlock)
            else -> AppFirewall.setNetworkBlocked(context, packageName, shouldBlock)
        }

    private suspend fun readBlockedOffMain() = withContext(Dispatchers.IO) { readBlocked(feature) }

    suspend fun load() {
        loading = true
        if (BuildConfig.DEBUG) Log.d(AppConstants.TAG, "${feature.name}: reading the apps and their state")

        apps =
            withContext(Dispatchers.IO) {
                if (feature == AppToggleFeature.FIREWALL) {
                    InstalledPackages.allUsers(context, 0)
                } else {
                    InstalledPackages.all(context, 0)
                }
            }
        blocked = readBlockedOffMain()
        mobileOnly =
            withContext(Dispatchers.IO) {
                if (feature == AppToggleFeature.FIREWALL) FirewallList.readFirewallMobileOnly() else emptySet()
            }
        running = ShizukuStateMachine.isRunning()
        // Opening a list is as good a reason as any to make sure the watch is up: it may have
        // stood itself down while Shizuku was away, and a list that does nothing would look
        // like a broken switch.
        if (feature.signal != null) {
            // Opening a hiding list is the first time the feature could be used, so the two
            // grants it needs are asked for here rather than left to a settings page somebody
            // has to find. Nothing is shown: there is no decision in it.
            withContext(Dispatchers.IO) { HidingGrants.ensureQuietly() }
            if (HidingLists.isActive()) withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
        }
        vpnClient = HidingVpn.chosenVpnClient()
        // Read back the same way it is first read, and for both kinds of list: the two that are about
        // an app op keep their gate in this app's settings, and reading "on" for them here would put
        // the switch back wherever it was before the tap that changed it.
        gateOn = readGate()
        loading = false
    }

    suspend fun loadLauncherless() {
        val current = apps
        launcherless =
            if (current.isEmpty()) {
                emptySet()
            } else {
                withContext(Dispatchers.IO) { InstalledPackages.launcherless(context, current) }
            }
    }

    /**
     * Flips one app, then reads the state back.
     *
     * The switch moves with the tap and the read is what settles it: a change the platform refuses leaves the row where
     * it was rather than showing something that did not happen, which is the same trade the app-ops dialog makes.
     */
    fun toggle(slot: String, shouldBlock: Boolean) {
        blocked = if (shouldBlock) blocked + slot else blocked - slot
        scope.launch {
            val applied =
                withContext(Dispatchers.IO) {
                    // A hiding list is a rule about an app and not a state: what it writes down
                    // is that this app objects, and whether anything is hidden right now is a
                    // question for the watch, which is told to look again.
                    // While the gate is off the rows of the other lists edit what is being kept
                    // rather than the platform: nothing is applied until it is switched back on,
                    // which is the whole of what a gate is for.
                    if (feature.signal == null && !BlockedGates.isEnabled(feature.name)) {
                        keep(listOf(slot), shouldBlock)
                        true
                    } else {
                        writeBlocked(slot, shouldBlock)
                    }
                }
            if (!applied) {
                Diag.warn(AppConstants.TAG, "${feature.name}: $slot would not change")
                Toast.makeText(context, R.string.app_action_failed, Toast.LENGTH_SHORT).show()
            }
            if (feature.signal != null) {
                withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
            }
            blocked = readBlockedOffMain()
        }
    }

    private fun keep(packages: List<String>, block: Boolean) {
        val kept = BlockedGates.kept(feature.name)
        BlockedGates.setKept(feature.name, if (block) kept + packages else kept - packages.toSet())
    }

    // One place for what turning the mode on or off does, because the switch that does it sits in
    // the header: the setting, what the list applies, the screen's own state and telling the watch
    // to look again are four things that must not drift apart.
    fun setGate(checked: Boolean) {
        gateOn = checked
        scope.launch {
            // Whether the platform refused to put something back, which is the one outcome the
            // switch is not allowed to hide.
            var refused = false
            val now =
                withContext(Dispatchers.IO) {
                    val signal = feature.signal
                    when {
                        signal != null -> HidingLists.setSignalEnabled(signal, checked)
                        // The one gate that also exists outside this screen, on a tile and a widget: the
                        // same code answers both, so a list disarmed from one place is disarmed in all
                        // of them and a refusal reads the same wherever it was asked for.
                        feature == AppToggleFeature.AUTOSTART -> refused = !AutoStartGate.setOn(checked)
                        else -> refused = !setFirewallGate(checked)
                    }
                    // The watch starts and stops with the gates, so it is told to look again: turning
                    // the last one off has nothing left to do.
                    HidingWatchService.refresh(context)
                    readBlocked(feature)
                }
            blocked = now
            if (refused) {
                Toast.makeText(context, R.string.labs_gate_stays_on, Toast.LENGTH_SHORT).show()
            }
            version++
        }
    }

    /**
     * The firewall's list is about an app op and has no rule of its own - what it acts on is what the platform
     * reports - so the gate keeps the list itself: off writes it down and puts every app on it back, on puts those apps
     * back again. A round trip therefore returns exactly what was there, which is what makes offering it safe.
     *
     * False when the platform refused to put an app back, and the gate stays on.
     */
    private suspend fun setFirewallGate(checked: Boolean): Boolean {
        val key = feature.name
        if (checked) {
            BlockedGates.kept(key).forEach { app -> writeBlocked(app, true) }
            BlockedGates.setEnabled(key, true)
            return true
        }
        // Only a list that was actually put back is remembered, and only then is the gate
        // switched off: reporting off over apps the platform still blocks is a switch that says
        // it worked while nothing changed (issue #101).
        val current = FirewallList.readFirewallBlockedInstalled()
        val stayed = current.filterNot { app -> writeBlocked(app, false) }
        if (stayed.isEmpty()) {
            BlockedGates.setKept(key, current)
            BlockedGates.setEnabled(key, false)
        } else {
            BlockedGates.setEnabled(key, true)
        }
        return stayed.isEmpty()
    }

    // Bulk actions act on what is on screen, so a search or a state filter is a way to choose
    // a subset. Pinned apps are deliberately left out: a pin is the answer to "do not change
    // this one when I change everything else".
    fun beginBulk(block: Boolean, shown: List<PackageInfo>) {
        val packages = shown.map { slotKey(it) }.filterNot { it in pinned }
        if (packages.isEmpty()) return
        bulkMenu = false
        bulkToggle =
            BulkToggleState.Confirm(
                BulkToggleRequest(
                    block = block,
                    packages = packages,
                    pinnedSkipped = shown.count { it.packageName in pinned },
                )
            )
    }

    fun applyBulk(request: BulkToggleRequest) {
        bulkToggle = BulkToggleState.Running(request, 0, 0)
        scope.launch {
            var failed = 0
            // A list whose gate is off is being kept rather than applied. The whole kept set can
            // be written once, so a bulk edit there is as cheap as one row's switch.
            if (feature.signal == null && !BlockedGates.isEnabled(feature.name)) {
                keep(request.packages, request.block)
                bulkToggle = BulkToggleState.Running(request, request.packages.size, 0)
            } else {
                request.packages.forEachIndexed { index, packageName ->
                    val applied =
                        withContext(Dispatchers.IO) {
                            runCatching { writeBlocked(packageName, request.block) }.getOrDefault(false)
                        }
                    if (!applied) {
                        failed++
                        Log.w(AppConstants.TAG, "${feature.name}: bulk $packageName would not change")
                    }
                    bulkToggle = BulkToggleState.Running(request, index + 1, failed)
                }
                if (feature.signal != null) {
                    withContext(Dispatchers.IO) { HidingWatchService.refresh(context) }
                }
            }
            blocked = readBlockedOffMain()
            bulkToggle = BulkToggleState.Finished(request, failed)
        }
    }

    fun toggleMobileOnly(slot: String, isMobileOnly: Boolean) {
        scope.launch {
            val changed =
                withContext(Dispatchers.IO) { AppFirewall.setFirewallMobileOnly(context, slot, !isMobileOnly) }
            if (!changed) {
                Toast.makeText(context, R.string.firewall_mobile_only_failed, Toast.LENGTH_SHORT).show()
            }
            mobileOnly = withContext(Dispatchers.IO) { FirewallList.readFirewallMobileOnly() }
            blocked = readBlockedOffMain()
        }
    }

    fun openWithHiding(signal: Signal, packageName: String) {
        scope.launch { withContext(Dispatchers.IO) { HidingOpening.openWithHiding(signal, packageName) } }
    }

    fun togglePin(packageName: String) {
        pinned = if (PinnedApps.toggle(packageName)) pinned + packageName else pinned - packageName
    }
}

/** The rows the list shows: filtered by kind, by state and by the search, then put in order. */
private fun shownApps(
    state: ToggleListState,
    kinds: PackageKinds,
    sort: AppSortState,
    label: (PackageInfo) -> String,
): List<PackageInfo> {
    val byKind = kinds.select(state.kind, state.launcherless)
    val byState =
        when (state.filter) {
            ToggleFilter.ALL -> byKind
            ToggleFilter.BLOCKED -> byKind.filter { state.slotKey(it) in state.blocked }
            ToggleFilter.ALLOWED -> byKind.filter { state.slotKey(it) !in state.blocked }
        }
    val trimmed = state.query.trim()
    val searched =
        if (trimmed.isBlank()) {
            byState
        } else {
            byState.filter {
                label(it).contains(trimmed, ignoreCase = true) || it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
    // The chosen order first, then - each a stable sort of the one before - the rows that
    // stay at the top. Pinned apps are always first; the apps this mode applies to come next
    // unless the list was asked to keep them in place. A stable sort leaves the order within
    // each group alone, so nothing moves except across those lines.
    val ordered = searched.sortedForDisplay(sort.order) { label(it) }
    val pinnedFirst = ordered.sortedBy { it.packageName !in state.pinned }
    return if (sort.keepInPlace) pinnedFirst else pinnedFirst.sortedBy { state.slotKey(it) !in state.blocked }
}

@Composable
fun LabsToggleScreen(
    feature: AppToggleFeature,
    bottomPadding: Dp,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    val state = remember(feature) { ToggleListState(feature, context, scope) }
    // The order this list was last left in, remembered per list: the firewall can be sorted
    // by install date while autostart is by name. Defaults to A-Z with active apps on top.
    val sort = rememberAppSort(feature.name)

    LaunchedEffect(state.version) { state.load() }
    LaunchedEffect(state.apps) { state.loadLauncherless() }

    // What "hidden" means here as well: installed, and never in the app drawer. Asked of the
    // package manager once per app, off the main thread, which is why it is worked out once per
    // read rather than per keystroke.
    val kinds = remember(state.apps) { PackageKinds(state.apps) }

    val shown =
        remember(
            state.apps,
            state.blocked,
            state.launcherless,
            kinds,
            state.query,
            state.filter,
            state.kind,
            state.pinned,
            sort.order,
            sort.keepInPlace,
        ) {
            shownApps(state, kinds, sort) { appLabel(pm, it) }
        }

    if (state.pickingVpn) VpnClientDialog(state)

    // The bulk actions are a menu on the list's own row on a watch, where the header has room
    // for the title and the gate switch and nothing else.
    val bulkActions: @Composable (Modifier) -> Unit = { modifier -> BulkMenu(state, shown, modifier) }

    // A mode that is switched off keeps its list, dimmed. Letting go of it was the wrong thing
    // to lose: it is what the gate exists to preserve, and the rows stay usable, because taking
    // an app off a list is one of the reasons to come back to one that is switched off.
    val contentAlpha = if (state.gateOn) 1f else GATE_OFF_ALPHA

    Column(modifier = Modifier.fillMaxSize()) {
        ToggleTopBar(state, sort, onBack, bulkActions)

        // The one list that has to be told what to act on, because a tunnel does not say whose
        // it is: eight apps on this device answer VpnService, and stopping the wrong one leaves a
        // VPN down that nothing knows how to bring back.
        //
        // A sibling of the chip rows and not inside one: the kind row scrolls horizontally, and a
        // scrolling row hands its children an unbounded width, so a card that asked to fill the
        // width would hug its own text and change size with the length of a package name.
        if (feature.signal == Signal.VPN) VpnClientCard(state)

        // Two rows, because they answer two questions and one row cannot say which is which:
        // what kind of app this is, and whether it is blocked. On a watch the kind row is left
        // out: the state row is the question this screen is about, and two rows of chips leave
        // no list.
        if (!LocalWatch.current) KindChips(state, kinds, Modifier.alpha(contentAlpha))

        StateChips(state, Modifier.alpha(contentAlpha), bulkActions)

        ToggleSearch(state, Modifier.alpha(contentAlpha))

        Box(modifier = Modifier.fillMaxSize().alpha(contentAlpha)) {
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
                listNotes(state)
                items(shown, key = { it.rowKey() }) { pi -> ToggleRow(state, pi) }
            }

            when {
                state.loading -> CenteredMessage { LoadingIndicator() }
                shown.isEmpty() -> CenteredMessage { EmptyListMessage(state) }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    when (val bulk = state.bulkToggle) {
        is BulkToggleState.Confirm ->
            BulkConfirmDialog(
                feature = feature,
                request = bulk.request,
                onDismiss = { state.bulkToggle = null },
                onConfirm = { state.applyBulk(bulk.request) },
            )

        is BulkToggleState.Running -> BulkProgressDialog(feature, bulk)
        is BulkToggleState.Finished ->
            BulkResultDialog(
                feature = feature,
                state = bulk,
                onDismiss = { state.bulkToggle = null },
            )

        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToggleTopBar(
    state: ToggleListState,
    sort: AppSortState,
    onBack: () -> Unit,
    bulkActions: @Composable (Modifier) -> Unit,
) {
    val watch = LocalWatch.current
    TopAppBar(
        title = {
            Column {
                Text(
                    stringResource(state.feature.titleRes),
                    style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = if (watch) 1 else Int.MAX_VALUE,
                    overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                // How many are blocked, next to the name: the list's filters can say it,
                // but the count is the thing somebody opens this screen to see.
                Text(
                    // While the mode is switched off, what is being kept rather than a count of
                    // what is applied, which is the one question this screen still answers with
                    // the list out of sight.
                    text =
                        if (state.gateOn) {
                            stringResource(state.feature.countRes, state.blocked.size)
                        } else {
                            stringResource(R.string.hiding_gate_kept, state.blocked.size)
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
            // In the header, where the whole screen is about it and one look at the title says
            // which mode is being switched: on a card of its own it took the top of the list
            // and said nothing the switch does not say itself.
            ExpressiveSwitch(
                checked = state.gateOn,
                onCheckedChange = state::setGate,
                // Inset the way the title is, rather than hard against the edge: the bar has no
                // padding of its own, so a switch put in it lands on the glass.
                modifier = Modifier.padding(start = 4.dp),
            )
            if (!watch) {
                AppSortMenu(
                    onSortOrderChange = { sort.order = it },
                    keepInPlace = sort.keepInPlace,
                    onKeepInPlaceChange = { sort.keepInPlace = it },
                )
                bulkActions(Modifier.padding(end = 8.dp))
            }
        },
    )
}

@Composable
private fun BulkMenu(state: ToggleListState, shown: List<PackageInfo>, modifier: Modifier) {
    val hiding = state.feature.signal != null
    Box(modifier = modifier) {
        IconButton(
            onClick = { state.bulkMenu = true },
            enabled = shown.isNotEmpty() || state.pinned.isNotEmpty(),
        ) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.labs_bulk_actions),
            )
        }
        DropdownMenu(
            expanded = state.bulkMenu,
            onDismissRequest = { state.bulkMenu = false },
        ) {
            val canBulk =
                state.gateOn &&
                    !state.carriesSession &&
                    state.canReachPlatform &&
                    shown.any { it.packageName !in state.pinned }
            DropdownMenuItem(
                text = {
                    Text(stringResource(if (hiding) R.string.labs_bulk_show_all else R.string.labs_bulk_allow_all))
                },
                onClick = { state.beginBulk(false, shown) },
                enabled = canBulk,
            )
            DropdownMenuItem(
                text = {
                    Text(stringResource(if (hiding) R.string.labs_bulk_hide_all else R.string.labs_bulk_block_all))
                },
                onClick = { state.beginBulk(true, shown) },
                enabled = canBulk,
            )
            if (state.pinned.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.labs_clear_pins)) },
                    onClick = {
                        PinnedApps.clear()
                        state.pinned = emptySet()
                        state.bulkMenu = false
                    },
                )
            }
        }
    }
}

@Composable
private fun VpnClientCard(state: ToggleListState) {
    val pm = LocalContext.current.packageManager
    // The name rather than the package, with the package as the fallback: what a person chose is
    // PairVPN, and "com.pairvpn" is the answer to a different question.
    val label =
        state.vpnClient?.let { chosen ->
            state.apps.firstOrNull { it.packageName == chosen }?.let { appLabel(pm, it) } ?: chosen
        } ?: stringResource(R.string.hiding_vpn_client_none)
    SegmentedCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        ListItem(
            modifier = Modifier.clickable { state.pickingVpn = true },
            headlineContent = { Text(stringResource(R.string.hiding_vpn_client)) },
            supportingContent = { Text(label) },
            trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun VpnClientDialog(state: ToggleListState) {
    val pm = LocalContext.current.packageManager
    val candidates = remember(state.apps) { HidingVpn.vpnCandidates() }
    AppAlertDialog(
        onDismissRequest = { state.pickingVpn = false },
        title = { Text(stringResource(R.string.hiding_vpn_client)) },
        text = {
            LazyColumn {
                items(
                    candidates.mapNotNull { pkg -> state.apps.firstOrNull { it.packageName == pkg } },
                    key = { it.rowKey() },
                ) { pi ->
                    // The same row the rest of the app's single-choice lists use, with the
                    // app's icon after the radio: which app is chosen is a choice like any
                    // other, and the icon is only how the row is found among the rest.
                    ChoiceRow(
                        selected = pi.packageName == state.vpnClient,
                        label = appLabel(pm, pi),
                        supporting = pi.packageName,
                        leading = { AppIcon(pi) },
                        onClick = {
                            HidingVpn.chooseVpnClient(pi.packageName)
                            state.vpnClient = pi.packageName
                            state.pickingVpn = false
                            state.version++
                        },
                    )
                }
            }
        },
        confirmButton = {
            PillButtonQuiet(onClick = { state.pickingVpn = false }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

/** Every chip gets an equal slot and shrinks its label to fit: a wide font changes the text size, not the rows. */
@Composable
private fun KindChips(state: ToggleListState, kinds: PackageKinds, modifier: Modifier) {
    Row(
        modifier = Modifier.fillMaxWidth().then(modifier).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ManageFilter.entries.forEach { option ->
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(option.labelRes()),
                count = kinds.count(option, state.launcherless),
                selected = state.kind == option,
                enabled = state.gateOn,
                onClick = { state.kind = option },
            )
        }
    }
}

@Composable
private fun StateChips(state: ToggleListState, modifier: Modifier, bulkActions: @Composable (Modifier) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().then(modifier).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(state.feature.offLabelRes),
            count = state.apps.count { state.slotKey(it) !in state.blocked },
            selected = state.filter == ToggleFilter.ALLOWED,
            enabled = state.gateOn,
            // Tapping the chosen one again lets go of it: with no filter the list shows
            // both, which is what opening the screen should do.
            onClick = { state.filter = toggled(state.filter, ToggleFilter.ALLOWED) },
        )
        AppFilterChip(
            modifier = Modifier.weight(1f),
            label = stringResource(state.feature.onLabelRes),
            count = state.apps.count { state.slotKey(it) in state.blocked },
            selected = state.filter == ToggleFilter.BLOCKED,
            enabled = state.gateOn,
            onClick = { state.filter = toggled(state.filter, ToggleFilter.BLOCKED) },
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
            bulkActions(Modifier)
        }
    }
}

private fun toggled(current: ToggleFilter, tapped: ToggleFilter): ToggleFilter =
    if (current == tapped) ToggleFilter.ALL else tapped

@Composable
private fun ToggleSearch(state: ToggleListState, modifier: Modifier) {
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
        // A search is part of working through the list, and the list is shut while the gate is
        // off: what is shown then is what is being kept, not something to sieve.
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

private fun LazyListScope.listNotes(state: ToggleListState) {
    // Said here rather than in one setting somewhere: the firewall's list is this
    // app's own record, and the app's page is where the platform is asked.
    if (state.carriesSession) {
        item {
            Text(
                text =
                    stringResource(
                        if (state.feature == AppToggleFeature.HIDE_WIRELESS_DEBUGGING) {
                            R.string.hiding_carries_session_wireless
                        } else {
                            R.string.hiding_carries_session_usb
                        }
                    ),
                modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    if (state.pinned.isNotEmpty()) {
        item {
            Text(
                text = stringResource(R.string.labs_pinned_note),
                modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ToggleRow(state: ToggleListState, pi: PackageInfo) {
    val pm = LocalContext.current.packageManager
    val watch = LocalWatch.current
    val slot = state.slotKey(pi)
    val isBlocked = slot in state.blocked
    SegmentedCard {
        ListItem(
            leadingContent = { AppIcon(pi) },
            headlineContent = { Text(appLabel(pm, pi)) },
            supportingContent = {
                AppRowLine(pi.packageLine()) {
                    if (!watch) RowExtras(state, pi, slot, isBlocked)
                    ExpressiveSwitch(
                        checked = isBlocked,
                        // The gate off means the list is not being applied, and a
                        // switch that changes nothing is a switch to stop offering:
                        // it is dimmed with the rest of the list.
                        enabled = state.canReachPlatform && !state.carriesSession && state.gateOn,
                        onCheckedChange = { checked -> state.toggle(slot, checked) },
                    )
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/**
 * What a row carries beside its switch, left off a watch: with the switch they leave the package name no room, and the
 * row wraps past the card.
 */
@Composable
private fun RowExtras(state: ToggleListState, pi: PackageInfo, slot: String, isBlocked: Boolean) {
    // Hiding an app while it is starting is the only way that works for a check made during
    // startup, so the list can open an app the way the watch cannot: hide first, then launch.
    // Offered only where hiding it is something this app can actually do.
    val openWithHiding =
        state.feature.signal?.takeIf { isBlocked && state.gateOn && !state.carriesSession && state.canReachPlatform }
    if (openWithHiding != null) {
        IconButton(onClick = { state.openWithHiding(openWithHiding, pi.packageName) }) {
            Icon(
                Icons.Outlined.OpenInNew,
                contentDescription = stringResource(R.string.hiding_open_with_hiding),
            )
        }
    }

    // The chips the other app lists carry, so an app says the same things about itself wherever
    // it is listed.
    AppStatusChips(
        pi,
        hidden = FirewallKey.userIdOf(slot) == UserHandleCompat.myUserId() && pi.packageName in state.launcherless,
    )
    if (state.feature == AppToggleFeature.FIREWALL && AppFirewall.supportsMobileOnly()) {
        MobileOnlyButton(state, slot)
    }
    val isPinned = pi.packageName in state.pinned
    IconButton(onClick = { state.togglePin(pi.packageName) }) {
        Icon(
            Icons.Outlined.PushPin,
            contentDescription = stringResource(if (isPinned) R.string.unpin_app else R.string.pin_app),
            tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MobileOnlyButton(state: ToggleListState, slot: String) {
    val isMobileOnly = slot in state.mobileOnly
    IconButton(
        enabled = state.gateOn && state.canReachPlatform,
        onClick = { state.toggleMobileOnly(slot, isMobileOnly) },
    ) {
        Icon(
            Icons.Outlined.SignalCellularAlt,
            contentDescription =
                stringResource(if (isMobileOnly) R.string.firewall_mobile_only_on else R.string.all_networks),
            tint = if (isMobileOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyListMessage(state: ToggleListState) {
    Text(
        text =
            stringResource(
                when {
                    !state.running && state.feature.needsShell -> R.string.apps_needs_shizuku
                    state.query.isNotBlank() -> R.string.apps_no_match
                    state.filter == ToggleFilter.BLOCKED -> state.feature.emptyRes
                    state.kind != ManageFilter.ALL -> R.string.apps_filter_empty
                    else -> R.string.apps_empty
                }
            ),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun BulkConfirmDialog(
    feature: AppToggleFeature,
    request: BulkToggleRequest,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.labs_bulk_confirm_title)) },
        text = {
            Column {
                Text(stringResource(R.string.labs_bulk_confirm_count, request.packages.size))
                Text(
                    stringResource(
                        R.string.labs_bulk_confirm_state,
                        stringResource(if (request.block) feature.onLabelRes else feature.offLabelRes),
                    )
                )
                if (request.pinnedSkipped > 0) {
                    Text(
                        stringResource(
                            R.string.labs_bulk_confirm_pinned,
                            request.pinnedSkipped,
                        )
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.labs_bulk_confirm_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
private fun BulkProgressDialog(feature: AppToggleFeature, state: BulkToggleState.Running) {
    val total = state.request.packages.size
    AppAlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.labs_bulk_progress_title)) },
        text = {
            Column {
                Text(
                    stringResource(
                        R.string.labs_bulk_confirm_state,
                        stringResource(if (state.request.block) feature.onLabelRes else feature.offLabelRes),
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
private fun BulkResultDialog(
    feature: AppToggleFeature,
    state: BulkToggleState.Finished,
    onDismiss: () -> Unit,
) {
    val changed = state.request.packages.size - state.failed
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.labs_bulk_result_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.labs_bulk_result_summary, changed, state.failed),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(
                        R.string.labs_bulk_confirm_state,
                        stringResource(if (state.request.block) feature.onLabelRes else feature.offLabelRes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.request.pinnedSkipped > 0) {
                    Text(
                        stringResource(
                            R.string.labs_bulk_confirm_pinned,
                            state.request.pinnedSkipped,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (state.failed > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.labs_bulk_failed_hint),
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

/** The state this feature is about: which apps are blocked, according to its own source. */
internal suspend fun readBlocked(feature: AppToggleFeature): Set<String> =
    when {
        // This app's own record, one list per setting: the platform can be asked about a setting
        // but not about which apps asked for it to be hidden.
        feature.signal != null -> HidingLists.appsFor(feature.signal)

        // A gate that is off is keeping a list rather than applying it, so what the rows show is what
        // will be put back when it is switched on again.
        !BlockedGates.isEnabled(feature.name) -> BlockedGates.kept(feature.name)

        // One command for every app in the mode.
        feature == AppToggleFeature.AUTOSTART -> AppOps.readOpDeniedInstalled(feature.op)

        // This app's own record; the platform cannot be asked for the list.
        else -> FirewallList.readFirewallBlockedInstalled()
    }
