package moe.shizuku.manager.ui.component

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R

/**
 * The pictures the two app screens share: a filter chip that carries its own count, the count badge inside it, app
 * icons, the state chip and the centred block the empty states are built from. They live here rather than in either
 * screen because Apps and Manage are the same list about different questions, and they should not drift apart.
 */

/** The label, or the package name when there is no application record to read one from. */
fun appLabel(pm: PackageManager, pi: PackageInfo): String =
    runCatching { pi.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: pi.packageName

/**
 * One filter, sized to its share of the row rather than to its label, with its label and how many apps it holds centred
 * together, so a row of them is even rather than ragged. A translated label or a wide font shrinks inside the chip
 * rather than wrapping into a column of letters.
 */
@Composable
fun AppFilterChip(
    label: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    // A row of chips that shares the width evenly wants each chip to fill its slot; a row
    // that scrolls, because there are more filters than fit, wants them to hug their text.
    fill: Boolean = true,
    // False while the list behind these is not being applied: a filter is a way into a list, and a
    // list that cannot be changed is one to look at rather than to work through.
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        modifier =
            modifier
                .heightIn(min = 34.dp)
                .clip(MaterialTheme.shapes.large)
                .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color =
            if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                Color.Transparent
            },
        border =
            BorderStroke(
                1.dp,
                if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
            ),
    ) {
        Row(
            modifier =
                if (fill) {
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                } else {
                    Modifier.padding(horizontal = 12.dp)
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AutoSizeText(
                text = label,
                modifier = if (fill) Modifier.weight(1f) else Modifier,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                color =
                    if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                maxLines = 1,
                fillWidth = fill,
            )
            // Only the filter in force carries its number: the four labels together read
            // as one row of names, and the count for the one you picked is the count you
            // were asking about. It also leaves the label the room it needs to stay whole.
            if (selected) {
                Spacer(modifier = Modifier.width(6.dp))
                CountBadge(count, selected)
            }
        }
    }
}

/**
 * Just the number, in a small rounded chip the same shape family as the filter it sits in, rather than a circle, so a
 * selected filter reads as one object. Enough to read at a glance, not enough to shout.
 */
@Composable
private fun CountBadge(count: Int, selected: Boolean) {
    Box(
        modifier =
            Modifier.defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                .clip(MaterialTheme.shapes.small)
                // Background before padding, so the tint covers the whole chip and not just
                // the space the digits take up inside it.
                .background(
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                )
                .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color =
                if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
    }
}

/** How much a chip wants to be noticed. */
enum class ChipEmphasis {
    /** A line that says something else entirely, in the theme's neutral. */
    NONE,

    /** A state worth seeing disabled, suspended without shouting it. */
    SOFT,

    /** Something is wrong: the app is not installed any more. */
    WARN,

    /** Came with the system. */
    SYSTEM,

    /** Installed by somebody. */
    USER,

    /** No launcher entry, so nothing on the home screen opens it. */
    HIDDEN,
}

/** The room a chip leaves around its label, on each side. */
private val ChipPadding = 8.dp

/**
 * The labels an app row's chip can carry - everything [appStatusChips] and the app detail screen put in one.
 *
 * "Removed, data kept" is deliberately not here. It is a sentence rather than a label, and measuring it would stretch
 * every chip in the list to fit the row of an app that is already gone; left out, that one chip is simply the wider
 * one.
 */
val AppStatusLabels =
    listOf(
        R.string.system,
        R.string.user,
        R.string.manage_status_suspended,
        R.string.disabled,
        R.string.hidden,
    )

/** The labels an activity row's chip can carry, which is a different set and a different width. */
val ActivityStatusLabels =
    listOf(
        R.string.activities_launcher,
        R.string.activities_exported,
        R.string.activities_not_exported,
    )

/**
 * The width a group of status chips is given, measured from the longest label in it.
 *
 * A chip that sizes to its own word makes a column of them ragged: "User" above "Disabled" in the same list are two
 * widths, and the row under them starts somewhere else again. Measuring the group they belong to lines them up without
 * anybody having to know which label is the longest - and the group rather than the whole app, because the activity
 * rows' longest is "Not exported" and sizing the app rows' chips for a word they can never show would cost the app name
 * that space on every row.
 *
 * Measured, rather than a number of dp worked out from the English: the labels are translated, and the longest of them
 * is a different word in every language.
 */
@Composable
fun statusChipMinWidth(labels: List<Int>): Dp {
    val resources = LocalResources.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current

    return remember(labels, resources, measurer, style, density) {
        val widest = labels.maxOf { id ->
            measurer.measure(AnnotatedString(resources.getString(id)), style).size.width
        }

        with(density) { widest.toDp() } + ChipPadding * 2
    }
}

/*
 * Three colours the scheme does not have. It has an error red, which means "something is wrong"
 * rather than "this came with the device", and no green or brown at all - and these three chips
 * are facts about an app, not the app being unhappy, so borrowing the error role for one of them
 * would say the wrong thing.
 *
 * Alpha in the literal rather than a colour faded at the call site, so the tint sits over whatever
 * is behind the chip - a card, a sheet, a pressed row - instead of over its own layer. Half the
 * colour and a near-white label: a low alpha with the label's hue comes out grey over a dark card.
 */
private val ChipRedSurface = Color(0x4DFF5252)
private val ChipRedLabel = Color(0xFFFFDAD6)
private val ChipGreenSurface = Color(0x4D2E7D32)
private val ChipGreenLabel = Color(0xFFD7F5D9)
private val ChipBrownSurface = Color(0x4DD7A87E)
private val ChipBrownLabel = Color(0xFFF2DCC8)

/**
 * A short label in a small rounded chip, the same shape family as the filter chips and the count inside them.
 *
 * A row's state belongs here rather than at the end of the line under the name: that line is the package name, which is
 * long, and a suffix bolted onto it is the first thing a narrow screen cuts off leaving a stray separator and no state
 * at all.
 */
@Composable
fun StatusChip(
    text: String,
    modifier: Modifier = Modifier,
    emphasis: ChipEmphasis = ChipEmphasis.NONE,
    /**
     * The width to make this chip at least, from [statusChipMinWidth] for the group it is in.
     *
     * Left null by the chips that are not part of such a group - a count on its own, say - which then size to what they
     * hold.
     */
    minWidth: Dp? = null,
) {
    val container =
        when (emphasis) {
            ChipEmphasis.NONE -> MaterialTheme.colorScheme.surfaceContainerHighest
            ChipEmphasis.SOFT -> MaterialTheme.colorScheme.secondaryContainer
            ChipEmphasis.WARN -> MaterialTheme.colorScheme.errorContainer
            ChipEmphasis.SYSTEM -> ChipRedSurface
            ChipEmphasis.USER -> ChipGreenSurface
            ChipEmphasis.HIDDEN -> ChipBrownSurface
        }
    val content =
        when (emphasis) {
            ChipEmphasis.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
            ChipEmphasis.SOFT -> MaterialTheme.colorScheme.onSecondaryContainer
            ChipEmphasis.WARN -> MaterialTheme.colorScheme.onErrorContainer
            ChipEmphasis.SYSTEM -> ChipRedLabel
            ChipEmphasis.USER -> ChipGreenLabel
            ChipEmphasis.HIDDEN -> ChipBrownLabel
        }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        // Centred in the width the chip was given rather than left where its own text ends, which
        // is the other half of making a column of them line up.
        textAlign = TextAlign.Center,
        color = content,
        modifier =
            modifier
                .then(if (minWidth != null) Modifier.widthIn(min = minWidth) else Modifier)
                .clip(MaterialTheme.shapes.small)
                .background(container)
                .padding(horizontal = ChipPadding, vertical = 3.dp),
    )
}

/**
 * The process count on an app's supporting line. It toggles the process rows below the app, so no chevron has to be
 * added beside the switch and shift the row's layout.
 */
@Composable
fun ProcessCountChip(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text =
                if (expanded) stringResource(R.string.hide)
                else pluralStringResource(R.plurals.apps_processes_count, count, count),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

/**
 * What a row says about the app beside its name.
 *
 * What kind of app it is - system or user, which is a fact about the app that nothing else in the list shows - and what
 * is worth knowing about its state, most actionable first: gone from this user, suspended, disabled, or with no
 * launcher entry. A one-time grant is added last, because it is about the access a row is using rather than about the
 * app itself. Always at least the kind, so a row that says nothing else still says what it is.
 */
private fun appStatusChips(
    pi: PackageInfo,
    hidden: Boolean,
    removed: Boolean,
    oneTime: Boolean,
): List<Pair<Int, ChipEmphasis>> {
    val ai = pi.applicationInfo
    if (removed || ai == null) {
        return listOf(R.string.manage_status_removed to ChipEmphasis.WARN)
    }

    val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
    val chips =
        mutableListOf(
            (if (system) R.string.system else R.string.user) to if (system) ChipEmphasis.SYSTEM else ChipEmphasis.USER
        )
    val flags = ai.flags
    when {
        flags and ApplicationInfo.FLAG_SUSPENDED != 0 -> chips += R.string.manage_status_suspended to ChipEmphasis.SOFT

        !ai.enabled -> chips += R.string.disabled to ChipEmphasis.SOFT

        hidden -> chips += R.string.hidden to ChipEmphasis.HIDDEN
    }
    if (oneTime) chips += R.string.apps_status_one_time to ChipEmphasis.SOFT
    return chips
}

/**
 * The chips of [appStatusChips], side by side on the line under an app's name, where the package name is what gives
 * way. Sized to their own words rather than one width for the group, because there is no column of them down the list
 * to line up.
 */
@Composable
fun AppStatusChips(
    pi: PackageInfo,
    hidden: Boolean,
    modifier: Modifier = Modifier,
    removed: Boolean = false,
    oneTime: Boolean = false,
) {
    val chips = appStatusChips(pi, hidden, removed, oneTime)

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ChipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { (label, emphasis) ->
            StatusChip(stringResource(label), emphasis = emphasis)
        }
    }
}

/** The gap between two chips on the line under an app's name. */
private val ChipGap = 4.dp

/**
 * The line under an app's name: the package it is, the chips that say what kind of app it is, and whatever the list
 * does with the row, the package giving way with an ellipsis. The name is what somebody is looking for, so the whole
 * first line above this is its own.
 */
@Composable
fun AppRowLine(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        content()
    }
}

/** Centred content for the states that aren't a list. */
@Composable
fun CenteredMessage(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

@Composable
fun AppIcon(pi: PackageInfo) {
    val context = LocalContext.current
    val icon =
        remember(pi.packageName) {
            runCatching { pi.applicationInfo!!.loadIcon(context.packageManager) }.getOrNull()
        }
    AppIcon(icon)
}

/**
 * The icon for a package that has no [PackageInfo] to hand an app that is only listed by name, or one whose application
 * record is gone because it is no longer installed.
 */
@Composable
fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon =
        remember(packageName) {
            runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
        }
    AppIcon(icon)
}

@Composable
private fun AppIcon(drawable: android.graphics.drawable.Drawable?) {
    val bitmap by
        produceState<ImageBitmap?>(null, drawable) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching { drawable?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
                }
        }
    if (bitmap != null) {
        Image(bitmap = bitmap!!, contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Spacer(modifier = Modifier.size(40.dp))
    }
}
