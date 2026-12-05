package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.materialkolor.PaletteStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.manage.LabSwitch
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.settings.BugReportDialogActivity
import moe.shizuku.manager.settings.SettingsBackup
import moe.shizuku.manager.start.AdbEnvironment
import moe.shizuku.manager.start.AdbPortPersistence
import moe.shizuku.manager.start.applyAdbWithoutDeveloperOptions
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.start.liveAdbEnvironment
import moe.shizuku.manager.start.restoreDeveloperOptions
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.ui.Detail
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedColumnScope
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.televisionReturnFocus
import moe.shizuku.manager.ui.theme.DEFAULT_ACCENT_COLOR
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.ui.theme.ThemeState
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SelinuxMode
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.findActivity
import moe.shizuku.manager.utils.readSelinuxMode
import moe.shizuku.manager.worker.UpdateCheckWorker

/** The value the accent dialog uses to open the free-form HEX entry. */
private const val CUSTOM_ACCENT = "custom"

/** The seeds offered when the system palette is off. */
private val AccentChoices =
    listOf(
        DEFAULT_ACCENT_COLOR to R.string.settings_accent_indigo,
        "#6750A4" to R.string.settings_accent_purple,
        "#1565C0" to R.string.settings_accent_blue,
        "#006A6A" to R.string.settings_accent_teal,
        "#2E6B30" to R.string.settings_accent_green,
        "#8B5000" to R.string.settings_accent_orange,
        "#8E4585" to R.string.settings_accent_pink,
    )

/** The digits of a HEX colour. */
private const val ACCENT_DIGITS = 6

/** The digits of the largest TCP port. */
private const val PORT_DIGITS = 5

private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

/** A six-digit HEX colour in the form the theme stores, or null when it is not one. */
internal fun normalizedAccentHex(value: String): String? {
    val digits = value.trim().removePrefix("#")
    if (digits.length != ACCENT_DIGITS || !digits.all { it.isHexDigit() }) return null
    return "#${digits.uppercase()}"
}

/** The material-kolor styles offered with a custom accent. */
private val PaletteStyles =
    listOf(
        PaletteStyle.TonalSpot,
        PaletteStyle.Vibrant,
        PaletteStyle.Expressive,
        PaletteStyle.Monochrome,
    )

@StringRes
private fun paletteLabelRes(style: PaletteStyle): Int =
    when (style) {
        PaletteStyle.Vibrant -> R.string.settings_palette_vibrant
        PaletteStyle.Expressive -> R.string.settings_palette_expressive
        PaletteStyle.Monochrome -> R.string.settings_palette_monochrome
        else -> R.string.settings_palette_tonal_spot
    }

/** The settings categories. The tab lists these and opens one at a time. */
private enum class SettingsSection(
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int,
    val icon: ImageVector,
) {
    STARTUP(
        R.string.settings_section_startup,
        R.string.settings_section_startup_summary,
        Icons.Outlined.PowerSettingsNew,
    ),
    WIRELESS(
        R.string.wireless_debugging,
        R.string.settings_section_wireless_summary,
        Icons.Outlined.Wifi,
    ),
    TOOLS(
        R.string.settings_section_tools,
        R.string.settings_section_tools_summary,
        Icons.Outlined.Tune,
    ),
    APPEARANCE(
        R.string.settings_section_appearance,
        R.string.settings_section_appearance_summary,
        Icons.Outlined.Palette,
    ),
}

/** A dialog the settings screen has open, with what it needs to act. */
private sealed interface SettingsDialog {
    /** Applying [action] needs the server restarted; [wifiNote] adds that the restart needs Wi-Fi. */
    class Restart(val wifiNote: Boolean, val action: () -> Unit) : SettingsDialog

    data object CloseTcp : SettingsDialog

    data object HideDeveloperOptions : SettingsDialog

    /** Battery optimisation is in the way of [action]. */
    class Battery(val action: () -> Unit) : SettingsDialog

    class Restore(val backup: SettingsBackup.Backup) : SettingsDialog

    data object Theme : SettingsDialog

    data object Accent : SettingsDialog

    data object CustomAccent : SettingsDialog

    data object Palette : SettingsDialog

    data object TcpPort : SettingsDialog

    data object StartMethod : SettingsDialog

    data object Update : SettingsDialog
}

/**
 * What the settings screen shows and changes, read from the settings when the screen is built.
 *
 * Coroutines go through [scope], the screen's, so a write started from a category or a dialog is not cancelled when
 * that leaves the screen.
 */
private class SettingsState(private val context: Context, val scope: CoroutineScope) {
    var dialog by mutableStateOf<SettingsDialog?>(null)

    var startOnBoot by mutableStateOf(ShizukuSettings.getStartOnBoot())
    var watchdog by mutableStateOf(ShizukuSettings.getWatchdog())
    var autoDisableUsb by mutableStateOf(ShizukuSettings.getAutoDisableUsbDebugging())
    var autoDisableUsbAfterStart by mutableStateOf(ShizukuSettings.getAutoDisableUsbDebuggingAfterStart())
    var autoDisableWireless by mutableStateOf(ShizukuSettings.getAutoDisableWirelessDebugging())
    var autoDisableWirelessAfterStart by mutableStateOf(ShizukuSettings.getAutoDisableWirelessDebuggingAfterStart())
    var startMethod by mutableIntStateOf(ShizukuSettings.getStartMethod())
    var waitForWifi by mutableStateOf(ShizukuSettings.getWaitForWifi())
    val overLoopback
        get() = startMethod == ShizukuSettings.StartMethod.LOOPBACK

    var persistAdbPort by mutableStateOf(ShizukuSettings.getPersistAdbPort())
    var tcpMode by mutableStateOf(ShizukuSettings.getTcpMode())
    var tcpPort by mutableStateOf(ShizukuSettings.getTcpPort().toString())
    var updateMode by mutableIntStateOf(ShizukuSettings.getUpdateMode())
    var nightMode by mutableIntStateOf(ShizukuSettings.getNightMode())
    var useSystemColor by mutableStateOf(booleanPreference(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, true))
    var blackNight by mutableStateOf(booleanPreference(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, false))
    var blackNightBackgroundOnly by
        mutableStateOf(booleanPreference(ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY, false))
    var highContrast by mutableStateOf(booleanPreference(ShizukuSettings.Keys.KEY_HIGH_CONTRAST, false))
    var showScrollToTop by mutableStateOf(ShizukuSettings.getShowScrollToTop())
    var accentColor by
        mutableStateOf(
            normalizedAccentHex(
                ShizukuSettings.getPreferences().getString(ShizukuSettings.Keys.KEY_ACCENT_COLOR, DEFAULT_ACCENT_COLOR)
                    ?: DEFAULT_ACCENT_COLOR
            ) ?: DEFAULT_ACCENT_COLOR
        )
    var paletteStyle by
        mutableStateOf(
            runCatching {
                    PaletteStyle.valueOf(
                        ShizukuSettings.getPreferences()
                            .getString(ShizukuSettings.Keys.KEY_PALETTE_STYLE, PaletteStyle.TonalSpot.name)
                            ?: PaletteStyle.TonalSpot.name
                    )
                }
                .getOrDefault(PaletteStyle.TonalSpot)
        )

    var legacyPairing by mutableStateOf(ShizukuSettings.getLegacyPairing())
    var secureQuickTiles by mutableStateOf(ShizukuSettings.getSecureQuickTiles())
    var requireGrantAuthentication by mutableStateOf(ShizukuSettings.getRequireGrantAuthentication())
    var adbWithoutDeveloperOptions by mutableStateOf(ShizukuSettings.getAdbWithoutDeveloperOptions())
    var adbWithoutDeveloperOptionsAfterStart by
        mutableStateOf(ShizukuSettings.getAdbWithoutDeveloperOptionsAfterStart())

    // Whether Loopback can write the setting it works through, which is what decides if it
    // is offered at all. It arrives without this screen being told - a running Shizuku grants
    // itself the permission, and `pm grant` from a computer does the same - so it is read
    // again every time the screen is come back to rather than once when it is built.
    // True when a secure setting can be written either way: the app's own grant, or the running
    // server, which is shell and may write them itself. A phone whose shell cannot grant
    // permissions has no other route.
    var writeSecureSettings by mutableStateOf(context.canWriteSecureSettings())

    // What runs now and the two debugging switches, for the rows that would cut the running server. Read again on
    // resume, whenever a switch changes, and whenever the server starts or stops.
    var liveEnvironment by mutableStateOf(context.liveAdbEnvironment())

    fun readLive() {
        liveEnvironment = context.liveAdbEnvironment()
    }

    /** Whether [off] after a start would stop the server running now. */
    fun cutsRunningServer(off: AdbEnvironment.Event): Boolean =
        AdbEnvironment.Loss.ShizukuStops in liveEnvironment.lossesFrom(off)

    fun applyAccentColor(value: String) {
        ShizukuSettings.getPreferences().edit { putString(ShizukuSettings.Keys.KEY_ACCENT_COLOR, value) }
        accentColor = value
        ThemeState.refresh()
    }

    fun applyPaletteStyle(value: PaletteStyle) {
        ShizukuSettings.getPreferences().edit { putString(ShizukuSettings.Keys.KEY_PALETTE_STYLE, value.name) }
        paletteStyle = value
        ThemeState.refresh()
    }

    /**
     * Applies the setting and keeps the switch honest: if the writes were refused (no WRITE_SECURE_SETTINGS yet) the
     * setting is put back rather than left showing on for something that did not happen.
     */
    fun changeAdbWithoutDeveloperOptions(enable: Boolean) {
        val applied =
            if (enable) {
                applyAdbWithoutDeveloperOptions(context)
            } else {
                // The way back is a write as well, and the permission can be gone since the
                // setting was switched on - a reinstall under a new key loses it - so this is
                // the one place where being refused would otherwise leave Developer options
                // hidden and the switch claiming they are not. A refusal keeps the setting as
                // it was, which is what the device is actually in.
                restoreDeveloperOptions(context)
            }
        ShizukuSettings.setAdbWithoutDeveloperOptions(context, if (applied) enable else !enable)
        adbWithoutDeveloperOptions = ShizukuSettings.getAdbWithoutDeveloperOptions()
        if (!applied) {
            Toast.makeText(
                    context,
                    context.getString(R.string.settings_adb_without_developer_options_failed),
                    Toast.LENGTH_LONG,
                )
                .show()
        }
    }
}

internal fun booleanPreference(key: String, default: Boolean): Boolean =
    ShizukuSettings.getPreferences().getBoolean(key, default)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    bottomPadding: Dp,
    onOpenDetail: (Detail) -> Unit,
    onRunSetup: () -> Unit,
    showNavigationBarSetting: Boolean = false,
    alwaysShowNavigationBar: Boolean = false,
    onAlwaysShowNavigationBarChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val state = remember { SettingsState(context, scope) }

    // Null is the index. Anything else is one of the short category screens.
    var section by rememberSaveable { mutableStateOf<SettingsSection?>(null) }

    // Read off the main thread: finding out runs commands.
    val selinuxPermissive by
        produceState(initialValue = false) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching { readSelinuxMode() }
                        .getOrNull()
                        .let {
                            it == SelinuxMode.PERMISSIVE || it == SelinuxMode.DISABLED
                        }
                }
        }
    // The persistent ADB port follows the start method and TCP mode as they change: written where
    // the start without Wi-Fi needs it (switching to that method while the server runs must not wait
    // for the next start with a network), taken back when the fallback wrote it and the start no
    // longer needs it. Through the server, so only while it runs; otherwise the next start that gets
    // through does the same. Sends nothing on a device the fallback is not for.
    LaunchedEffect(state.startMethod, state.tcpMode) {
        if (!ShizukuStateMachine.isRunning()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { AdbPortPersistence.reconcile(context.applicationContext, state.startMethod) }
        }
        state.persistAdbPort = ShizukuSettings.getPersistAdbPort()
    }

    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val count = withContext(Dispatchers.IO) { SettingsBackup.export(context, uri) }
                Toast.makeText(
                        context,
                        if (count != null) {
                            resources.getQuantityString(R.plurals.settings_backup_exported, count, count)
                        } else {
                            resources.getString(R.string.settings_backup_export_failed)
                        },
                        Toast.LENGTH_LONG,
                    )
                    .show()
            }
        }

    val restoreLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val backup = withContext(Dispatchers.IO) { SettingsBackup.read(context, uri) }
                if (backup == null) {
                    Toast.makeText(
                            context,
                            R.string.settings_backup_unreadable,
                            Toast.LENGTH_LONG,
                        )
                        .show()
                } else {
                    state.dialog = SettingsDialog.Restore(backup)
                }
            }
        }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LabSwitch.platformSettingChanges(context).collect { state.readLive() }
        }
    }
    DisposableEffect(Unit) {
        val listener: (ShizukuStateMachine.State) -> Unit = { state.readLive() }
        ShizukuStateMachine.addListener(listener)
        onDispose { ShizukuStateMachine.removeListener(listener) }
    }

    // The language can be changed without this screen: from Android 13 the system's own per-app
    // language screen sets it too, and the framework rebuilds the activities rather than the
    // process, so the row would go on naming the language that used to be chosen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        state.writeSecureSettings = context.canWriteSecureSettings()
        state.readLive()
    }

    val currentSection = section

    // Back leaves the category before it leaves the tab.
    BackHandler(enabled = currentSection != null) { section = null }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    if (currentSection == null) stringResource(R.string.settings)
                    else stringResource(currentSection.titleRes)
                )
            },
            navigationIcon = {
                if (currentSection != null) {
                    IconButton(onClick = { section = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                }
            },
            windowInsets = watchTopAppBarInsets(),
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                when (currentSection) {
                    null -> {
                        item { SectionIndex(onOpen = { section = it }) }
                        item { AboutSection(state) }
                    }
                    SettingsSection.STARTUP -> item { StartupSection(state) }
                    SettingsSection.WIRELESS -> item { WirelessSection(state, selinuxPermissive) }
                    SettingsSection.TOOLS -> {
                        item { ToolsSection(state, onOpenDetail, onRunSetup) }
                        item { SettingsSectionHeader(titleRes = R.string.settings_backup_section) }
                        item {
                            BackupSection(
                                onExport = { exportLauncher.launch(SettingsBackup.fileName()) },
                                onRestore = {
                                    restoreLauncher.launch(
                                        arrayOf(
                                            "application/json",
                                            "text/plain",
                                            "application/octet-stream",
                                        )
                                    )
                                },
                            )
                        }
                    }
                    SettingsSection.APPEARANCE ->
                        item {
                            AppearanceSection(
                                state,
                                showNavigationBarSetting,
                                alwaysShowNavigationBar,
                                onAlwaysShowNavigationBarChange,
                            )
                        }
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    SettingsDialogs(state)
}

@Composable
private fun SectionIndex(onOpen: (SettingsSection) -> Unit) {
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        SettingsSection.entries.forEach { target ->
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(target.icon) },
                    headlineContent = { Text(stringResource(target.titleRes)) },
                    supportingContent = { Text(stringResource(target.summaryRes)) },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                        )
                    },
                    onClick = { onOpen(target) },
                )
            }
        }
    }
}

@Composable
private fun StartupSection(state: SettingsState) {
    with(state) {
        val context = LocalContext.current
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.PowerSettingsNew) },
                    headlineContent = { Text(stringResource(R.string.start_on_boot)) },
                    switchState = startOnBoot,
                    onSwitchChange = { checked ->
                        if (checked && needsBatteryPrompt(context)) {
                            dialog = SettingsDialog.Battery {
                                ShizukuSettings.setStartOnBoot(context, true)
                                startOnBoot = ShizukuSettings.getStartOnBoot()
                            }
                            startOnBoot = false
                        } else {
                            ShizukuSettings.setStartOnBoot(context, checked)
                            startOnBoot = ShizukuSettings.getStartOnBoot()
                        }
                    },
                )
            }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.MonitorHeart) },
                    headlineContent = { Text(stringResource(R.string.watchdog)) },
                    supportingContent = { Text(stringResource(R.string.settings_watchdog_summary)) },
                    switchState = watchdog,
                    onSwitchChange = { checked ->
                        if (checked && needsBatteryPrompt(context)) {
                            dialog = SettingsDialog.Battery {
                                ShizukuSettings.setWatchdog(context, true)
                                watchdog = true
                            }
                        } else {
                            ShizukuSettings.setWatchdog(context, checked)
                            watchdog = checked
                        }
                    },
                )
            }
            UsbDebuggingRows(state)
            WirelessDebuggingRows(state)
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.RocketLaunch) },
                    headlineContent = { Text(stringResource(R.string.settings_start_method)) },
                    supportingContent = { Text(stringResource(startMethodLabelRes(startMethod))) },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    },
                    onClick = { dialog = SettingsDialog.StartMethod },
                )
            }
            DeveloperOptionsRows(state)
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.NetworkCheck) },
                    headlineContent = { Text(stringResource(R.string.settings_wait_for_wifi)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_wait_for_wifi_summary))
                    },
                    switchState = waitForWifi,
                    onSwitchChange = {
                        ShizukuSettings.setWaitForWifi(it)
                        waitForWifi = it
                    },
                )
            }
        }
    }
}

/**
 * A switch whose whole effect is one write to the settings provider, so it is offered only while that write can be
 * made - see [SettingsState.writeSecureSettings]. On stays on offer, because a device that is already in the state has
 * to be able to leave it.
 */
@Composable
private fun SegmentedColumnScope.UsbDebuggingRows(state: SettingsState) {
    with(state) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Usb) },
                headlineContent = {
                    Text(stringResource(R.string.settings_auto_disable_usb_debugging))
                },
                supportingContent = {
                    Text(
                        stringResource(
                            if (writeSecureSettings) R.string.settings_auto_disable_usb_debugging_summary
                            else R.string.settings_needs_write_secure_settings
                        )
                    )
                },
                switchState = autoDisableUsb,
                switchEnabled = autoDisableUsb || writeSecureSettings,
                onSwitchChange = {
                    ShizukuSettings.getPreferences().edit {
                        putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, it)
                    }
                    autoDisableUsb = it
                },
            )
        }
        if (autoDisableUsb) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                    headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (cutsRunningServer(AdbEnvironment.Event.UsbDebugging(on = false)))
                                    R.string.settings_after_start_cuts_usb
                                else R.string.settings_auto_disable_usb_after_start_summary
                            )
                        )
                    },
                    switchState = autoDisableUsbAfterStart,
                    // On stays operable, so a setting that would cut the server now can still be
                    // turned off.
                    switchEnabled =
                        autoDisableUsbAfterStart || !cutsRunningServer(AdbEnvironment.Event.UsbDebugging(on = false)),
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_USB_DEBUGGING_AFTER_START, it)
                        }
                        autoDisableUsbAfterStart = it
                    },
                )
            }
        }
    }
}

@Composable
private fun SegmentedColumnScope.WirelessDebuggingRows(state: SettingsState) {
    with(state) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Wifi) },
                headlineContent = {
                    Text(stringResource(R.string.settings_auto_disable_wireless_debugging))
                },
                supportingContent = {
                    Text(
                        stringResource(
                            if (writeSecureSettings) {
                                R.string.settings_auto_disable_wireless_debugging_summary
                            } else {
                                R.string.settings_needs_write_secure_settings
                            }
                        )
                    )
                },
                switchState = autoDisableWireless,
                switchEnabled = autoDisableWireless || writeSecureSettings,
                onSwitchChange = {
                    ShizukuSettings.getPreferences().edit {
                        putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, it)
                    }
                    autoDisableWireless = it
                },
            )
        }
        if (autoDisableWireless) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                    headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (cutsRunningServer(AdbEnvironment.Event.WirelessDebugging(on = false))) {
                                    R.string.settings_after_start_cuts_wireless
                                } else {
                                    R.string.settings_auto_disable_wireless_after_start_summary
                                }
                            )
                        )
                    },
                    switchState = autoDisableWirelessAfterStart,
                    // On stays operable, so a setting that would cut the server now can still
                    // be turned off.
                    switchEnabled =
                        autoDisableWirelessAfterStart ||
                            !cutsRunningServer(AdbEnvironment.Event.WirelessDebugging(on = false)),
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING_AFTER_START, it)
                        }
                        autoDisableWirelessAfterStart = it
                    },
                )
            }
        }
    }
}

@Composable
private fun SegmentedColumnScope.DeveloperOptionsRows(state: SettingsState) {
    with(state) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.DeveloperMode) },
                headlineContent = {
                    Text(stringResource(R.string.settings_adb_without_developer_options))
                },
                supportingContent = {
                    Text(
                        stringResource(
                            if (writeSecureSettings) R.string.settings_adb_without_developer_options_summary
                            else R.string.settings_needs_write_secure_settings
                        )
                    )
                },
                switchState = adbWithoutDeveloperOptions,
                switchEnabled = adbWithoutDeveloperOptions || writeSecureSettings,
                onSwitchChange = { checked ->
                    // Hiding Developer options is not something to do to
                    // someone on a stray tap, so it asks first, with what
                    // it costs spelled out. Putting it back is the safe
                    // direction and needs no ceremony.
                    if (checked) {
                        dialog = SettingsDialog.HideDeveloperOptions
                    } else {
                        changeAdbWithoutDeveloperOptions(false)
                    }
                },
            )
        }
        if (adbWithoutDeveloperOptions) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                    headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_adb_without_developer_options_after_start_summary))
                    },
                    switchState = adbWithoutDeveloperOptionsAfterStart,
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_ADB_WITHOUT_DEVELOPER_OPTIONS_AFTER_START, it)
                        }
                        adbWithoutDeveloperOptionsAfterStart = it
                    },
                )
            }
        }
    }
}

@Composable
private fun WirelessSection(state: SettingsState, selinuxPermissive: Boolean) {
    with(state) {
        val context = LocalContext.current
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Link) },
                    headlineContent = { Text(stringResource(R.string.settings_tcp_mode)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_tcp_mode_summary))
                    },
                    switchState = tcpMode,
                    onSwitchChange = { checked ->
                        when {
                            !checked && EnvironmentUtils.getAdbTcpPort() > 0 -> dialog = SettingsDialog.CloseTcp

                            ShizukuStateMachine.isRunning() && tcpModeNeedsRestart(checked) ->
                                dialog =
                                    SettingsDialog.Restart(wifiNote = true) {
                                        ShizukuSettings.setTcpMode(checked)
                                        tcpMode = checked
                                    }

                            else -> {
                                ShizukuSettings.setTcpMode(checked)
                                tcpMode = checked
                            }
                        }
                    },
                )
            }
            if (persistAdbPort || selinuxPermissive)
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.PushPin) },
                        headlineContent = { Text(stringResource(R.string.settings_persist_adb_port)) },
                        supportingContent = {
                            Text(stringResource(R.string.settings_persist_adb_port_summary))
                        },
                        switchState = persistAdbPort,
                        onSwitchChange = { checked ->
                            // The write is the platform's to allow or refuse, so the
                            // switch follows what actually happened rather than
                            // what was asked for.
                            scope.launch {
                                val outcome = AdbPortPersistence.setByUser(checked)
                                persistAdbPort = ShizukuSettings.getPersistAdbPort()
                                val message =
                                    when (outcome) {
                                        // Switched off and done: the switch says so itself,
                                        // and "will stay open" would be the opposite.
                                        AdbPortPersistence.Outcome.APPLIED ->
                                            if (checked) R.string.settings_persist_adb_port_ok else null

                                        AdbPortPersistence.Outcome.REFUSED -> R.string.settings_persist_adb_port_refused

                                        AdbPortPersistence.Outcome.UNKNOWN,
                                        AdbPortPersistence.Outcome.UNAVAILABLE ->
                                            R.string.settings_persist_adb_port_unavailable
                                    }
                                if (message != null) {
                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Numbers) },
                    headlineContent = { Text(stringResource(R.string.tcp_port)) },
                    supportingContent = { Text(tcpPort) },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    },
                    onClick = { dialog = SettingsDialog.TcpPort },
                )
            }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Devices) },
                    headlineContent = { Text(stringResource(R.string.settings_legacy_pairing)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_legacy_pairing_summary))
                    },
                    switchState = legacyPairing,
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_LEGACY_PAIRING, it)
                        }
                        legacyPairing = it
                    },
                )
            }
        }
    }
}

@Composable
private fun ToolsSection(state: SettingsState, onOpenDetail: (Detail) -> Unit, onRunSetup: () -> Unit) {
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Lock) },
                headlineContent = { Text(stringResource(R.string.settings_secure_quick_tiles)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_secure_quick_tiles_summary))
                },
                switchState = state.secureQuickTiles,
                onSwitchChange = {
                    ShizukuSettings.setSecureQuickTiles(it)
                    state.secureQuickTiles = it
                },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Lock) },
                headlineContent = {
                    Text(stringResource(R.string.settings_require_grant_authentication))
                },
                supportingContent = {
                    Text(stringResource(R.string.settings_require_grant_authentication_summary))
                },
                switchState = state.requireGrantAuthentication,
                onSwitchChange = {
                    ShizukuSettings.setRequireGrantAuthentication(it)
                    state.requireGrantAuthentication = it
                },
            )
        }
        // Battery optimisation is on the permissions page: it answers the same
        // question as the rest of that page (may this app do its job?)
        item {
            SegmentedListItem(
                modifier = Modifier.televisionReturnFocus(Detail.PERMISSIONS),
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.VerifiedUser) },
                headlineContent = { Text(stringResource(R.string.settings_permissions)) },
                supportingContent = { Text(stringResource(R.string.settings_permissions_summary)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = { onOpenDetail(Detail.PERMISSIONS) },
            )
        }
        // The setup is not a permission and not a setting, but this is where
        // somebody goes looking for a thing they have already seen once: the same
        // pages, on demand, with the answers already filled in.
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Tune) },
                headlineContent = { Text(stringResource(R.string.settings_run_setup)) },
                supportingContent = { Text(stringResource(R.string.settings_run_setup_summary)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = onRunSetup,
            )
        }
        item {
            SegmentedListItem(
                modifier = Modifier.televisionReturnFocus(Detail.STEALTH),
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.VisibilityOff) },
                headlineContent = { Text(stringResource(R.string.tools_stealth)) },
                supportingContent = { Text(stringResource(R.string.stealth_description)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = { onOpenDetail(Detail.STEALTH) },
            )
        }
        item {
            SegmentedListItem(
                modifier = Modifier.televisionReturnFocus(Detail.TERMINAL),
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Terminal) },
                headlineContent = { Text(stringResource(R.string.tools_terminal)) },
                supportingContent = { Text(stringResource(R.string.tools_terminal_summary)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = { onOpenDetail(Detail.TERMINAL) },
            )
        }
        item {
            SegmentedListItem(
                modifier = Modifier.televisionReturnFocus(Detail.INTENTS),
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Bolt) },
                headlineContent = { Text(stringResource(R.string.intents_title)) },
                supportingContent = { Text(stringResource(R.string.intents_description)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = { onOpenDetail(Detail.INTENTS) },
            )
        }
    }
}

@Composable
private fun BackupSection(onExport: () -> Unit, onRestore: () -> Unit) {
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.SaveAlt) },
                headlineContent = { Text(stringResource(R.string.settings_backup_export)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_backup_export_summary))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = onExport,
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                headlineContent = { Text(stringResource(R.string.settings_backup_restore)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_backup_restore_summary))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = onRestore,
            )
        }
    }
}

@Composable
private fun AppearanceSection(
    state: SettingsState,
    showNavigationBarSetting: Boolean,
    alwaysShowNavigationBar: Boolean,
    onAlwaysShowNavigationBarChange: (Boolean) -> Unit,
) {
    with(state) {
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.DarkMode) },
                    headlineContent = { Text(stringResource(R.string.settings_theme)) },
                    supportingContent = {
                        Text(
                            when (nightMode) {
                                AppCompatDelegate.MODE_NIGHT_NO -> stringResource(R.string.settings_theme_light)
                                AppCompatDelegate.MODE_NIGHT_YES -> stringResource(R.string.settings_theme_dark)
                                else -> stringResource(R.string.settings_theme_system)
                            }
                        )
                    },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    },
                    onClick = { dialog = SettingsDialog.Theme },
                )
            }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                    headlineContent = { Text(stringResource(R.string.settings_use_system_color)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_use_system_color_summary))
                    },
                    switchState = useSystemColor,
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, it)
                        }
                        useSystemColor = it
                        ThemeState.refresh()
                    },
                )
            }
            if (!useSystemColor) {
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                        headlineContent = { Text(stringResource(R.string.settings_accent_color)) },
                        supportingContent = {
                            Text(stringResource(R.string.settings_accent_color_summary))
                        },
                        trailingContent = {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        },
                        onClick = { dialog = SettingsDialog.Accent },
                    )
                }
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                        headlineContent = {
                            Text(stringResource(R.string.settings_palette_style))
                        },
                        supportingContent = {
                            Text(stringResource(paletteLabelRes(paletteStyle)))
                        },
                        trailingContent = {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        },
                        onClick = { dialog = SettingsDialog.Palette },
                    )
                }
            }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Contrast) },
                    headlineContent = { Text(stringResource(R.string.settings_black_night_theme)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_black_night_theme_summary))
                    },
                    switchState = blackNight,
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit {
                            putBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, it)
                        }
                        blackNight = it
                        ThemeState.refresh()
                    },
                )
            }
            if (blackNight) {
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.DarkMode) },
                        headlineContent = {
                            Text(stringResource(R.string.settings_amoled_background_only))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_amoled_background_only_summary))
                        },
                        switchState = blackNightBackgroundOnly,
                        onSwitchChange = {
                            ShizukuSettings.getPreferences().edit {
                                putBoolean(ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY, it)
                            }
                            blackNightBackgroundOnly = it
                            ThemeState.refresh()
                        },
                    )
                }
            }
            item {
                SegmentedListItem(
                    centerSlots = true,
                    leadingContent = { SettingsIcon(Icons.Outlined.Tune) },
                    headlineContent = { Text(stringResource(R.string.settings_high_contrast)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_high_contrast_summary))
                    },
                    switchState = highContrast,
                    onSwitchChange = {
                        ShizukuSettings.getPreferences().edit { putBoolean(ShizukuSettings.Keys.KEY_HIGH_CONTRAST, it) }
                        highContrast = it
                        ThemeState.refresh()
                    },
                )
            }
            if (showNavigationBarSetting) {
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.Visibility) },
                        headlineContent = {
                            Text(stringResource(R.string.settings_always_show_navigation_bar))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_always_show_navigation_bar_summary))
                        },
                        switchState = alwaysShowNavigationBar,
                        onSwitchChange = onAlwaysShowNavigationBarChange,
                    )
                }
            }
            // The button is already left off a watch, so the switch would do
            // nothing there.
            if (!LocalWatch.current) {
                item {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = { SettingsIcon(Icons.Outlined.KeyboardArrowUp) },
                        headlineContent = {
                            Text(stringResource(R.string.settings_show_scroll_to_top))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_show_scroll_to_top_summary))
                        },
                        switchState = showScrollToTop,
                        onSwitchChange = {
                            ShizukuSettings.setShowScrollToTop(it)
                            showScrollToTop = it
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutSection(state: SettingsState) {
    val context = LocalContext.current
    val resources = LocalResources.current
    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Info) },
                headlineContent = { Text(stringResource(R.string.app_name)) },
                supportingContent = { Text(BuildConfig.VERSION_NAME) },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Code) },
                headlineContent = { Text(stringResource(R.string.package_label)) },
                supportingContent = { Text(context.packageName) },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.SystemUpdate) },
                headlineContent = { Text(stringResource(R.string.check_for_updates)) },
                supportingContent = {
                    Text(
                        when (state.updateMode) {
                            ShizukuSettings.UpdateMode.OFF -> stringResource(R.string.off)
                            ShizukuSettings.UpdateMode.BETA -> stringResource(R.string.settings_update_beta)
                            else -> stringResource(R.string.settings_update_stable)
                        }
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = { state.dialog = SettingsDialog.Update },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.MenuBook) },
                headlineContent = { Text(stringResource(R.string.settings_help)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = {
                    CustomTabsHelper.launchUrlOrCopy(context, resources.getString(R.string.help_url))
                },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.BugReport) },
                headlineContent = { Text(stringResource(R.string.settings_report_bug)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = {
                    context.startActivity(Intent(context, BugReportDialogActivity::class.java))
                },
            )
        }
        item {
            SegmentedListItem(
                centerSlots = true,
                leadingContent = { SettingsIcon(Icons.Outlined.Code) },
                headlineContent = {
                    Text(stringResource(R.string.settings_source_code))
                },
                supportingContent = {
                    Text(stringResource(R.string.settings_source_code_note))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                onClick = {
                    CustomTabsHelper.launchUrlOrCopy(
                        context,
                        resources.getString(R.string.repo_url),
                    )
                },
            )
        }
    }
}

@Composable
private fun SettingsDialogs(state: SettingsState) {
    when (val open = state.dialog) {
        null -> Unit
        is SettingsDialog.Restart -> RestartDialog(state, open)
        SettingsDialog.CloseTcp -> CloseTcpDialog(state)
        SettingsDialog.HideDeveloperOptions -> HideDeveloperOptionsDialog(state)
        is SettingsDialog.Battery -> BatteryDialog(state, open)
        is SettingsDialog.Restore -> RestoreDialog(state, open)
        SettingsDialog.Theme -> ThemeDialog(state)
        SettingsDialog.Accent -> AccentDialog(state)
        SettingsDialog.CustomAccent -> CustomAccentDialog(state)
        SettingsDialog.Palette -> PaletteDialog(state)
        SettingsDialog.TcpPort -> TcpPortDialog(state)
        SettingsDialog.StartMethod -> StartMethodDialog(state)
        SettingsDialog.Update -> UpdateDialog(state)
    }
}

@Composable
private fun RestartDialog(state: SettingsState, open: SettingsDialog.Restart) {
    with(state) {
        val context = LocalContext.current
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.settings_restart_dialog_title)) },
            text = {
                // Two paragraphs, the second in bold. The string carries <br><br><b> for the
                // View UI's sake, and Compose does not parse markup: it drew the tags and the
                // sentence arrived glued to the one above it. The emphasis is the point of the
                // second string, so it is put on by hand instead of being stripped, and the
                // break between them is this column's.
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.settings_restart_dialog_message))
                    if (open.wifiNote) {
                        Text(
                            stringResource(R.string.settings_restart_dialog_message_wifi_required).stripHtmlTags(),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(
                    onClick = {
                        open.action()
                        dialog = null
                        ShizukuReceiverStarter.start(
                            context,
                            forceStart = true,
                            userInitiated = true,
                            reason = "settings",
                        )
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun CloseTcpDialog(state: SettingsState) {
    with(state) {
        val context = LocalContext.current
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(android.R.string.dialog_alert_title)) },
            text = { Text(stringResource(R.string.settings_tcp_mode_dialog_close_port)) },
            confirmButton = {
                PillButton(
                    onClick = {
                        dialog = null
                        scope.launch {
                            val port = EnvironmentUtils.getAdbTcpPort()
                            val outcome = if (port > 0) AdbStarter.stopTcp(port) else null
                            ShizukuSettings.setTcpMode(false)
                            tcpMode = false

                            // Said rather than assumed: the port is not always closed, and a switch
                            // that goes off while the port stays open has to say so.
                            if (outcome != null && outcome != AdbStarter.CloseOutcome.CLOSED) {
                                Toast.makeText(context, closePortMessage(context, outcome), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun HideDeveloperOptionsDialog(state: SettingsState) {
    with(state) {
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = {
                Text(stringResource(R.string.settings_adb_without_developer_options_confirm_title))
            },
            text = {
                Text(stringResource(R.string.settings_adb_without_developer_options_confirm_message))
            },
            confirmButton = {
                PillButton(
                    onClick = {
                        dialog = null
                        changeAdbWithoutDeveloperOptions(true)
                    }
                ) {
                    Text(stringResource(R.string.turn_off))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun BatteryDialog(state: SettingsState, open: SettingsDialog.Battery) {
    with(state) {
        val context = LocalContext.current
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.battery_optimization)) },
            text = { Text(stringResource(R.string.snackbar_battery_optimization_settings)) },
            confirmButton = {
                PillButton(
                    onClick = {
                        SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context)
                        open.action()
                        dialog = null
                    }
                ) {
                    Text(stringResource(R.string.snackbar_action_fix))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun RestoreDialog(state: SettingsState, open: SettingsDialog.Restore) {
    with(state) {
        val context = LocalContext.current
        val resources = LocalResources.current
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.settings_backup_restore_title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.settings_backup_restore_message,
                        open.backup.count,
                        open.backup.count,
                    )
                )
            },
            confirmButton = {
                PillButton(
                    onClick = {
                        dialog = null
                        val oldNightMode = ShizukuSettings.getNightMode()
                        scope.launch {
                            val count =
                                withContext(Dispatchers.IO) {
                                    SettingsBackup.apply(context, open.backup)
                                }
                            if (count == null) {
                                Toast.makeText(
                                        context,
                                        R.string.settings_backup_restore_failed,
                                        Toast.LENGTH_LONG,
                                    )
                                    .show()
                                return@launch
                            }

                            Toast.makeText(
                                    context,
                                    resources.getQuantityString(R.plurals.settings_backup_restored, count, count),
                                    Toast.LENGTH_LONG,
                                )
                                .show()

                            val newNightMode = ShizukuSettings.getNightMode()
                            AppCompatDelegate.setDefaultNightMode(newNightMode)
                            ThemeState.refresh()
                            // A night mode change recreates the activity itself; anything else restored needs it done
                            // here.
                            if (oldNightMode == newNightMode) context.findActivity()?.recreate()
                        }
                    }
                ) {
                    Text(stringResource(R.string.restore))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ThemeDialog(state: SettingsState) {
    with(state) {
        ChoiceDialog(
            title = stringResource(R.string.settings_theme),
            options =
                listOf(
                    AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM.toString() to
                        stringResource(R.string.settings_theme_system),
                    AppCompatDelegate.MODE_NIGHT_NO.toString() to stringResource(R.string.settings_theme_light),
                    AppCompatDelegate.MODE_NIGHT_YES.toString() to stringResource(R.string.settings_theme_dark),
                ),
            selected = nightMode.toString(),
            onDismiss = { dialog = null },
            onSelect = {
                val value = it.toIntOrNull() ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                ShizukuSettings.getPreferences().edit { putInt(ShizukuSettings.Keys.KEY_NIGHT_MODE, value) }
                AppCompatDelegate.setDefaultNightMode(value)
                nightMode = value
                ThemeState.refresh()
                dialog = null
            },
        )
    }
}

@Composable
private fun AccentDialog(state: SettingsState) {
    with(state) {
        ChoiceDialog(
            title = stringResource(R.string.settings_accent_color),
            options =
                AccentChoices.map { (hex, label) -> hex to stringResource(label) } +
                    (CUSTOM_ACCENT to stringResource(R.string.settings_accent_custom)),
            selected = if (AccentChoices.any { it.first == accentColor }) accentColor else CUSTOM_ACCENT,
            onDismiss = { dialog = null },
            onSelect = { value ->
                if (value == CUSTOM_ACCENT) {
                    dialog = SettingsDialog.CustomAccent
                } else {
                    applyAccentColor(value)
                    dialog = null
                }
            },
        )
    }
}

@Composable
private fun PaletteDialog(state: SettingsState) {
    with(state) {
        ChoiceDialog(
            title = stringResource(R.string.settings_palette_style),
            options = PaletteStyles.map { it.name to stringResource(paletteLabelRes(it)) },
            selected = paletteStyle.name,
            onDismiss = { dialog = null },
            onSelect = { name ->
                runCatching { PaletteStyle.valueOf(name) }.getOrNull()?.let { applyPaletteStyle(it) }
                dialog = null
            },
        )
    }
}

@Composable
private fun CustomAccentDialog(state: SettingsState) {
    with(state) {
        var customAccentDraft by remember { mutableStateOf(accentColor) }
        val normalized = normalizedAccentHex(customAccentDraft)
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.settings_accent_custom_title)) },
            text = {
                OutlinedTextField(
                    value = customAccentDraft,
                    onValueChange = { input ->
                        val digits = input.filter { it.isHexDigit() }.take(ACCENT_DIGITS)
                        customAccentDraft = if (digits.isEmpty()) "" else "#$digits"
                    },
                    singleLine = true,
                    isError = customAccentDraft.isNotEmpty() && normalized == null,
                    supportingText = {
                        Text(
                            stringResource(
                                if (customAccentDraft.isNotEmpty() && normalized == null) {
                                    R.string.settings_accent_custom_invalid
                                } else {
                                    R.string.settings_accent_custom_hint
                                }
                            )
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
            },
            confirmButton = {
                PillButton(
                    enabled = normalized != null,
                    onClick = {
                        normalized?.let { applyAccentColor(it) }
                        dialog = null
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun TcpPortDialog(state: SettingsState) {
    with(state) {
        var draft by remember { mutableStateOf(tcpPort) }
        AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.tcp_port)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { s -> draft = s.filter { it.isDigit() }.take(PORT_DIGITS) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                PillButton(
                    onClick = {
                        val value = draft.toIntOrNull()?.takeIf { it in 1..65535 }
                        dialog = null
                        if (value != null) {
                            if (ShizukuStateMachine.isRunning() && tcpPortNeedsRestart(value)) {
                                dialog =
                                    SettingsDialog.Restart(wifiNote = false) {
                                        ShizukuSettings.setTcpPort(value)
                                        tcpPort = value.toString()
                                    }
                            } else {
                                ShizukuSettings.setTcpPort(value)
                                tcpPort = value.toString()
                            }
                        }
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun StartMethodDialog(state: SettingsState) {
    with(state) {
        val noNetworkValue = ShizukuSettings.StartMethod.LOOPBACK.toString()
        // It works by writing the settings provider, which needs WRITE_SECURE_SETTINGS: a running
        // Shizuku grants it itself. The method stays selectable once chosen, so it can be left.
        val noNetworkUnavailable = !writeSecureSettings && !overLoopback
        ChoiceDialog(
            title = stringResource(R.string.settings_start_method),
            options =
                buildList {
                    add(
                        ShizukuSettings.StartMethod.WIRELESS.toString() to
                            stringResource(R.string.start_method_wireless)
                    )
                    add(noNetworkValue to stringResource(R.string.start_method_loopback))
                    add(ShizukuSettings.StartMethod.USB.toString() to stringResource(R.string.start_method_usb))
                },
            selected = startMethod.toString(),
            unavailable = setOfNotNull(noNetworkValue.takeIf { noNetworkUnavailable }),
            supporting =
                buildMap {
                    put(
                        noNetworkValue,
                        stringResource(
                            if (noNetworkUnavailable) R.string.settings_needs_write_secure_settings
                            else R.string.start_method_loopback_detail
                        ),
                    )
                },
            onDismiss = { dialog = null },
            onSelect = {
                val value = it.toIntOrNull() ?: ShizukuSettings.StartMethod.USB
                ShizukuSettings.setStartMethod(value)
                startMethod = value
                dialog = null
            },
        )
    }
}

@Composable
private fun UpdateDialog(state: SettingsState) {
    with(state) {
        val context = LocalContext.current
        ChoiceDialog(
            title = stringResource(R.string.check_for_updates),
            options =
                listOf(
                    ShizukuSettings.UpdateMode.OFF.toString() to stringResource(R.string.off),
                    ShizukuSettings.UpdateMode.STABLE.toString() to stringResource(R.string.settings_update_stable),
                    ShizukuSettings.UpdateMode.BETA.toString() to stringResource(R.string.settings_update_beta),
                ),
            selected = updateMode.toString(),
            onDismiss = { dialog = null },
            onSelect = {
                val value = it.toIntOrNull() ?: ShizukuSettings.UpdateMode.STABLE
                ShizukuSettings.getPreferences().edit { putInt(ShizukuSettings.Keys.KEY_UPDATE_MODE, value) }
                updateMode = value
                UpdateCheckWorker.schedule(context)
                dialog = null
            },
            // Picking a mode only says when to look; this is the "look now".
            confirm =
                DialogAction(stringResource(R.string.check_for_updates_now)) {
                    dialog = null
                    scope.launch { runCatching { UpdateHelper.checkAndInstallUpdates() } }
                },
        )
    }
}

/** Whether turning TCP mode to [enabled] changes what the running server listens on. */
private fun tcpModeNeedsRestart(enabled: Boolean): Boolean = (EnvironmentUtils.getAdbTcpPort() > 0) != enabled

/** Whether [port] differs from the port the running server listens on. */
private fun tcpPortNeedsRestart(port: Int): Boolean {
    val currentPort = EnvironmentUtils.getAdbTcpPort()
    return currentPort > 0 && currentPort != port
}

/**
 * What to say about a port that was asked to close and did not.
 *
 * Every answer names something the person can act on rather than the mechanism: the mode that is in the way, or the
 * toggle the platform wants on first.
 */
private fun closePortMessage(context: Context, outcome: AdbStarter.CloseOutcome): String =
    when (outcome) {
        AdbStarter.CloseOutcome.WIRELESS_IN_USE -> context.getString(R.string.settings_tcp_mode_close_wireless)

        AdbStarter.CloseOutcome.USB_DEBUGGING_OFF -> context.getString(R.string.settings_tcp_mode_close_usb_off)

        AdbStarter.CloseOutcome.KEY_STORE -> context.getString(R.string.adb_error_key_store)

        AdbStarter.CloseOutcome.NOT_LISTENING -> context.getString(R.string.settings_tcp_mode_close_nothing)

        else -> context.getString(R.string.adb_error_stop_tcp)
    }

/** Section title above a settings card, so the list reads as deliberate groups. */
@Composable
private fun SettingsSectionHeader(@StringRes titleRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 16.dp),
    )
}

/**
 * The icon every settings row leads with.
 *
 * The word already says what the row is, so the icon is not there to be read: it is an outline to run an eye down,
 * which is what makes a long list of switches scannable. Tinted as secondary content for the same reason, so the titles
 * stay the first thing seen.
 */
@Composable
private fun SettingsIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp),
    )
}

private fun needsBatteryPrompt(context: Context): Boolean =
    !EnvironmentUtils.isTelevision() && !SettingsHelper.isIgnoringBatteryOptimizations(context)

/** A button a dialog offers besides cancel. */
private class DialogAction(val label: String, val onClick: () -> Unit)

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    confirm: DialogAction? = null,
    unavailable: Set<String> = emptySet(),
    supporting: Map<String, String> = emptyMap(),
) {
    if (LocalWatch.current) {
        // A full-height panel, because a watch dialog window otherwise measures itself to
        // its content: a short height left the language list showing one row. The title is
        // centred, so it stays inside the circle where the screen is narrowest.
        val watchHeight = watchWindowHeight()
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(watchHeight),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 16.dp)
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        options.forEach { (value, label) ->
                            ChoiceRow(
                                selected = value == selected,
                                label = label,
                                supporting = supporting[value],
                                enabled = value !in unavailable,
                                onClick = { onSelect(value) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        confirm?.let { ConfirmButton(it) }
                        PillButtonQuiet(onClick = onDismiss) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                }
            }
        }
        return
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            // The row is the radio and the tint, defined once for the whole app: a tick glued
            // to the front of a label was doing a radio button's job badly here - it shifted the
            // text along, said nothing to a screen reader, and left the choice looking like a row
            // of buttons.
            // The list is as long as the setting is: three themes do not need this, but the
            // language dialog has one entry per translation, and a plain Column silently cuts
            // the rest off with no way to reach them.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                options.forEach { (value, label) ->
                    ChoiceRow(
                        selected = value == selected,
                        label = label,
                        supporting = supporting[value],
                        enabled = value !in unavailable,
                        onClick = { onSelect(value) },
                    )
                }
            }
        },
        confirmButton = { confirm?.let { ConfirmButton(it) } },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun ConfirmButton(action: DialogAction) {
    PillButton(onClick = action.onClick) { Text(action.label) }
}
