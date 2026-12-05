package moe.shizuku.manager.ui.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ui.theme.LocalWatch

/**
 * The search box every list uses: fully rounded with a quieter outline, so it reads as "search" at a glance, and a
 * clear button once there is something to clear. Width and outer padding come from [modifier].
 */
@Composable
internal fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth().televisionTextInput(MaterialTheme.shapes.extraLarge),
        enabled = enabled,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(android.R.string.cancel))
                }
            }
        },
        singleLine = true,
        textStyle = textStyle,
        shape = MaterialTheme.shapes.extraLarge,
        colors =
            OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
    )
}

/**
 * A list's search under its filters: the [SearchField] on a phone, and on a watch the smaller pill, shown only while
 * [watchOpen] (the watch opens it with a [SearchToggleButton] to save the room).
 */
@Composable
internal fun ListSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    watchOpen: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (!LocalWatch.current) {
        SearchField(
            query = query,
            onQueryChange = onQueryChange,
            hint = hint,
            modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            enabled = enabled,
        )
    } else if (watchOpen) {
        WatchSearchField(query = query, hint = hint, enabled = enabled, onQuery = onQueryChange)
    }
}

/** The magnifier that opens a watch list's search, and the cross that closes it again. */
@Composable
internal fun SearchToggleButton(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    IconButton(onClick = { onOpenChange(!open) }, modifier = modifier, enabled = enabled) {
        Icon(if (open) Icons.Filled.Close else Icons.Filled.Search, contentDescription = contentDescription)
    }
}
