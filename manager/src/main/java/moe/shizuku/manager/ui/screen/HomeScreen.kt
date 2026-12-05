@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.Manifest
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.home.showAccessibilityDialog
import moe.shizuku.manager.manage.HidingLists
import moe.shizuku.manager.manage.LabSwitch
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.start.AdbEnvironment
import moe.shizuku.manager.start.StartConfigPolicy
import moe.shizuku.manager.start.StartFailureKind
import moe.shizuku.manager.start.StartStatus
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.start.isDeveloperOptionsEnabled
import moe.shizuku.manager.start.isPermissionPermanentlyDenied
import moe.shizuku.manager.start.labelRes
import moe.shizuku.manager.start.liveAdbEnvironment
import moe.shizuku.manager.start.liveAdbTransports
import moe.shizuku.manager.start.localHotspotPermission
import moe.shizuku.manager.start.localNetworkPermission
import moe.shizuku.manager.start.needsLocalHotspotPermissionFor
import moe.shizuku.manager.start.needsLocalNetworkPermissionFor
import moe.shizuku.manager.start.openAdbPortAndStart
import moe.shizuku.manager.start.openAppSettings
import moe.shizuku.manager.start.restoreDeveloperOptions
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.start.stillInTheWay
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AutoSizeText
import moe.shizuku.manager.ui.component.ExpressiveCard
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.PermissionOwnership
import moe.shizuku.manager.utils.SelinuxMode
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.permissionOwnership
import moe.shizuku.manager.utils.readSelinuxMode
import rikka.core.util.ClipboardUtils
import rikka.shizuku.Shizuku

/**
 * Everything the home screen shows, read again on resume, on every state change and once at first composition, so no
 * row keeps a value from an earlier state.
 */
@Stable
private class HomeState(private val context: Context, private val scope: CoroutineScope) {
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    var uid by mutableIntStateOf(serverUid(running))
    var batteryIgnored by mutableStateOf(SettingsHelper.isIgnoringBatteryOptimizations(context))
    // What Android says about who owns Shizuku's permission. Reported, never enforced: neither
    // answer it can give keeps Shizuku from working, see PermissionOwnership.
    var permissionOwner by mutableStateOf<PermissionOwnership>(PermissionOwnership.Ours)
    // The warning already read and put away. Only that one is hidden, so a state that changes
    // still comes up.
    var permissionWarningDismissed by mutableStateOf<PermissionOwnership?>(null)
    var updateAvailable by mutableStateOf(false)
    var startMethod by mutableIntStateOf(ShizukuSettings.getStartMethod())
    var developerOptionsOn by mutableStateOf(context.isDeveloperOptionsEnabled())
    // The three platform switches, read through the same objects the tiles and widgets use.
    // Android 17 redacts the raw read; those objects ask the shell for the real value, off the
    // main thread. Read again on resume, after every tap and whenever one of the settings changes,
    // so the buttons show the phone's state rather than the last thing this screen asked for.
    var devOptions by mutableStateOf(LabSwitch.DEVELOPER_OPTIONS.isOn() ?: false)
    var usbDebugging by mutableStateOf(LabSwitch.USB_DEBUGGING.isOn() ?: false)
    var wirelessDebugging by mutableStateOf(LabSwitch.WIRELESS_DEBUGGING.isOn() ?: false)
    /** A debugging switch whose turning off would cut a connection, waiting for the person to confirm. */
    var pendingStopToggle by mutableStateOf<Pair<LabSwitch, List<AdbEnvironment.Loss>>?>(null)
    var hidingActive by mutableStateOf(false)
    // Whether the last start from this screen was the Without Wi-Fi card, whose start says it can take minutes.
    var startedWithoutNetwork by mutableStateOf(false)
    var selinuxRes by mutableStateOf<Int?>(null)
    var seccompRes by mutableStateOf<Int?>(null)
    var diagnostics by mutableStateOf("")
    // The ADB transports adbd offers now, read with the rest of the state (it probes a port).
    var transport by mutableStateOf("")

    /**
     * Flips one of the three platform switches, then reads it back.
     *
     * The same call the tiles use, so this row and a tile cannot disagree, and the state shown is the one the platform
     * ended up with: a setting adb refuses leaves the button where it was and the toast says so, instead of a button
     * that moved and a setting that did not.
     *
     * These settings are redacted on Android 17 and read through a shell that needs the server, so the read has no
     * answer while Shizuku is stopped. A tap then flips what the button is showing: the button is the state the person
     * is acting on, and a tap must not do nothing at all.
     */
    private fun toggleSwitch(switch: LabSwitch, shown: Boolean, show: (Boolean) -> Unit) {
        scope.launch {
            val now =
                withContext(Dispatchers.IO) {
                    val current = switch.isOn() ?: shown
                    switch.apply(context, !current)
                    switch.isOn()
                }
            // A read that still has no answer after the write must not turn the button off:
            // the last state it had is the only honest one left.
            show(now ?: shown)
            switch.announce(context, now)
        }
    }

    fun toggleDeveloperOptions() = toggleSwitch(LabSwitch.DEVELOPER_OPTIONS, devOptions) { devOptions = it }

    fun offerUsbDebugging() =
        offerSwitch(LabSwitch.USB_DEBUGGING, AdbEnvironment.Event.UsbDebugging(on = false), usbDebugging) {
            usbDebugging = it
        }

    fun offerWirelessDebugging() =
        offerSwitch(
            LabSwitch.WIRELESS_DEBUGGING,
            AdbEnvironment.Event.WirelessDebugging(on = false),
            wirelessDebugging,
        ) {
            wirelessDebugging = it
        }

    /**
     * Flips a debugging switch, but turning one off that would cut a connection asks first, with the reason and how the
     * running server was started.
     */
    private fun offerSwitch(
        switch: LabSwitch,
        off: AdbEnvironment.Event,
        shown: Boolean,
        show: (Boolean) -> Unit,
    ) {
        val losses =
            if (shown) context.liveAdbEnvironment(usbDebugging, wirelessDebugging).lossesFrom(off) else emptyList()
        if (losses.isNotEmpty()) {
            pendingStopToggle = switch to losses
        } else {
            toggleSwitch(switch, shown, show)
        }
    }

    fun confirmStopToggle(switch: LabSwitch) {
        pendingStopToggle = null
        if (switch == LabSwitch.USB_DEBUGGING) {
            toggleSwitch(switch, usbDebugging) { usbDebugging = it }
        } else {
            toggleSwitch(switch, wirelessDebugging) { wirelessDebugging = it }
        }
    }

    /**
     * Reads the three platform switches. The redacted ones ask the shell, so this runs off the main thread. An
     * unreadable switch keeps the state its button already shows rather than looking switched off.
     */
    suspend fun readDebugSwitches() =
        withContext(Dispatchers.IO) {
            devOptions = LabSwitch.DEVELOPER_OPTIONS.isOn() ?: devOptions
            usbDebugging = LabSwitch.USB_DEBUGGING.isOn() ?: usbDebugging
            wirelessDebugging = LabSwitch.WIRELESS_DEBUGGING.isOn() ?: wirelessDebugging
        }

    suspend fun refresh() {
        ShizukuStateMachine.update()
        running = ShizukuStateMachine.isRunning()
        batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context)
        developerOptionsOn = context.isDeveloperOptionsEnabled()
        // Not the watch being up, which is a different question with two other answers: it is up
        // for force dark as well, and up for a list that a mode has been switched off around.
        // Only hiding that is armed and live makes the warning under it true.
        hidingActive = HidingWatchService.isRunning() && HidingLists.isActive()
        clearSettledStartStatus(running)

        readDebugSwitches()
        withContext(Dispatchers.IO) {
            // Reset rather than keep: the card must not show the uid of a server that is
            // gone.
            uid = serverUid(running)
            transport =
                if (StartConfigPolicy.serverKind(running) == StartConfigPolicy.ServerKind.ADB) {
                    context.liveAdbTransports()
                } else {
                    context.getString(R.string.status_value_none)
                }
            startMethod = ShizukuSettings.getStartMethod()
            val (selinux, seccomp) = readDeviceStatus()
            selinuxRes = selinux
            seccompRes = seccomp
            // Read off the same pass as the rest of the state, so the card cannot describe a
            // service that was there when the screen appeared and not now.
            diagnostics =
                buildDiagnostics(
                    context,
                    DiagnosticsInput(
                        running = running,
                        uid = uid,
                        method = startMethod,
                        hidingActive = hidingActive,
                        batteryIgnored = batteryIgnored,
                    ),
                )
        }
    }

    fun refreshLater() {
        scope.launch { refresh() }
    }

    /**
     * Undoes our own "ADB without Developer options" setting: the flag goes back on, so the screens the failed start
     * wanted are reachable again.
     */
    fun turnDeveloperOptionsBackOn() {
        ShizukuSettings.setAdbWithoutDeveloperOptions(context, false)
        restoreDeveloperOptions(context)
        refreshLater()
    }

    suspend fun checkForUpdate() {
        updateAvailable =
            runCatching { UpdateHelper.isCheckForUpdatesEnabled() && UpdateHelper.isNewUpdateAvailable() }
                .getOrDefault(false)
        if (updateAvailable) {
            runCatching { UpdateHelper.updateLastPromptedVersion() }
        }
    }

    fun update() {
        scope.launch {
            runCatching { UpdateHelper.update() }
            updateAvailable = false
        }
    }
}

/** The running server's uid, or -1 when there is none to ask. */
internal fun serverUid(running: Boolean): Int =
    if (running) runCatching { Shizuku.requireServer().uid }.getOrDefault(-1) else -1

/**
 * Drops a start status that has nothing left to report. A start that is already running has nothing left to report;
 * without this a "starting" state from a path that finishes elsewhere would stick.
 *
 * The other such state is a failure whose cause was dealt with while the app was away. This screen refreshes when it
 * comes back into view, which is exactly when somebody has just been to Developer options or to the accessibility list
 * and done what the message asked for - so the message is asked about again, and dropped when the thing it wanted is
 * now true. Leaving it there asks for the same step twice and hides the next one behind a Start press.
 */
internal fun clearSettledStartStatus(running: Boolean) {
    if (running) {
        StartStatusReporter.clear()
        return
    }
    val status = StartStatusReporter.status.value
    if (
        status is StartStatus.Failed &&
            !status.kind.stillInTheWay(
                wifiConnected = EnvironmentUtils.isWifiConnected(),
                wirelessDebuggingOn = EnvironmentUtils.isWirelessDebuggingEnabled(),
                adbPort = EnvironmentUtils.getAdbTcpPort(),
            )
    ) {
        // Written down because the message it drops is the one somebody was looking at: a
        // report that says "the step went away" or "the step never went away" is answered
        // by this line, and by nothing else.
        Diag.info(TAG, "dropping the start failure whose cause is gone: ${status.kind}")
        StartStatusReporter.clear()
    }
}

/**
 * Asks for the runtime permissions a start needs before running it. Two stand between a start and its first network
 * operation: Android 16+ gates local-network discovery, and Android 13+ gates the local-only hotspot a no-network (or
 * forced-wireless) start may need. Asking here, on the path that needs them, keeps a fresh install from failing with
 * only a denial in the log.
 */
@Composable
private fun rememberStartWithPermissions(): (method: Int, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    var pendingStartAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val action = pendingStartAction
            pendingStartAction = null
            val permanentlyDenied =
                results.filterValues { !it }.keys.firstOrNull { context.isPermissionPermanentlyDenied(it) }
            if (permanentlyDenied != null) {
                // The dialog will never come back, so the start would fail at discovery or at the
                // hotspot with nothing to explain it: say where the switch is and open it, rather
                // than burning the start on a permission the user cannot grant from here.
                Toast.makeText(context, R.string.permissions_open_settings_hint, Toast.LENGTH_LONG).show()
                context.openAppSettings()
                return@rememberLauncherForActivityResult
            }
            // Otherwise carry on either way: a denial means discovery or the hotspot fails, which
            // the failure card then explains, rather than the tap appearing to do nothing.
            action?.invoke()
        }
    return { method, action ->
        val missing =
            listOfNotNull(
                    localNetworkPermission()?.takeIf { context.needsLocalNetworkPermissionFor(method) },
                    localHotspotPermission()?.takeIf { context.needsLocalHotspotPermissionFor(method) },
                )
                .distinct()
        if (missing.isEmpty()) {
            action()
        } else {
            pendingStartAction = action
            launcher.launch(missing.toTypedArray())
        }
    }
}

/** Keeps [state] current: on every service state change, on resume, on a platform setting change, and at first. */
@Composable
private fun HomeStateEffects(state: HomeState) {
    val context = LocalContext.current
    DisposableEffect(state) {
        // Covers "after each start": refresh every row, not just the state flag.
        val listener: (ShizukuStateMachine.State) -> Unit = { state.refreshLater() }
        ShizukuStateMachine.addListener(listener)
        onDispose { ShizukuStateMachine.removeListener(listener) }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LabSwitch.platformSettingChanges(context).collect { state.readDebugSwitches() }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        state.refreshLater()

        // Asked again every time the screen comes back: what clears this is the platform reading
        // the declaration, or a reboot, and a warning that outlives its cause is one nobody reads.
        state.permissionOwner = readPermissionOwnership(context)
    }

    LaunchedEffect(Unit) {
        state.refresh()

        // Asked once when the screen first opens, and again on every resume: a reinstall
        // commonly leaves the platform answering with a package that owns Shizuku's permission
        // and is not installed any more, and this is what tells the user whose it is.
        state.permissionOwner = readPermissionOwnership(context)
        state.checkForUpdate()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(bottomPadding: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { HomeState(context, scope) }
    var showAdbCommand by remember { mutableStateOf(false) }
    val startStatus by StartStatusReporter.status.collectAsState()
    LaunchedEffect(startStatus) {
        if (startStatus !is StartStatus.Starting) state.startedWithoutNetwork = false
    }

    // A wireless start with no pairing behind it fails at the handshake, and that failure is the
    // only reliable way to learn the device is not paired: a pairing is a connection, not a flag.
    // So it is not left in a card with a Pair button - the pairing flow opens itself, the same
    // dialog that button opens, and the failure goes away with it. If the dialog cannot be shown,
    // the card stays with its button.
    LaunchedEffect(startStatus) {
        if ((startStatus as? StartStatus.Failed)?.kind == StartFailureKind.PAIRING) {
            runCatching { context.showAccessibilityDialog() }.onSuccess { StartStatusReporter.clear() }
        }
    }
    HomeStateEffects(state)

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            windowInsets = watchTopAppBarInsets(),
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            HomeList(
                state = state,
                startStatus = startStatus,
                listState = listState,
                bottomPadding = bottomPadding,
                onShowAdbCommand = { showAdbCommand = true },
            )

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    if (showAdbCommand) {
        AdbCommandDialog(onDismiss = { showAdbCommand = false })
    }
}

@Composable
private fun HomeList(
    state: HomeState,
    startStatus: StartStatus,
    listState: LazyListState,
    bottomPadding: Dp,
    onShowAdbCommand: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val startWithPermissions = rememberStartWithPermissions()
    val diagnosticsTitle = stringResource(R.string.diagnostics_title)

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        // A warning about where Android says Shizuku's permission lives, and nothing more:
        // every part of the app works with it wrong, but other apps look Shizuku up by that
        // permission, so finding out what they find is worth saying - once, and out of the way.
        val ownership = state.permissionOwner
        if (ownership !is PermissionOwnership.Ours && ownership != state.permissionWarningDismissed) {
            item { PermissionWarningCard(ownership, onDismiss = { state.permissionWarningDismissed = ownership }) }
        }

        if (state.updateAvailable) {
            item { UpdateCard(onUpdate = state::update) }
        }

        (startStatus as? StartStatus.Failed)?.let { failed ->
            item {
                StartFailureCard(
                    failed = failed,
                    developerOptionsOn = state.developerOptionsOn,
                    onTurnDeveloperOptionsOn = state::turnDeveloperOptionsBackOn,
                    // Opening the port borrows the wireless connection, so it discovers the port too;
                    // if that needs Wi-Fi, the card comes back offering Connect instead.
                    onOpenAdbPort = {
                        startWithPermissions(ShizukuSettings.StartMethod.USB) {
                            scope.launch { openAdbPortAndStart(context) }
                        }
                    },
                )
            }
        }

        if (!state.batteryIgnored) {
            item {
                BatteryWarningCard(
                    onFix = {
                        SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context) {
                            state.batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context)
                        }
                    }
                )
            }
        }

        // Said here rather than only on the lists, because this is the screen somebody
        // looks at when Shizuku is not running and they want to know why. While hiding is
        // live, a server that dies on its own, and comes back on its own, is the expected
        // behaviour - and an app that hides the connection it runs on cannot avoid it.
        if (state.hidingActive) {
            item { HidingActiveNote() }
        }

        item {
            StatusCard(
                running = state.running,
                uid = state.uid,
                transport = state.transport,
                startMethodLabelRes = startMethodLabelRes(state.startMethod),
            )
        }

        item {
            // The actions sit outside the status card and stay on screen in the
            // same place, so the buttons don't move around as the state changes.
            ServerActionButtons(
                running = state.running,
                starting = startStatus is StartStatus.Starting,
                // Uses whichever method is set in Settings; never guesses from the
                // last one that happened to work.
                onStart = {
                    startWithPermissions(ShizukuSettings.getStartMethod()) {
                        ShizukuReceiverStarter.start(context, userInitiated = true, reason = "home-start")
                    }
                },
                // One tap, no confirmation: stopping is a normal action. The shared stop also
                // cancels a start that is still queued, which a bare Shizuku.exit() cannot reach.
                onStop = { stopShizuku(context) },
                // A bounce: forceStart replaces the running server instead of
                // being ignored as "already running".
                onRestart = {
                    startWithPermissions(ShizukuSettings.getStartMethod()) {
                        ShizukuReceiverStarter.start(
                            context,
                            forceStart = true,
                            userInitiated = true,
                            reason = "home-restart",
                        )
                    }
                },
            )
        }
        item {
            // The three debugging switches, under the server's own, because they are what
            // starting needs and what a person turns off when they are done. The icons name
            // each switch without colour.
            DebuggingActionButtons(
                devOptions = state.devOptions,
                usbDebugging = state.usbDebugging,
                wirelessDebugging = state.wirelessDebugging,
                onDevOptions = state::toggleDeveloperOptions,
                onUsbDebugging = state::offerUsbDebugging,
                onWirelessDebugging = state::offerWirelessDebugging,
            )
            state.pendingStopToggle?.let { (switch, losses) ->
                StopToggleDialog(
                    switch = switch,
                    losses = losses,
                    running = state.running,
                    onConfirm = { state.confirmStopToggle(switch) },
                    onDismiss = { state.pendingStopToggle = null },
                )
            }
        }
        item {
            OtherStartMethods(
                running = state.running,
                startingWithoutNetwork =
                    startStatus is StartStatus.Starting &&
                        (state.startedWithoutNetwork || ShizukuSettings.startsOverLoopback()),
                onStartWireless = {
                    startWithPermissions(ShizukuSettings.StartMethod.WIRELESS) {
                        ShizukuReceiverStarter.start(
                            context,
                            userInitiated = true,
                            startMethod = ShizukuSettings.StartMethod.WIRELESS,
                            reason = "home-wireless",
                        )
                    }
                },
                onStartLoopback = {
                    state.startedWithoutNetwork = true
                    startWithPermissions(ShizukuSettings.StartMethod.LOOPBACK) {
                        ShizukuReceiverStarter.start(
                            context,
                            userInitiated = true,
                            startMethod = ShizukuSettings.StartMethod.LOOPBACK,
                            reason = "home-loopback",
                        )
                    }
                },
                onStartUsb = {
                    ShizukuReceiverStarter.start(
                        context,
                        userInitiated = true,
                        startMethod = ShizukuSettings.StartMethod.USB,
                        reason = "home-usb",
                    )
                },
                onShowAdbCommand = onShowAdbCommand,
            )
        }
        item { DeviceRows(selinuxRes = state.selinuxRes, seccompRes = state.seccompRes) }

        if (state.diagnostics.isNotEmpty()) {
            item {
                // Last of the state, after the device rows: the status card is the
                // glance, this is the whole answer, and it is the one place that puts it
                // on the clipboard. Whoever needs it has already scrolled this far.
                DiagnosticsCard(
                    text = state.diagnostics,
                    onCopy = { copyDiagnostics(context, diagnosticsTitle, state.diagnostics) },
                )
            }
        }
    }
}

private fun copyDiagnostics(context: Context, title: String, diagnostics: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(title, diagnostics))
    Toast.makeText(context, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
}

@Composable
private fun PermissionWarningCard(ownership: PermissionOwnership, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text =
                    stringResource(
                        if (ownership is PermissionOwnership.Other) R.string.home_dialog_duplicate_app_detected_title
                        else R.string.home_dialog_reboot_required_title
                    ),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text =
                    if (ownership is PermissionOwnership.Other) {
                        stringResource(R.string.home_permission_owned_by, ownership.packageName)
                    } else {
                        stringResource(R.string.home_permission_not_registered)
                    },
                style = MaterialTheme.typography.bodyMedium,
            )
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(R.string.action_dismiss)) }
        }
    }
}

@Composable
private fun UpdateCard(onUpdate: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.snackbar_update_available),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            PillButton(onClick = onUpdate) { Text(stringResource(R.string.update)) }
        }
    }
}

/** The button on an error card that does something about the error. */
@Composable
private fun ErrorActionButton(@StringRes text: Int, onClick: () -> Unit) {
    Button(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
    ) {
        Text(stringResource(text))
    }
}

@Composable
private fun StartFailureCard(
    failed: StartStatus.Failed,
    developerOptionsOn: Boolean,
    onTurnDeveloperOptionsOn: () -> Unit,
    onOpenAdbPort: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        // Message on top, actions stacked full-width underneath, so they do not read as one control.
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                // The failures that name a command to run mark it with <b>.
                text = "${stringResource(R.string.start_failed)}: " + failed.message.stripHtmlTags(),
                style = MaterialTheme.typography.bodyMedium,
            )

            // Two of these failures are answered by a screen that lives
            // under Developer options, which our own setting can hide so
            // those cards say why, and offer the one tap that puts it back
            // instead of a button that opens nothing.
            val needsDeveloperOptions =
                failed.kind == StartFailureKind.SETTINGS || failed.kind == StartFailureKind.PAIRING
            val developerOptionsHidden = needsDeveloperOptions && !developerOptionsOn

            if (developerOptionsHidden) {
                Text(
                    text = stringResource(R.string.start_failed_developer_options_off),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (developerOptionsHidden) {
                    ErrorActionButton(R.string.action_turn_on_developer_options, onTurnDeveloperOptionsOn)
                } else {
                    StartFailureAction(failed.kind, onOpenAdbPort)
                }

                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { StartStatusReporter.clear() },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer),
                    colors =
                        ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                ) {
                    Text(stringResource(R.string.action_dismiss))
                }
            }
        }
    }
}

/** The one step that answers a start failure of [kind], for the kinds that have one. */
@Composable
private fun StartFailureAction(kind: StartFailureKind, onOpenAdbPort: () -> Unit) {
    val context = LocalContext.current
    when (kind) {
        StartFailureKind.WIFI ->
            ErrorActionButton(R.string.connect) {
                runCatching { context.startActivity(SettingsPage.InternetPanel.buildIntent(context)) }
            }
        StartFailureKind.PORT -> ErrorActionButton(R.string.action_open_adb_port, onOpenAdbPort)
        // The same thing the adb command would buy, done by hand: switching wireless debugging on
        // in Developer options. Shizuku can't do it without WRITE_SECURE_SETTINGS, but the user
        // can, and not everyone has adb to hand.
        StartFailureKind.SETTINGS ->
            ErrorActionButton(R.string.wireless_debugging) {
                runCatching { SettingsPage.Developer.HighlightWirelessDebugging.launch(context) }
            }
        StartFailureKind.PAIRING ->
            ErrorActionButton(R.string.action_pair) {
                // Pair without typing: the code is read out of the system dialog. The manual
                // flow stays one tap away in that dialog.
                runCatching { context.showAccessibilityDialog() }
            }
        StartFailureKind.GENERIC -> Unit
    }
}

@Composable
private fun BatteryWarningCard(onFix: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.home_battery_warning),
                style = MaterialTheme.typography.bodyMedium,
            )

            Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                ErrorActionButton(R.string.snackbar_action_fix, onFix)
            }
        }
    }
}

@Composable
private fun HidingActiveNote() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        // The summary alone: the sentence already says what is happening and why.
        Text(
            text = stringResource(R.string.home_hiding_active_note),
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Asks before turning off a debugging switch that would cut a connection, saying which and why. */
@Composable
private fun StopToggleDialog(
    switch: LabSwitch,
    losses: List<AdbEnvironment.Loss>,
    running: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val toggleName = stringResource(switch.label)
    val statusText =
        stringResource(
            when (StartConfigPolicy.serverKind(running)) {
                StartConfigPolicy.ServerKind.NOT_RUNNING -> R.string.debug_switch_status_not_running
                StartConfigPolicy.ServerKind.ADB -> R.string.debug_switch_status_adb
            }
        )
    val reasonText =
        losses
            .map { loss ->
                when (loss) {
                    AdbEnvironment.Loss.ShizukuStops -> stringResource(R.string.debug_switch_off_only_transport)
                    is AdbEnvironment.Loss.TcpPortCloses ->
                        stringResource(R.string.debug_switch_off_classic_port, loss.port)
                }
            }
            .joinToString("\n\n")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.debug_switch_off_title, toggleName)) },
        text = { Text("$statusText\n\n$reasonText") },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.turn_off)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** The chevron's turn when the section it folds is open. */
private const val CHEVRON_OPEN_DEGREES = 180f

/**
 * The ways to start, as cards rather than rows: each one is a decision with a reason attached, so it gets an icon to be
 * recognised by and a body that says the trade. The start options are disabled while Shizuku is running, because
 * starting again does nothing and Restart is how you relaunch it.
 *
 * Folded away by default behind one card. The button above already starts with whichever method is set, so these are
 * the ones you go looking for rarely, and four cards of explanation for them is most of the home screen when what
 * somebody came to look at is whether Shizuku is running.
 */
@Composable
private fun OtherStartMethods(
    running: Boolean,
    startingWithoutNetwork: Boolean,
    onStartWireless: () -> Unit,
    onStartLoopback: () -> Unit,
    onStartUsb: () -> Unit,
    onShowAdbCommand: () -> Unit,
) {
    val context = LocalContext.current
    // Saved, so the section somebody opened is still open after a rotation.
    var open by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExpressiveCard(
            icon = Icons.Rounded.MoreHoriz,
            title = stringResource(R.string.home_other_methods),
            onClick = { open = !open },
            trailing = {
                val turn by
                    animateFloatAsState(
                        targetValue = if (open) CHEVRON_OPEN_DEGREES else 0f,
                        label = "otherMethodsChevron",
                    )
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(turn),
                )
            },
        )

        if (open) {
            ExpressiveCard(
                icon = Icons.Rounded.Wifi,
                title = stringResource(R.string.home_wireless_adb_title),
                body = stringResource(R.string.home_wireless_adb_summary),
                enabled = !running,
                onClick = onStartWireless,
            )
            // Writing adb_wifi_enabled is how this start works, so it needs
            // WRITE_SECURE_SETTINGS, which a running Shizuku grants itself.
            val canWriteSettings = context.canWriteSecureSettings()
            ExpressiveCard(
                icon = Icons.Outlined.WifiTethering,
                title = stringResource(R.string.home_loopback_title),
                // It can spend two minutes asking before it either starts or gives
                // up, and a card that only spins for that long reads as stuck.
                body =
                    stringResource(
                        when {
                            !canWriteSettings -> R.string.settings_needs_write_secure_settings
                            startingWithoutNetwork -> R.string.home_wireless_adb_starting_without_wifi
                            else -> R.string.home_loopback_summary
                        }
                    ),
                enabled = !running && canWriteSettings,
                onClick = onStartLoopback,
            )
            ExpressiveCard(
                icon = Icons.Rounded.Usb,
                title = stringResource(R.string.home_usb_adb_title),
                body = usbStartBody(),
                enabled = !running,
                onClick = onStartUsb,
            )
            // Starting from a computer is the same kind of decision as the rest, so it is a card as well.
            ExpressiveCard(
                icon = Icons.Rounded.Computer,
                title = stringResource(R.string.intents_adb_command),
                // The command itself is long enough to swamp a card; it lives in the
                // dialog this opens, where it can be copied.
                body = stringResource(R.string.home_adb_command_summary),
                enabled = !running,
                onClick = onShowAdbCommand,
            )
        }
    }
}

/**
 * What the USB card says. A USB start needs the TCP port; with no network and no port, the wireless card above is the
 * other way.
 */
@Composable
private fun usbStartBody(): String {
    val noPort = EnvironmentUtils.getAdbTcpPort() <= 0
    return when {
        !EnvironmentUtils.isWifiConnected() && noPort ->
            stringResource(R.string.home_usb_adb_needs_network).stripHtmlTags()
        else -> stringResource(R.string.home_usb_adb_summary).stripHtmlTags()
    }
}

/** Same rows KernelSU's manager shows, so the device is described the same way in both apps. */
@Composable
private fun DeviceRows(@StringRes selinuxRes: Int?, @StringRes seccompRes: Int?) {
    val rows =
        listOf(
            R.string.home_device_manager_version to BuildConfig.VERSION_NAME,
            R.string.home_device_android_version to androidVersion(),
            R.string.home_device_kernel_version to kernelVersion(),
            R.string.home_device_model to deviceModel(),
            R.string.home_device_fingerprint to (Build.FINGERPRINT ?: "-"),
            R.string.home_device_selinux to (selinuxRes?.let { stringResource(it) } ?: "-"),
            R.string.home_device_seccomp to (seccompRes?.let { stringResource(it) } ?: "-"),
        )
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        rows.forEach { (label, value) ->
            item {
                SegmentedListItem(
                    headlineContent = { Text(stringResource(label)) },
                    supportingContent = { Text(value) },
                )
            }
        }
    }
}

@Composable
private fun AdbCommandDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.intents_adb_command)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Starter.adbCommand, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.intents_adb_command_linked))
                Text(Starter.linkedAdbCommand, fontFamily = FontFamily.Monospace)
            }
        },
        confirmButton = {
            PillButton(
                onClick = {
                    if (ClipboardUtils.put(context, Starter.adbCommand)) {
                        Toast.makeText(context, R.string.toast_copied_to_clipboard, Toast.LENGTH_SHORT).show()
                    }
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.copy))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun StatusCard(
    running: Boolean,
    transport: String,
    uid: Int,
    @StringRes startMethodLabelRes: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
        StatusSummaryCard(running)
        StatusFactsCard(
            running = running,
            uid = uid,
            transport = transport,
            startMethodLabelRes = startMethodLabelRes,
        )
    }
}

/**
 * The state at a glance: the badge, what the service is doing, and whether it is active. The facts are in their own
 * card underneath so the summary can breathe and the values keep their own alignment.
 */
@Composable
private fun StatusSummaryCard(running: Boolean) {
    // "Stopped" is a normal state, not an error, so a neutral surface rather than a red one.
    val containerColor =
        if (running) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val contentColor =
        if (running) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val shape = MaterialTheme.shapes.large
    val outlined = LocalAmoledTheme.current && !running

    Surface(
        modifier =
            Modifier.fillMaxWidth()
                .then(
                    if (outlined) {
                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    } else {
                        Modifier
                    }
                ),
        color = containerColor,
        contentColor = contentColor,
        shape = shape,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The badge is the content colour at low alpha, so the glyph keeps its contrast
            // instead of becoming a second colour role.
            // AMOLED paints every surface black, so the ring is what keeps the badge
            // from disappearing into the stopped card.
            Surface(
                modifier = Modifier.size(58.dp),
                shape = CircleShape,
                color = contentColor.copy(alpha = 0.12f),
                contentColor = contentColor,
                border =
                    if (LocalAmoledTheme.current) {
                        BorderStroke(1.dp, contentColor.copy(alpha = 0.45f))
                    } else {
                        null
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (running) Icons.Rounded.Check else Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(if (running) R.string.running else R.string.status_stopped_short),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(
                        if (running) R.string.home_status_service_active else R.string.home_status_service_stopped
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.74f),
                )
            }
        }
    }
}

/**
 * The facts in a row of their own: how the server was started, what Start will do next, the wire, and the uid. The same
 * facts are also in the diagnostics card at the end of the page, where they are one block for copying.
 */
@Composable
private fun StatusFactsCard(
    running: Boolean,
    uid: Int,
    transport: String,
    @StringRes startMethodLabelRes: Int,
) {
    val context = LocalContext.current
    val shape = MaterialTheme.shapes.large
    val borderColor =
        if (LocalAmoledTheme.current) {
            MaterialTheme.colorScheme.outlineVariant
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        }
    val facts =
        listOf(
            StatusFactEntry(
                label = R.string.current,
                value =
                    StartConfigPolicy.serverKind(running).labelRes()?.let { stringResource(it) }
                        ?: stringResource(R.string.status_value_none),
            ),
            StatusFactEntry(
                label = R.string.default_label,
                value = stringResource(startMethodLabelRes),
            ),
            StatusFactEntry(
                label = R.string.transport,
                value = transport,
            ),
            StatusFactEntry(
                label = R.string.uid,
                value = if (uid < 0) stringResource(R.string.status_value_none) else uid.toString(),
                detail = uidName(context, uid),
            ),
        )

    Surface(
        modifier = Modifier.fillMaxWidth().border(1.dp, borderColor, shape),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shape,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 14.dp),
            // Top, not centre: the uid has a detail line under it, and centring the column
            // would lift its label above the other three.
            verticalAlignment = Alignment.Top,
        ) {
            facts.forEachIndexed { index, fact ->
                if (index > 0) {
                    VerticalDivider(
                        modifier = Modifier.align(Alignment.CenterVertically).height(44.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
                StatusFact(
                    fact,
                    Modifier.weight(1f).padding(horizontal = 4.dp),
                )
            }
        }
    }
}

/** What this screen's own decisions are filed under in the on-device log. */
private const val TAG = "StartStatus"

/**
 * KernelSU's fallback for the device name: manufacturer, brand when it differs, model. On a Nothing phone this is the
 * name KSU shows too.
 */
private fun deviceModel(): String = buildString {
    // Capitalised because manufacturers report themselves in lowercase ("samsung"),
    // and without their marketing-name layer there is nothing else to show.
    append(Build.MANUFACTURER.replaceFirstChar { it.uppercase() })
    if (!Build.BRAND.equals(Build.MANUFACTURER, ignoreCase = true)) {
        append(' ').append(Build.BRAND)
    }
    append(' ').append(Build.MODEL)
}

private fun kernelVersion(): String = System.getProperty("os.version").orEmpty().ifEmpty { "-" }

/** The Android release beside its API level, which is the pair that names it: "16 (SDK 36)". */
private fun androidVersion(): String = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

/** The kernel's SELinux state for the device card; see [readSelinuxMode]. */
@StringRes
private fun readSelinuxStatus(): Int? =
    when (readSelinuxMode()) {
        SelinuxMode.ENFORCING -> R.string.selinux_enforcing
        SelinuxMode.PERMISSIVE -> R.string.selinux_permissive
        SelinuxMode.DISABLED -> R.string.disabled
        null -> null
    }

/** Seccomp mode for this process, from our own /proc entry. */
@StringRes
private fun readSeccompStatus(): Int? {
    val mode =
        runCatching {
                File("/proc/self/status")
                    .readLines()
                    .firstOrNull { it.startsWith("Seccomp:") }
                    ?.substringAfter(':')
                    ?.trim()
            }
            .getOrNull()

    return when (mode) {
        "0" -> R.string.disabled
        "1" -> R.string.seccomp_strict
        "2" -> R.string.seccomp_filter
        else -> null
    }
}

/** Reads what the device card shows, off the main thread. */
internal fun readDeviceStatus(): Pair<Int?, Int?> = readSelinuxStatus() to readSeccompStatus()

/**
 * One fact in the status row. Each takes an equal share of the width so the rules land in even gaps, and long values
 * ellipsise inside their share rather than pushing the next one along.
 */
private data class StatusFactEntry(
    @param:StringRes val label: Int,
    val value: String,
    /** A quieter line under the value, for what the value is called rather than what it is. */
    val detail: String? = null,
)

/**
 * One fact: its label above its value, centred in its own share of the row. The four columns are equals, so centring
 * them keeps the gaps even and stops the last one reading as a separate, flush-left block.
 */
@Composable
private fun StatusFact(fact: StatusFactEntry, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AutoSizeText(
            text = stringResource(fact.label),
            style = MaterialTheme.typography.bodySmall,
            color = LocalContentColor.current.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        AutoSizeText(
            text = fact.value,
            // One step up from the label and no more: four facts share the width. The value
            // may use two lines, but its font shrinks first so the row keeps its shape.
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
        fact.detail?.let {
            AutoSizeText(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/**
 * The three debugging switches, as three buttons under the server's own.
 *
 * Two lines each, with the break after the first word. The label shrinks to keep those lines whole instead of adding a
 * third line made of a stray "s" or the end of a word.
 */
@Composable
private fun DebuggingActionButtons(
    devOptions: Boolean,
    usbDebugging: Boolean,
    wirelessDebugging: Boolean,
    onDevOptions: () -> Unit,
    onUsbDebugging: () -> Unit,
    onWirelessDebugging: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DebuggingButton(
            icon = Icons.Rounded.Code,
            label = stringResource(R.string.developer_options),
            on = devOptions,
            onClick = onDevOptions,
        )
        DebuggingButton(
            icon = Icons.Rounded.Usb,
            label = stringResource(R.string.usb_debugging),
            on = usbDebugging,
            onClick = onUsbDebugging,
        )
        DebuggingButton(
            icon = Icons.Rounded.Wifi,
            label = stringResource(R.string.wireless_debugging),
            on = wirelessDebugging,
            onClick = onWirelessDebugging,
        )
    }
}

@Composable
private fun RowScope.DebuggingButton(
    icon: ImageVector,
    label: String,
    on: Boolean,
    onClick: () -> Unit,
) {
    Button(
        // The height a two-line label needs; a longer translation grows the button instead
        // of being cut off.
        modifier = Modifier.weight(1f).heightIn(min = 64.dp),
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        // The theme's own roles rather than a fixed blue: with dynamic colour on, "on" is the
        // wallpaper's accent, and with it off it is the brand seed - the same pair the rest of the
        // screen is drawn in. Restart keeps its blue on purpose, because it is an action and not a
        // state, and a state that changes colour with the wallpaper would stop being recognisable.
        colors =
            ButtonDefaults.buttonColors(
                containerColor =
                    if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor =
                    if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        // On the pure black theme that off container is black as well, so the same hairline the
        // other quiet buttons wear is what says where the button is.
        border =
            if (LocalAmoledTheme.current && !on) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            } else {
                null
            },
    ) {
        Row(
            // No fillMaxWidth here: the icon and label are centred as one group. Letting the
            // label take the remaining width would leave the icon at the button's edge.
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            AutoSizeText(
                // The break goes after the first word rather than into the string: a
                // translation keeps its own words, and the font shrinks only if one of
                // those words still does not fit on its line.
                text = label.replaceFirst(' ', '\n'),
                // Both lines sit centred under each other, and the group is centred in the
                // button by the row above.
                textAlign = TextAlign.Center,
                maxLines = 2,
                fillWidth = false,
            )
        }
    }
}

/** A button's glyph and label, kept together and centred in the pill. */
@Composable
private fun ButtonIconLabel(
    icon: ImageVector,
    label: String,
    textAlign: TextAlign = TextAlign.Center,
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            textAlign = textAlign,
        )
    }
}

/** Restart's blue; see the note where it is used. */
private val RestartBlue = Color(0xFF2563EB)

/**
 * Start, Stop and Restart below the status card, all always visible. An action that doesn't apply right now is disabled
 * rather than hidden, so the row never shifts. A start in flight shows as progress inside Start, where the eye already
 * is.
 *
 * The row is a set of equals: the pill shape and a minimum height are set here rather than left to the button default,
 * because a longer translation wraps and the default shape turns into a rounded rectangle while its one-line neighbours
 * stay pills. The button grows when the label needs more room, so the translation is not cut off.
 */
@Composable
private fun ServerActionButtons(
    running: Boolean,
    starting: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
) {
    // The minimum keeps the row compact when the labels fit and lets a wrapped translation
    // grow the button when it does not. The smaller horizontal padding leaves long words more
    // width before they have to break.
    val buttonPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            enabled = !running && !starting,
            onClick = onStart,
            shape = CircleShape,
            contentPadding = buttonPadding,
        ) {
            if (starting) {
                // The morphing loader rather than a ring: it is the shape Material 3
                // gives an action that is running, and it is legible at button size.
                LoadingIndicator(
                    modifier = Modifier.size(22.dp),
                    // The button is disabled while starting, so pick a colour that
                    // still reads against the disabled container.
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                ButtonIconLabel(
                    icon = Icons.Rounded.PlayArrow,
                    label = stringResource(R.string.start),
                )
            }
        }

        // Red: stopping is the destructive one, and the theme's error role stays red
        // whatever the seed colour is. Enabled while a start is in flight as well: that is
        // precisely when a start that hangs has to be called off.
        Button(
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            enabled = running || starting,
            onClick = onStop,
            shape = CircleShape,
            contentPadding = buttonPadding,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
        ) {
            ButtonIconLabel(
                icon = Icons.Rounded.Stop,
                label = stringResource(R.string.stop),
            )
        }

        // Blue on purpose: Material 3 has no blue role and the palette is seeded from
        // the wallpaper or the brand colour, so a role here would come out indigo or
        // teal depending on the theme.
        Button(
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            enabled = running,
            onClick = onRestart,
            shape = CircleShape,
            contentPadding = buttonPadding,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = RestartBlue,
                    contentColor = Color.White,
                ),
        ) {
            ButtonIconLabel(
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.action_restart),
            )
        }
    }
}

/**
 * What Android answers about Shizuku's own permission.
 *
 * Both look-ups are wrapped because "not there" is one of the answers and the platform says it by throwing. The group
 * is asked as well as the permission: a reinstall can leave either of them unprocessed, and the two together are what
 * tells the two states apart.
 */
private fun readPermissionOwnership(context: Context): PermissionOwnership {
    val manager = context.packageManager
    val owner =
        runCatching {
                manager.getPermissionInfo(Manifest.permission.API_V23, 0).packageName
            }
            .getOrNull()
    val groupResolved =
        runCatching {
                manager.getPermissionGroupInfo(Manifest.permission_group.API, 0)
            }
            .isSuccess

    return permissionOwnership(context.packageName, owner, groupResolved)
}
