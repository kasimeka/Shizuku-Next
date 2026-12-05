@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import moe.shizuku.manager.R
import moe.shizuku.manager.stealth.Action
import moe.shizuku.manager.stealth.ApkType
import moe.shizuku.manager.stealth.MAX_DISPLAY_NAME_LENGTH
import moe.shizuku.manager.stealth.StealthTutorialViewModel
import moe.shizuku.manager.stealth.UiState
import moe.shizuku.manager.stealth.validateDisplayName
import moe.shizuku.manager.stealth.validatePackageName
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ORIGINAL_PACKAGE_NAME
import moe.shizuku.manager.utils.buildApkFilename
import moe.shizuku.manager.utils.installPackage
import moe.shizuku.manager.utils.uninstallPackage
import moe.shizuku.manager.utils.wakeStub
import rikka.core.util.ClipboardUtils

private const val CODE_SNIPPET =
    """
import android.content.Context
import rikka.shizuku.ShizukuProvider

private fun Context.shizukuPermission() =
    runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.getOrNull()

fun Context.isShizukuInstalled() =
    shizukuPermission() != null

fun Context.getShizukuPackageName() =
    shizukuPermission()?.packageName
"""

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StealthScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: StealthTutorialViewModel = viewModel()
    val state by vm.uiState.observeAsState(UiState.Idle(Action.HIDE))

    var packageName by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var outDir by remember { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingUninstall by remember { mutableStateOf(false) }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            if (tree != null) {
                outDir = tree
                vm.createApk(ApkType.CLONE)
            }
        }

    ApkStateEffect(
        state = state,
        vm = vm,
        outDir = outDir,
        onSaved = { pendingUninstall = true },
        onError = { error = it },
    )

    val action = (state as? UiState.Idle)?.action ?: Action.HIDE
    val busy = state is UiState.Loading || state is UiState.Pending
    val packageNameError = packageName.validatePackageName()
    val displayNameError = displayName.validateDisplayName()
    val fieldsValid = packageNameError == null && displayNameError == null

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tools_stealth)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )

        if (busy) {
            // The wavy bar is Material 3's expressive indeterminate progress: it reads
            // as "something is running" at a glance without a track to fill.
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                // The description lives on the settings row; repeating it here would
                // just push the actual content down.
                stealthNotes()

                if (action == Action.HIDE) {
                    item { PackageNameField(packageName, { packageName = it }, packageNameError) }
                    // The package name is what other apps address the copy by; this is what a person
                    // sees it called. Both are the copy's, so both are asked for before it is built -
                    // the APK carries the name, and changing it afterwards means hiding again.
                    item { DisplayNameField(displayName, { displayName = it }, displayNameError) }
                }

                // The stub is the part of this screen nobody expects: Unhide does not put the app
                // back, it puts a forwarding name back. Said here, next to the button, because the
                // label alone cannot carry that.
                if (action != Action.HIDE) {
                    item {
                        Text(
                            text = stringResource(R.string.stealth_stub_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item {
                    Button(
                        onClick = {
                            when (action) {
                                Action.HIDE -> {
                                    vm.setPackageName(packageName.ifEmpty { null })
                                    vm.setDisplayName(displayName.ifEmpty { null })
                                    picker.launch(null)
                                }

                                Action.UNHIDE -> vm.createApk(ApkType.STUB)

                                Action.REHIDE ->
                                    context.uninstallPackage(ORIGINAL_PACKAGE_NAME) { _, _ ->
                                        vm.refresh()
                                    }
                            }
                        },
                        enabled = !busy && (action != Action.HIDE || fieldsValid),
                    ) {
                        Text(stringResource(if (action == Action.UNHIDE) R.string.stealth_unhide else R.string.hide))
                    }
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = 16.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    if (pendingUninstall) {
        AppAlertDialog(
            onDismissRequest = { pendingUninstall = false },
            title = { Text(stringResource(R.string.stealth_uninstall_required)) },
            text = { Text(stringResource(R.string.stealth_uninstall_message)) },
            confirmButton = {
                PillButton(
                    onClick = {
                        pendingUninstall = false
                        context.uninstallPackage(ORIGINAL_PACKAGE_NAME) { _, _ -> vm.refresh() }
                    }
                ) {
                    Text(stringResource(R.string.stealth_uninstall))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingUninstall = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    error?.let { message ->
        AppAlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.error)) },
            text = { Text(message) },
            confirmButton = {
                PillButton(onClick = { error = null }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
}

/** Acts on an APK the view model has built, and on its errors. */
@Composable
private fun ApkStateEffect(
    state: UiState,
    vm: StealthTutorialViewModel,
    outDir: Uri?,
    onSaved: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(state) {
        when (val s = state) {
            is UiState.Pending ->
                when (s.apkType) {
                    ApkType.CLONE -> {
                        outDir?.let { dir ->
                            saveClone(context, dir, s.apk)
                                .onFailure { onError(it.message ?: it.javaClass.simpleName) }
                                .onSuccess { onSaved() }
                        }
                        vm.refresh()
                    }

                    ApkType.STUB -> installStub(context, s.apk, onDone = vm::refresh, onError = onError)
                }

            is UiState.Error -> {
                onError(s.error.message ?: s.error.javaClass.simpleName)
                vm.refresh()
            }

            else -> Unit
        }
    }
}

private fun LazyListScope.stealthNotes() {
    item { SnippetCard() }

    item {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            shape = MaterialTheme.shapes.large,
        ) {
            Text(
                text = stringResource(R.string.stealth_warning_detection),
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    item {
        SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                SegmentedListItem(headlineContent = { Text(stringResource(R.string.stealth_info_reconfigure)) })
            }
            item { SegmentedListItem(headlineContent = { Text(stringResource(R.string.stealth_info_rish)) }) }
            item { SegmentedListItem(headlineContent = { Text(stringResource(R.string.stealth_info_intents)) }) }
            item { SegmentedListItem(headlineContent = { Text(stringResource(R.string.stealth_info_update)) }) }
        }
    }
}

/**
 * Tapping it copies a snippet the user can send to a developer whose "is Shizuku installed" check breaks while hidden.
 */
@Composable
private fun SnippetCard() {
    val context = LocalContext.current
    val resources = LocalResources.current
    Surface(
        modifier =
            Modifier.fillMaxWidth().clickable {
                if (ClipboardUtils.put(context, CODE_SNIPPET)) {
                    Toast.makeText(
                            context,
                            resources.getString(R.string.toast_copied_to_clipboard),
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                }
            },
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.stealth_warning_compatibility),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.stealth_warning_compatibility_2),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.stealth_warning_compatibility_3),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun PackageNameField(value: String, onValue: (String) -> Unit, @StringRes error: Int?) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = Modifier.fillMaxWidth().televisionTextInput(OutlinedTextFieldDefaults.shape),
        label = { Text(stringResource(R.string.stealth_package_name)) },
        supportingText = { Text(stringResource(error ?: R.string.stealth_package_name_helper_text)) },
        isError = error != null,
        singleLine = true,
    )
}

@Composable
private fun DisplayNameField(value: String, onValue: (String) -> Unit, @PluralsRes error: Int?) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = Modifier.fillMaxWidth().televisionTextInput(OutlinedTextFieldDefaults.shape),
        label = { Text(stringResource(R.string.stealth_display_name)) },
        supportingText = {
            Text(
                error?.let { pluralStringResource(it, MAX_DISPLAY_NAME_LENGTH, MAX_DISPLAY_NAME_LENGTH) }
                    ?: stringResource(R.string.stealth_display_name_helper_text)
            )
        },
        isError = error != null,
        singleLine = true,
    )
}

/** Saves the repackaged APK into the folder the user picked, logging what went wrong. */
private fun saveClone(context: Context, dir: Uri, apk: File): Result<Unit> =
    runCatching { exportApk(context, dir, apk) }
        .onFailure {
            // The stack is what says where an unexplained NPE came from; the
            // dialog only has room for the sentence.
            Diag.error("Stealth", "Could not save the repackaged APK", it)
        }

private fun installStub(context: Context, apk: File, onDone: () -> Unit, onError: (String) -> Unit) {
    context.installPackage(apk) { ok, msg ->
        onDone()
        if (ok) {
            // Straight after the install, and not on first use: a stub that has
            // never been started is stopped as far as the platform is concerned,
            // and stops taking broadcasts - which for an automation app means
            // silently doing nothing. See wakeStub.
            wakeStub(context, ORIGINAL_PACKAGE_NAME)
        } else {
            onError(msg ?: "Install failed")
        }
    }
}

private fun exportApk(context: Context, outDir: Uri, apk: File) {
    val cr = context.contentResolver

    // The picker offers folders from any provider, and only a tree the platform can name by id
    // can be written to this way. Asking here turns an opaque failure from inside the framework
    // into a sentence about the folder.
    val treeDocumentId =
        try {
            DocumentsContract.getTreeDocumentId(outDir)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("That folder cannot be written to. Pick one on internal storage.", e)
        }
    val docUri = DocumentsContract.buildDocumentUriUsingTree(outDir, treeDocumentId)
    val doc = createApkDocument(cr, docUri) ?: error("Could not create a file in the selected folder")

    val output = checkNotNull(cr.openOutputStream(doc)) { "The new file could not be opened for writing" }
    output.use { out -> apk.inputStream().use { input -> input.copyTo(out) } }
}

// The folder's provider runs in another process, and whatever it throws arrives here.
@Suppress("TooGenericExceptionCaught")
private fun createApkDocument(cr: ContentResolver, docUri: Uri): Uri? =
    try {
        DocumentsContract.createDocument(cr, docUri, "application/vnd.android.package-archive", buildApkFilename())
    } catch (e: Exception) {
        throw IllegalStateException("The folder refused a new file: ${e.message}", e)
    }
