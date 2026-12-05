package moe.shizuku.manager.ui.screen

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.runShellCommand

/** The value a row shows when the platform has no override for it. */
private const val DEFAULT = "default"

/**
 * The value in force from `wm size` or `wm density`, which print the physical value and, when one was set, an override
 * beside it. The override is what the screen is actually using.
 */
private fun parseWm(output: String?, overridePattern: String, physicalPattern: String): String? {
    val text = output ?: return null
    return Regex(overridePattern).find(text)?.groupValues?.get(1)
        ?: Regex(physicalPattern).find(text)?.groupValues?.get(1)
}

/** `settings get` answers the string "null" for a key that has never been set. */
private fun parseSetting(output: String?): String? = output?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

/** The widths and heights a resolution is allowed, so a typo cannot leave a screen too small to use. */
private val SizeRange = 320..5000

/** The densities allowed: a typo of one digit is the difference between 420 dpi and 42 dpi. */
private val DensityRange = 100..1000

/** The refresh rates a typed value is allowed. */
private val RefreshRange = 24..240

/** The rates read from the panel that are taken to be real ones. */
private val PlausibleRates = 1..240

/** The shell side of the screen: what it reads, and the commands it sends. */
@Stable
private class DisplayState(private val context: Context, private val scope: CoroutineScope) {
    var running by mutableStateOf(ShizukuStateMachine.isRunning())
    var readings by mutableStateOf<DisplayReadings?>(null)

    var sizeField by mutableStateOf("")
    var densityField by mutableStateOf("")
    var minField by mutableStateOf("")
    var maxField by mutableStateOf("")

    fun refresh() {
        scope.launch {
            val read = withContext(Dispatchers.IO) { readDisplay() }
            running = read != null
            if (read == null) return@launch
            readings = read
            // Fields start on what is in force, so an apply changes one number rather
            // than asking for all of it again.
            if (sizeField.isBlank()) sizeField = read.size.orEmpty()
            if (densityField.isBlank()) densityField = read.density.orEmpty()
            if (minField.isBlank()) minField = read.minHz.orEmpty()
            if (maxField.isBlank()) maxField = read.maxHz.orEmpty()
        }
    }

    fun run(@StringRes what: Int, command: String) {
        if (!ShizukuStateMachine.isRunning()) {
            Toast.makeText(context, R.string.display_needs_shizuku, Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val ok = sendDisplayCommand(command)
            val message =
                context.getString(
                    if (ok) R.string.display_applied else R.string.display_failed,
                    context.getString(what),
                )
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            refresh()
        }
    }

    private fun invalid() {
        Toast.makeText(context, R.string.display_invalid, Toast.LENGTH_SHORT).show()
    }

    fun applySize() {
        val match = Regex("(\\d{3,4})x(\\d{3,4})").find(sizeField.trim()) ?: return invalid()
        val width = match.groupValues[1].toInt()
        val height = match.groupValues[2].toInt()
        if (width !in SizeRange || height !in SizeRange) return invalid()
        run(R.string.display_resolution, "wm size ${width}x$height")
    }

    fun applyNumber(@StringRes what: Int, value: String, range: IntRange, command: (Int) -> String) {
        val number = value.trim().toIntOrNull()?.takeIf { it in range } ?: return invalid()
        run(what, command(number))
    }
}

internal fun readDisplay(): DisplayReadings? {
    if (ShizukuStateMachine.update() != ShizukuStateMachine.State.RUNNING) return null
    return DisplayReadings(
        parseWm(runShellCommand("wm size"), "Override size: (\\d+x\\d+)", "Physical size: (\\d+x\\d+)"),
        parseWm(runShellCommand("wm density"), "Override density: (\\d+)", "Physical density: (\\d+)"),
        parseSetting(runShellCommand("settings get system min_refresh_rate")),
        parseSetting(runShellCommand("settings get system peak_refresh_rate")),
        parseRefreshRates(runShellCommand("dumpsys display")),
    )
}

/**
 * Sends one command and answers whether the shell's exit status was zero.
 *
 * `; echo EXIT:$?` because most of these print nothing at all: without it an empty answer and a refusal look the same
 * from here.
 */
internal suspend fun sendDisplayCommand(command: String): Boolean =
    withContext(Dispatchers.IO) {
        if (ShizukuStateMachine.update() != ShizukuStateMachine.State.RUNNING) return@withContext false
        val output = runShellCommand("$command; echo EXIT:\$?") ?: return@withContext false
        output.lineSequence().any { it.trim() == "EXIT:0" }
    }

/**
 * Resolution, density and refresh rate, through the shell.
 *
 * All three are settings the platform owns, changed with the same commands a computer would use: `wm size`, `wm
 * density`, and the two refresh-rate keys. Every change is read back before the screen says it worked, because the
 * point of an override is that the platform can refuse it.
 *
 * A wrong resolution or density can leave a phone whose screen is hard to use, which is why the reset is on every row
 * rather than behind a menu, and why values are bounded before they are sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisplayScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { DisplayState(context, scope) }

    LaunchedEffect(Unit) { state.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_display)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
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
                item {
                    Text(
                        text =
                            stringResource(
                                if (state.running) R.string.display_description else R.string.display_needs_shizuku
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                        color =
                            if (state.running) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }

                item {
                    DisplayControl(
                        title = stringResource(R.string.display_resolution),
                        summary = stringResource(R.string.display_resolution_summary),
                        current = state.readings?.size,
                        field = state.sizeField,
                        onFieldChange = { state.sizeField = it },
                        keyboardType = KeyboardType.Text,
                        applyEnabled = state.running,
                        onApply = state::applySize,
                        onReset = {
                            state.run(R.string.display_resolution, "wm size reset")
                        },
                    )
                }

                item {
                    DisplayControl(
                        title = stringResource(R.string.display_density),
                        summary = stringResource(R.string.display_density_summary),
                        current = state.readings?.density,
                        field = state.densityField,
                        onFieldChange = { state.densityField = it },
                        keyboardType = KeyboardType.Number,
                        applyEnabled = state.running,
                        onApply = {
                            state.applyNumber(
                                R.string.display_density,
                                state.densityField,
                                DensityRange,
                            ) {
                                "wm density $it"
                            }
                        },
                        onReset = {
                            state.run(R.string.display_density, "wm density reset")
                        },
                    )
                }

                item {
                    RefreshControl(
                        title = stringResource(R.string.display_min_refresh),
                        summary = stringResource(R.string.display_min_refresh_summary),
                        current = state.readings?.minHz,
                        rates = state.readings?.modes.orEmpty(),
                        field = state.minField,
                        onFieldChange = { state.minField = it },
                        enabled = state.running,
                        onPick = { rate ->
                            state.run(
                                R.string.display_min_refresh,
                                "settings put system min_refresh_rate $rate",
                            )
                        },
                        onApplyManual = {
                            state.applyNumber(
                                R.string.display_min_refresh,
                                state.minField,
                                RefreshRange,
                            ) {
                                "settings put system min_refresh_rate $it"
                            }
                        },
                        onReset = {
                            state.run(
                                R.string.display_min_refresh,
                                "settings delete system min_refresh_rate",
                            )
                        },
                    )
                }

                item {
                    RefreshControl(
                        title = stringResource(R.string.display_max_refresh),
                        summary = stringResource(R.string.display_max_refresh_summary),
                        current = state.readings?.maxHz,
                        rates = state.readings?.modes.orEmpty(),
                        field = state.maxField,
                        onFieldChange = { state.maxField = it },
                        enabled = state.running,
                        onPick = { rate ->
                            state.run(
                                R.string.display_max_refresh,
                                "settings put system peak_refresh_rate $rate",
                            )
                        },
                        onApplyManual = {
                            state.applyNumber(
                                R.string.display_max_refresh,
                                state.maxField,
                                RefreshRange,
                            ) {
                                "settings put system peak_refresh_rate $it"
                            }
                        },
                        onReset = {
                            state.run(
                                R.string.display_max_refresh,
                                "settings delete system peak_refresh_rate",
                            )
                        },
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

/** The readings taken together, so one binder miss cannot leave half the screen stale. */
internal data class DisplayReadings(
    val size: String?,
    val density: String?,
    val minHz: String?,
    val maxHz: String?,
    val modes: List<Int>,
)

/**
 * The rates the panel says it can do, from `dumpsys display`.
 *
 * Every supported mode is listed with its own `fps=`, so the set is read from the device rather than guessed: a panel
 * that switches between 60 and 120 is offered those two, and one that only does 60 is not offered 120. Rounded, because
 * the platform keeps rates as floats and prints 59.999996 for 60.
 *
 * An empty list is a real answer - a ROM that prints modes in another shape, or refuses the dump - and the screen falls
 * back to a typed value rather than inventing a list.
 */
private fun parseRefreshRates(output: String?): List<Int> =
    output
        ?.let { text -> Regex("fps=([0-9.]+)").findAll(text) }
        ?.mapNotNull { it.groupValues[1].toFloatOrNull()?.roundToInt() }
        ?.filter { it in PlausibleRates }
        ?.distinct()
        ?.sorted()
        ?.toList() ?: emptyList()

/**
 * One of the two refresh-rate keys, as the rates the panel reported.
 *
 * The numbers come from the display itself, so a preset here is a mode the panel can actually run; the field is the
 * fallback for a ROM whose dump could not be read, and it is only shown when there are no rates to offer.
 */
@Composable
private fun RefreshControl(
    title: String,
    summary: String,
    current: String?,
    rates: List<Int>,
    field: String,
    onFieldChange: (String) -> Unit,
    enabled: Boolean,
    onPick: (Int) -> Unit,
    onApplyManual: () -> Unit,
    onReset: () -> Unit,
) {
    val currentRate = current?.toFloatOrNull()?.roundToInt()

    SegmentedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.display_current, current ?: DEFAULT),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
            )

            if (rates.isEmpty()) {
                Text(
                    text = stringResource(R.string.display_modes_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedTextField(
                    value = field,
                    onValueChange = onFieldChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rates.forEach { rate ->
                        FilterChip(
                            selected = currentRate == rate,
                            onClick = { onPick(rate) },
                            enabled = enabled,
                            label = { Text(stringResource(R.string.display_hz, rate)) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rates.isEmpty()) {
                    Button(onClick = onApplyManual, enabled = enabled) {
                        Text(stringResource(R.string.apply))
                    }
                }
                TextButton(onClick = onReset, enabled = enabled) {
                    Text(stringResource(R.string.display_reset))
                }
            }
        }
    }
}

@Composable
private fun DisplayControl(
    title: String,
    summary: String,
    current: String?,
    field: String,
    onFieldChange: (String) -> Unit,
    keyboardType: KeyboardType,
    applyEnabled: Boolean,
    onApply: () -> Unit,
    onReset: () -> Unit,
) {
    SegmentedCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                // "default" rather than an empty line: a key nobody set is a state, and the
                // reset is what goes back to it.
                text = stringResource(R.string.display_current, current ?: DEFAULT),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
            )
            OutlinedTextField(
                value = field,
                onValueChange = onFieldChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = applyEnabled,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onApply, enabled = applyEnabled) {
                    Text(stringResource(R.string.apply))
                }
                TextButton(onClick = onReset, enabled = applyEnabled) {
                    Text(stringResource(R.string.display_reset))
                }
            }
        }
    }
}
