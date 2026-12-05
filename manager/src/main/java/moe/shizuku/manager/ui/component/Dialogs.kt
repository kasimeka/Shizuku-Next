package moe.shizuku.manager.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R

/** A question with a yes: [message] under [title], [confirmLabel] (OK by default) and Cancel. */
@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = stringResource(android.R.string.ok),
) {
    ConfirmDialog(title = title, onDismiss = onDismiss, onConfirm = onConfirm, confirmLabel = confirmLabel) {
        Text(message)
    }
}

/** A question with a yes, for a body richer than one message. */
@Composable
internal fun ConfirmDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = stringResource(android.R.string.ok),
    content: @Composable () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = content,
        confirmButton = { PillButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** A name to type, starting from [initial]: saving, renaming, a new folder. */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    label: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(title, initial) { mutableStateOf(initial) }
    ConfirmDialog(title = title, onDismiss = onDismiss, onConfirm = { onConfirm(value) }) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            singleLine = true,
        )
    }
}

/**
 * Something long under way: what it is doing in [content], then a bar for [fraction], or the indeterminate indicator
 * while nothing knows the total yet, and [caption] under the bar. It cannot be dismissed; [onCancel], when there is
 * one, is the way out.
 */
@Composable
internal fun ProgressDialog(
    title: String,
    fraction: Float?,
    caption: String? = null,
    onCancel: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column {
                content()
                Spacer(modifier = Modifier.height(12.dp))
                if (fraction == null) {
                    LoadingIndicator()
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp))
                }
                caption?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            onCancel?.let { PillButton(onClick = it) { Text(stringResource(android.R.string.cancel)) } }
        },
    )
}

/** The outcome of something finished: [content] under [title], and Done to close it. */
@Composable
internal fun DoneDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(content = content) },
        confirmButton = { PillButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}
