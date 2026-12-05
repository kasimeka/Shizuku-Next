package moe.shizuku.manager.ui.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.BatteryText
import moe.shizuku.manager.manage.DeviceInfo
import moe.shizuku.manager.manage.DeviceInfoText
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem

/** What a missing figure reads as. */
private const val MISSING = "—"

private const val UAH_PER_MAH = 1000

/** How many thermal zones and busy processes are listed: the top of each list is the part worth reading. */
private const val MAX_ROWS = 8

/**
 * One screen for what the device is and what it is doing.
 *
 * The battery figures are the reason it exists: they are spread across the battery service, the statistics dump and the
 * fuel gauge, and the apps that show them either ask for permissions an app cannot have or read a sysfs node this
 * device denies even to the shell. This app has the shell, so it can read the one dump that has everything, and it
 * already knows the things a battery app cannot: how Shizuku is running and whether the hiding lists are holding
 * anything.
 *
 * Its own state is a section rather than a separate screen, because the questions come together: a battery that is
 * draining faster than it should is often a server restarting in a loop, and the Shizuku section says so without
 * leaving the page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceInfoScreen(bottomPadding: Dp, onBack: () -> Unit) {
    var snapshot by remember { mutableStateOf<DeviceInfo.Snapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var version by remember { mutableIntStateOf(0) }

    LaunchedEffect(version) {
        loading = true
        // One pass: the dumps this screen reads are fetched once and parsed by everything that
        // wants them, rather than once per section.
        snapshot = withContext(Dispatchers.IO) { DeviceInfo.snapshot() }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_device_info)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
            },
            actions = {
                IconButton(onClick = { version++ }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.device_refresh))
                }
            },
        )

        val all = snapshot
        if (loading || all == null) {
            CenteredMessage { LoadingIndicator() }
        } else {
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                val listState = rememberLazyListState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    batterySection(all.battery)
                    samsungSection(all.samsung)
                    usageSection(all.usage)
                    drainSection(all.drain)
                    capacitySection(all.capacity)
                    historySection(all.history)
                    systemSection(all.system)
                    thermalSection(all.thermal)
                    cpuSection(all.cpu)
                    shizukuSection(all.shizuku)
                }

                ScrollToTopButton(
                    listState = listState,
                    bottomPadding = bottomPadding,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
    }
}

/** A titled card of label-value rows, with an optional note under it. */
private fun LazyListScope.factsSection(
    @StringRes title: Int,
    @StringRes note: Int? = null,
    facts: @Composable () -> List<Pair<String, String>>,
) {
    item { SectionTitle(stringResource(title)) }
    item { FactsCard(facts()) }
    note?.let { item { Note(stringResource(it)) } }
}

@Composable
private fun FactsCard(facts: List<Pair<String, String>>) {
    SegmentedCard { SegmentedColumn { facts.forEach { (label, value) -> item { Fact(label, value) } } } }
}

private fun LazyListScope.batterySection(now: DeviceInfo.Battery) {
    item { SectionTitle(stringResource(R.string.battery)) }
    item { BatteryHeadline(now) }
    item {
        FactsCard(
            listOfNotNull(
                stringResource(R.string.device_status) to
                    BatteryText.statusText(now.status) + " · " + BatteryText.plugText(now.plugged),
                stringResource(R.string.temperature) to DeviceInfoText.celsius(now.temperatureC),
                stringResource(R.string.device_voltage) to BatteryText.volts(now.voltageMv),
                stringResource(R.string.current) to BatteryText.amps(now.currentUa),
                stringResource(R.string.device_current_average) to BatteryText.amps(now.currentAverageUa),
                stringResource(R.string.device_charge_counter) to
                    (now.chargeCounterUah?.let { "${it / UAH_PER_MAH} mAh" } ?: MISSING),
                stringResource(R.string.device_technology) to (now.technology ?: MISSING),
                stringResource(R.string.health) to BatteryText.healthText(now.health),
                // Only while there is a number to show. On this device both fields sit
                // at zero until a charge session has been measured, and a row reading
                // "0 mV" is an empty field pretending to be a reading.
                now.maxChargingCurrentMa
                    ?.takeIf { it > 0 }
                    ?.let { stringResource(R.string.device_max_charging_current) to "$it mA" },
                now.maxChargingVoltageMv
                    ?.takeIf { it > 0 }
                    ?.let { stringResource(R.string.device_max_charging_voltage) to "$it mV" },
            )
        )
    }
}

/**
 * Samsung's own figures, which are the only route to a health percentage and a cycle count on this hardware. Shown only
 * when the device keeps them.
 */
private fun LazyListScope.samsungSection(health: DeviceInfo.Samsung) {
    if (!health.present) return
    factsSection(R.string.health, R.string.device_health_source) {
        listOf(
            stringResource(R.string.device_bsoh) to (health.bsohPercent?.let { "$it%" } ?: MISSING),
            stringResource(R.string.device_cycles) to
                (health.cycles?.let { String.format(Locale.US, "%.0f", it) } ?: MISSING),
            stringResource(R.string.device_asoc) to (health.asocPercent?.let { "$it%" } ?: MISSING),
            stringResource(R.string.device_first_use) to (health.firstUse ?: MISSING),
            stringResource(R.string.device_max_temp) to DeviceInfoText.celsius(health.maxTemperatureC),
            stringResource(R.string.device_max_current) to (health.maxCurrentMa?.let { "$it mA" } ?: MISSING),
        )
    }
}

private fun LazyListScope.usageSection(spent: DeviceInfo.Usage) {
    if (!spent.present) return
    factsSection(R.string.device_usage, R.string.device_usage_note) {
        listOf(
            stringResource(R.string.device_screen_on) to (spent.screenOn ?: MISSING),
            stringResource(R.string.device_time_on_battery) to (spent.onBattery ?: MISSING),
            stringResource(R.string.device_screen_off) to (spent.screenOff ?: MISSING),
            stringResource(R.string.device_doze) to (spent.doze ?: MISSING),
        )
    }
}

private fun LazyListScope.drainSection(drain: List<Pair<String, Double>>) {
    if (drain.isEmpty()) return
    factsSection(R.string.device_drain, R.string.device_drain_note) {
        drain.map { (name, mah) -> BatteryText.drainLabel(name) to String.format(Locale.US, "%.1f mAh", mah) }
    }
}

private fun LazyListScope.capacitySection(held: DeviceInfo.Capacity) {
    if (held.estimated == null && held.last == null) return
    factsSection(R.string.device_capacity, R.string.device_capacity_note) {
        listOf(
            stringResource(R.string.device_capacity_estimated) to (held.estimated?.let { "$it mAh" } ?: MISSING),
            stringResource(R.string.device_capacity_learned) to (held.last?.let { "$it mAh" } ?: MISSING),
            stringResource(R.string.device_capacity_rated) to (held.rated?.let { "$it mAh" } ?: MISSING),
            stringResource(R.string.device_capacity_typical) to (held.typical?.let { "$it mAh" } ?: MISSING),
            stringResource(R.string.device_capacity_range) to
                if (held.min != null && held.max != null) "${held.min} – ${held.max} mAh" else MISSING,
        )
    }
}

private fun LazyListScope.historySection(history: List<DeviceInfo.Sample>) {
    val levels = history.mapNotNull { it.level?.toFloat() }
    val temps = history.mapNotNull { it.temperatureC?.toFloat() }
    if (levels.size > 1) {
        item { SectionTitle(stringResource(R.string.history)) }
        item {
            Chart(
                values = levels,
                colour = MaterialTheme.colorScheme.primary,
                caption = stringResource(R.string.device_history_level),
                detail = "${levels.first().toInt()}% → ${levels.last().toInt()}%",
            )
        }
    }
    if (temps.size > 1) {
        item {
            Chart(
                values = temps,
                colour = MaterialTheme.colorScheme.tertiary,
                caption = stringResource(R.string.temperature),
                detail = String.format(Locale.US, "%.0f–%.0f °C", temps.min(), temps.max()),
            )
        }
    }
}

private fun LazyListScope.systemSection(facts: DeviceInfo.SystemFacts) {
    factsSection(R.string.system) {
        listOf(
            stringResource(R.string.device_model) to facts.model,
            stringResource(R.string.android) to "${facts.android} (SDK ${facts.sdk})",
            stringResource(R.string.device_kernel) to facts.kernel,
            stringResource(R.string.device_abi) to facts.abi,
            stringResource(R.string.device_cores) to facts.cpuCores.toString(),
            stringResource(R.string.device_uptime) to DeviceInfoText.uptime(facts.uptimeMillis),
        )
    }
    item {
        Measure(
            label = stringResource(R.string.device_memory),
            value = DeviceInfoText.percent(facts.memoryUsedMb, facts.memoryTotalMb),
            detail =
                "${DeviceInfoText.gigabytes(facts.memoryUsedMb)} / " + DeviceInfoText.gigabytes(facts.memoryTotalMb),
        )
    }
    item {
        Measure(
            label = stringResource(R.string.storage),
            value =
                facts.storageTotalMb?.let { total ->
                    facts.storageFreeMb?.let { free -> DeviceInfoText.percent(total - free, total) }
                },
            detail =
                "${DeviceInfoText.gigabytes(facts.storageFreeMb)} free of " +
                    DeviceInfoText.gigabytes(facts.storageTotalMb),
        )
    }
}

private fun LazyListScope.thermalSection(heat: DeviceInfo.Thermal) {
    if (!heat.present) return
    item { SectionTitle(stringResource(R.string.device_thermal)) }
    item {
        FactsCard(
            heat.zones.take(MAX_ROWS).map { zone ->
                DeviceInfoText.thermalLabel(zone.name) to DeviceInfoText.celsius(zone.temperatureC)
            }
        )
    }
    item { Note(stringResource(R.string.device_thermal_note, heat.total)) }
}

private fun LazyListScope.cpuSection(busy: DeviceInfo.Cpu) {
    if (!busy.present) return
    factsSection(R.string.device_cpu, R.string.device_cpu_note) {
        listOf(stringResource(R.string.device_load_average) to DeviceInfoText.loadAverage(busy.load)) +
            busy.processes.take(MAX_ROWS).map { process -> process.name to DeviceInfoText.percentText(process.percent) }
    }
}

private fun LazyListScope.shizukuSection(state: DeviceInfo.ShizukuState) {
    factsSection(R.string.shizuku) {
        listOf(
            stringResource(R.string.device_server) to
                if (state.running) "Running" + (state.uid?.let { " as uid $it" } ?: "") else "Not running",
            stringResource(R.string.device_start_method) to state.startMethod,
            stringResource(R.string.transport) to state.transport,
            stringResource(R.string.watchdog) to if (state.watchdog) "On" else "Off",
            stringResource(R.string.device_app_in_front) to (state.hiddenFor ?: MISSING),
            stringResource(R.string.device_hiding_held) to
                if (state.heldSignals.isEmpty()) "Nothing" else state.heldSignals.joinToString(", "),
        )
    }
}

/**
 * The level, as a number somebody reads first, and a bar under it.
 *
 * A ring would be prettier and would say less: the number and the bar answer "how much is left" and "is it charging" in
 * the order people ask them.
 */
@Composable
private fun BatteryHeadline(battery: DeviceInfo.Battery) {
    val level = battery.level
    SegmentedCard {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = level?.let { "$it%" } ?: MISSING,
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text =
                        when {
                            battery.charging && level == 100 -> stringResource(R.string.device_charged)
                            battery.charging -> stringResource(R.string.device_charging)
                            else -> BatteryText.statusText(battery.status)
                        },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            if (level != null) {
                LinearProgressIndicator(
                    progress = { level / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(8.dp),
                    color =
                        if (battery.charging) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                )
            }
        }
    }
}

/**
 * A line of the platform's history.
 *
 * Drawn rather than listed, because a shape is the only way to see whether the last few hours were a steady slope or a
 * cliff, and the numbers that go with it are the two ends and the range.
 */
@Composable
private fun Chart(values: List<Float>, colour: Color, caption: String, detail: String) {
    SegmentedCard {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(caption, style = MaterialTheme.typography.titleSmall)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Canvas(modifier = Modifier.fillMaxWidth().height(96.dp).padding(top = 12.dp)) {
                if (values.size < 2) return@Canvas

                val low = values.min()
                val high = values.max()
                // A flat line still has to be drawn somewhere, and the middle is where it reads
                // as flat rather than as a floor or a ceiling.
                val span = (high - low).takeIf { it > 0.5f } ?: 1f
                val stepX = size.width / (values.size - 1)

                fun point(index: Int): Offset {
                    val value = values[index]
                    val y = size.height - ((value - low) / span) * size.height
                    return Offset(index * stepX, y.coerceIn(0f, size.height))
                }

                val line =
                    Path().apply {
                        moveTo(point(0).x, point(0).y)
                        for (i in 1 until values.size) lineTo(point(i).x, point(i).y)
                    }
                val area =
                    Path().apply {
                        moveTo(0f, size.height)
                        lineTo(point(0).x, point(0).y)
                        for (i in 1 until values.size) lineTo(point(i).x, point(i).y)
                        lineTo(size.width, size.height)
                        close()
                    }

                drawPath(area, colour.copy(alpha = 0.18f))
                drawPath(line, colour, style = Stroke(width = 2.dp.toPx()))

                // The ends, so the two numbers in the caption have somewhere to point at.
                drawCircle(colour, radius = 3.dp.toPx(), center = point(0))
                drawCircle(colour, radius = 3.dp.toPx(), center = point(values.size - 1))
            }
        }
    }
}

/** One figure: what it is called on the left, what it says on the right. */
@Composable
private fun Fact(label: String, value: String) {
    SegmentedListItem(
        headlineContent = { Text(label) },
        trailingContent = {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        centerSlots = true,
    )
}

/** A proportion, with the bar that makes it readable at a glance. */
@Composable
private fun Measure(label: String, value: Int?, detail: String) {
    SegmentedCard {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (value != null) {
                LinearProgressIndicator(
                    progress = { value / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
