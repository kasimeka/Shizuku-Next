package moe.shizuku.manager.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import moe.shizuku.manager.ui.theme.LocalWatch

/** The top bar's way back. */
@Composable
internal fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
    }
}

/**
 * A top bar title with a line under it - how many apps a mode holds, or that the mode is off. On a watch the title is a
 * size down and one line, so it fits between the bar's icons.
 */
@Composable
internal fun TitleWithSubtitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val watch = LocalWatch.current
    Column(modifier = modifier) {
        Text(
            title,
            style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
            maxLines = if (watch) 1 else Int.MAX_VALUE,
            overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The bar a list shows while rows are selected: how many, the cross that clears them, and in [content] the actions for
 * them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(
    title: String,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Text(
                title,
                style =
                    if (LocalWatch.current) MaterialTheme.typography.titleMedium
                    else MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = { IconButton(onClick = onClear) { Icon(Icons.Filled.Close, contentDescription = null) } },
        actions = content,
    )
}

/** An icon button that opens a menu: the overflow, a sort. The open state is the caller's. */
@Composable
internal fun IconMenu(
    icon: ImageVector,
    contentDescription: String?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier) {
        IconButton(onClick = { onExpandedChange(true) }, enabled = enabled) {
            Icon(icon, contentDescription = contentDescription, tint = tint)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }, content = content)
    }
}

/** One menu entry, with its icon when it has one. */
@Composable
internal fun MenuItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, contentDescription = null) } },
    )
}
