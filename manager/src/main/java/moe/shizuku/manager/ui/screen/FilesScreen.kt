package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.files.FileKind
import moe.shizuku.manager.files.FileOperations
import moe.shizuku.manager.files.PrivilegedFiles
import moe.shizuku.manager.files.icon
import moe.shizuku.manager.files.kindOf
import moe.shizuku.manager.files.mimeOf
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.utils.Diag

/** How the rows of a folder are ordered. Folders are always first, whatever this says. */
private enum class Sort {
    NAME,
    SIZE,
    MODIFIED,
}

/** A question the screen has to ask before it can do something: a name, usually. */
private sealed interface Ask {
    val title: Int
    val initial: String

    data class Rename(override val initial: String) : Ask {
        override val title = R.string.rename
    }

    data object Folder : Ask {
        override val title = R.string.files_action_new_folder
        override val initial = ""
    }

    data class Archive(override val initial: String) : Ask {
        override val title = R.string.files_dialog_compress
    }
}

/** What the screen is looking at and what it is in the middle of doing. */
@Stable
private class FilesState(private val context: Context, private val scope: CoroutineScope) {
    var path by mutableStateOf(INTERNAL)
    var entries by mutableStateOf<List<PrivilegedFiles.Entry>?>(null)
    var failure by mutableStateOf<String?>(null)
    var version by mutableIntStateOf(0)
    var sort by mutableStateOf(Sort.NAME)
    var descending by mutableStateOf(false)
    var showHidden by mutableStateOf(false)
    var preview by mutableStateOf<Preview?>(null)

    // Selected by full path rather than by name: two folders in one pane can hold the same name,
    // and a selection that survives a rename has to be about the file, not the row.
    var selected by mutableStateOf(setOf<String>())
    var ask by mutableStateOf<Ask?>(null)
    var confirmingDelete by mutableStateOf(false)

    // What was copied or cut, and whether the originals are still there. Kept across a folder
    // change, because that is the whole point of a clipboard: copy in one place, paste in another.
    var clipboard by mutableStateOf<Pair<List<String>, Boolean>?>(null)

    var progress by mutableStateOf<FileOperations.Progress?>(null)
    val cancelling = AtomicBoolean(false)

    // Installing is the one thing a package is for, so tapping one goes to the installer rather
    // than through "open with" - which would offer a package installer the system has to ask
    // about, where this runs the command itself.
    var installing by mutableStateOf<String?>(null)

    val selecting: Boolean
        get() = selected.isNotEmpty()

    /**
     * Runs one operation, with the progress and the cancelling it needs.
     *
     * The state the operation reports into is written from the worker thread deliberately: it is the operation's own
     * thread that knows how far it has got, and every write here is a single assignment of an immutable value.
     */
    fun start(
        stage: FileOperations.Stage,
        work: suspend ((FileOperations.Progress) -> Unit, () -> Boolean) -> FileOperations.Outcome,
    ) {
        if (progress != null) return
        cancelling.set(false)
        progress = FileOperations.Progress(stage, "", 0, 0)
        scope.launch {
            val result = withContext(Dispatchers.IO) { work({ report -> progress = report }, { cancelling.get() }) }
            progress = null
            if (result is FileOperations.Outcome.Failed) {
                Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            }
            version++
        }
    }

    fun selectedPaths(): List<String> =
        entries.orEmpty().filter { joinPath(path, it.name) in selected }.map { joinPath(path, it.name) }

    suspend fun load() {
        entries = null
        failure = null
        val loaded = withContext(Dispatchers.IO) { runCatching { PrivilegedFiles.list(path) } }
        entries = loaded.getOrNull()
        // The platform's own words when it gave any: "Permission denied" is the answer to why
        // somebody cannot see a folder, and a generic failure would throw that away.
        failure = loaded.exceptionOrNull()?.message
    }

    fun open(entry: PrivilegedFiles.Entry) {
        val full = joinPath(path, entry.name)
        when {
            selecting -> selected = toggledIn(selected, full)
            entry.directory -> path = full
            kindOf(entry.name, false) == FileKind.PACKAGE -> installing = full
            !openFileWith(context, full, entry.name) -> preview = Preview.Loading(full)
        }
    }

    /** A single zip is unpacked beside itself; anything else asks for the name of a new zip. */
    fun compressOrExtract() {
        val only = selectedPaths()
        val archive = only.singleOrNull()?.takeIf { it.endsWith(".zip", ignoreCase = true) }
        if (archive != null) {
            start(FileOperations.Stage.EXTRACTING) { report, cancelled ->
                FileOperations.extract(
                    archive,
                    joinPath(path, archive.substringAfterLast('/').removeSuffix(".zip")),
                    report,
                    cancelled,
                )
            }
        } else if (only.isNotEmpty()) {
            ask = Ask.Archive(defaultArchiveName(only))
        }
        selected = emptySet()
    }

    fun paste(paths: List<String>, cut: Boolean) {
        val target = path
        start(if (cut) FileOperations.Stage.MOVING else FileOperations.Stage.COPYING) { report, cancelled ->
            if (cut) {
                FileOperations.move(paths, target, report, cancelled)
            } else {
                FileOperations.copy(paths, target, report, cancelled)
            }
        }
        // A cut is spent once it is pasted; a copy is not, so the same files
        // can be dropped into a second folder afterwards.
        if (cut) clipboard = null
        selected = emptySet()
    }

    fun answer(question: Ask, name: String) {
        ask = null
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        when (question) {
            is Ask.Rename -> rename(trimmed)
            is Ask.Folder -> makeFolder(trimmed)
            is Ask.Archive -> {
                val target = joinPath(path, ensureZipSuffix(trimmed))
                val sources = selectedPaths()
                start(FileOperations.Stage.COMPRESSING) { report, cancelled ->
                    FileOperations.compress(sources, target, report, cancelled)
                }
            }
        }
    }

    private fun rename(name: String) {
        val from = selectedPaths().firstOrNull() ?: return
        val to = joinPath(path, name)
        start(FileOperations.Stage.MOVING) { _, _ ->
            runCatching {
                    if (PrivilegedFiles.rename(from, to)) {
                        FileOperations.Outcome.Done
                    } else {
                        FileOperations.Outcome.Failed("could not rename to $name")
                    }
                }
                .getOrElse { FileOperations.Outcome.Failed(it.message ?: "rename failed") }
        }
        selected = emptySet()
    }

    private fun makeFolder(name: String) {
        val target = joinPath(path, name)
        start(FileOperations.Stage.MOVING) { _, _ ->
            runCatching {
                    PrivilegedFiles.mkdir(target)
                    FileOperations.Outcome.Done
                }
                .getOrElse { FileOperations.Outcome.Failed(it.message ?: "could not make the folder") }
        }
    }

    fun deleteSelected() {
        confirmingDelete = false
        val targets = selectedPaths()
        selected = emptySet()
        start(FileOperations.Stage.DELETING) { report, _ -> FileOperations.remove(targets, report) }
    }
}

/** The folder's entries in the order and with the visibility the screen asks for. */
private fun visibleEntries(
    entries: List<PrivilegedFiles.Entry>?,
    sort: Sort,
    descending: Boolean,
    showHidden: Boolean,
): List<PrivilegedFiles.Entry> {
    val visible = entries.orEmpty().filter { showHidden || !it.name.startsWith(".") }
    val by =
        when (sort) {
            Sort.NAME -> compareBy<PrivilegedFiles.Entry> { it.name.lowercase() }
            Sort.SIZE -> compareBy { it.size }
            Sort.MODIFIED -> compareBy { it.modified }
        }
    return visible.sortedWith(
        compareByDescending<PrivilegedFiles.Entry> { it.directory }.then(if (descending) by.reversed() else by)
    )
}

/**
 * The filesystem, as the shell sees it.
 *
 * The purpose is the directories this app cannot open by itself. `Android/data` is the one everybody wants - an app's
 * own files, where a game keeps its saves and a messenger keeps its downloads - and on any modern Android it is
 * readable only by that app, the shell, and root. Shizuku is the shell, so this screen shows it, and everything it can
 * do it does there too.
 *
 * Tapping a file hands it to whatever app owns that kind of file, through a grant that lasts as long as the intent.
 * That matters more here than in an ordinary file manager: the file is one this app cannot read, so "open with" is the
 * only way to do anything with it at all.
 *
 * The operations are the app's own work over the service's descriptors - see [FileOperations] - which is what lets a
 * copy of a two-gigabyte folder show how far it has got and take no for an answer part way through.
 */
@Composable
fun FilesScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { FilesState(context, scope) }

    LaunchedEffect(state.path, state.version) { state.load() }

    // A selection belongs to the folder it was made in; nothing below this is about the old one.
    LaunchedEffect(state.path) { state.selected = emptySet() }

    val shown =
        remember(state.entries, state.sort, state.descending, state.showHidden) {
            visibleEntries(state.entries, state.sort, state.descending, state.showHidden)
        }

    state.installing?.let { file ->
        InstallerScreen(
            path = file,
            bottomPadding = bottomPadding,
            onBack = {
                state.installing = null
                // An install can replace the package under it, so the listing is read again on
                // the way back rather than left as it was.
                state.version++
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (state.selecting) {
            SelectionTopBar(state, shown)
        } else {
            BrowseTopBar(state, onBack)
        }

        // Where we are, on a row that scrolls sideways rather than one that ellipsises: a deep
        // path is long by nature, and the end of it is the part being read.
        Text(
            text = state.path,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier =
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
        )

        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Roots.forEach { root ->
                RootChip(
                    label = stringResource(root.label),
                    selected = state.path == root.path,
                    onClick = { state.path = root.path },
                )
            }
        }

        FolderContent(state, shown, bottomPadding)
    }

    FilesDialogs(state)
}

@Composable
private fun ColumnScope.FolderContent(
    state: FilesState,
    shown: List<PrivilegedFiles.Entry>,
    bottomPadding: Dp,
) {
    val current = state.entries
    val failure = state.failure
    when {
        current == null && failure == null -> CenteredMessage { LoadingIndicator() }

        !PrivilegedFiles.isAvailable() -> FolderMessage(stringResource(R.string.files_needs_shizuku), quiet = false)

        // A refusal is the platform's, and it is worth showing rather than flattening into
        // "empty": /data as the shell is denied, and saying so is the answer to the question
        // that sent somebody here.
        failure != null -> FolderMessage(stringResource(R.string.files_failed, state.path) + "\n\n" + failure)

        shown.isEmpty() ->
            FolderMessage(
                stringResource(
                    if (!state.showHidden && current.orEmpty().isNotEmpty()) {
                        R.string.files_all_hidden
                    } else {
                        R.string.files_empty
                    }
                )
            )

        else ->
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                val listState = rememberLazyListState()
                FileList(state, shown, listState, bottomPadding)
                ScrollToTopButton(
                    listState = listState,
                    bottomPadding = bottomPadding,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
    }
}

@Composable
private fun FolderMessage(text: String, quiet: Boolean = true) {
    CenteredMessage {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        )
    }
}

@Composable
private fun FileList(
    state: FilesState,
    shown: List<PrivilegedFiles.Entry>,
    listState: LazyListState,
    bottomPadding: Dp,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        File(state.path).parent?.let { parent ->
            item {
                FileRow(
                    // The app's own back arrow rather than an up arrow: this row and the button in
                    // the bar do the same thing one level apart, and they read as the same control
                    // when they are drawn as the same mark.
                    //
                    // Where it goes is not written beside it: the path at the top of the screen is
                    // where you are, and its last part is the folder this row leaves for.
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    name = "..",
                    detail = null,
                    selected = false,
                    selecting = state.selecting,
                    onClick = { state.path = parent },
                    onLongClick = {},
                )
            }
        }

        items(shown, key = { it.name }) { entry ->
            val full = joinPath(state.path, entry.name)
            FileRow(
                icon = kindOf(entry.name, entry.directory).icon,
                name = entry.name,
                detail = if (entry.directory) null else detail(entry),
                selected = full in state.selected,
                selecting = state.selecting,
                onClick = { state.open(entry) },
                onLongClick = { state.selected = toggledIn(state.selected, full) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(state: FilesState, shown: List<PrivilegedFiles.Entry>) {
    var actionsMenu by remember { mutableStateOf(false) }
    TopAppBar(
        // One line, and room for it: the actions live in the overflow so the count is the only
        // thing up here, and "1 selected" does not break across lines.
        title = {
            Text(
                stringResource(R.string.batch_selected_count, state.selected.size),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = { state.selected = emptySet() }) {
                Icon(Icons.Outlined.Close, contentDescription = null)
            }
        },
        actions = {
            // Delete is out here on its own because it is the one that cannot be undone,
            // so it should not be a menu away from the finger that just selected things.
            IconButton(onClick = { state.confirmingDelete = true }) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.delete),
                )
            }
            IconButton(onClick = { actionsMenu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = null) }
            DropdownMenu(expanded = actionsMenu, onDismissRequest = { actionsMenu = false }) {
                fun pick(action: () -> Unit) {
                    actionsMenu = false
                    action()
                }
                MenuAction(R.string.select_all, Icons.Outlined.SelectAll) {
                    pick { state.selected = shown.map { joinPath(state.path, it.name) }.toSet() }
                }
                if (state.selected.size == 1) {
                    MenuAction(R.string.rename, Icons.Outlined.DriveFileRenameOutline) {
                        pick {
                            state.selectedPaths().firstOrNull()?.let {
                                state.ask = Ask.Rename(it.substringAfterLast('/'))
                            }
                        }
                    }
                }
                MenuAction(R.string.copy, Icons.Outlined.ContentCopy) {
                    pick {
                        state.clipboard = state.selectedPaths() to false
                        state.selected = emptySet()
                    }
                }
                MenuAction(R.string.files_action_cut, Icons.Outlined.ContentCut) {
                    pick {
                        state.clipboard = state.selectedPaths() to true
                        state.selected = emptySet()
                    }
                }
                MenuAction(R.string.files_action_compress, Icons.Outlined.FolderZip) { pick(state::compressOrExtract) }
            }
        },
    )
}

@Composable
private fun MenuAction(@StringRes label: Int, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowseTopBar(state: FilesState, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.tab_files)) },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
        },
        actions = {
            state.clipboard?.let { (paths, cut) ->
                IconButton(onClick = { state.paste(paths, cut) }) {
                    Icon(
                        Icons.Outlined.ContentPaste,
                        contentDescription =
                            stringResource(
                                if (cut) R.string.files_action_paste_move else R.string.files_action_paste_copy
                            ),
                    )
                }
            }
            IconButton(onClick = { state.ask = Ask.Folder }) {
                Icon(
                    Icons.Outlined.CreateNewFolder,
                    contentDescription = stringResource(R.string.files_action_new_folder),
                )
            }
            SortMenu(state)
            IconButton(onClick = { state.version++ }) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.device_refresh),
                )
            }
        },
    )
}

@Composable
private fun SortMenu(state: FilesState) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(
            Icons.Outlined.Sort,
            contentDescription = stringResource(R.string.sort),
        )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        fun pick(action: () -> Unit) {
            action()
            open = false
        }
        Sort.entries.forEach { option ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            when (option) {
                                Sort.NAME -> R.string.files_sort_name
                                Sort.SIZE -> R.string.files_sort_size
                                Sort.MODIFIED -> R.string.files_sort_modified
                            }
                        )
                    )
                },
                onClick = { pick { state.sort = option } },
            )
        }
        DropdownMenuItem(
            text = {
                Text(
                    stringResource(
                        if (state.descending) R.string.files_sort_ascending else R.string.files_sort_descending
                    )
                )
            },
            onClick = { pick { state.descending = !state.descending } },
        )
        DropdownMenuItem(
            text = {
                Text(stringResource(if (state.showHidden) R.string.files_hide_hidden else R.string.files_show_hidden))
            },
            onClick = { pick { state.showHidden = !state.showHidden } },
        )
    }
}

@Composable
private fun FilesDialogs(state: FilesState) {
    state.preview?.let { shown ->
        PreviewDialog(
            preview = shown,
            onDismiss = { state.preview = null },
            onLoaded = { loaded -> state.preview = loaded },
        )
    }

    state.progress?.let { running ->
        ProgressDialog(progress = running, onCancel = { state.cancelling.set(true) })
    }

    state.ask?.let { question ->
        NameDialog(
            ask = question,
            onDismiss = { state.ask = null },
            onConfirm = { name -> state.answer(question, name) },
        )
    }

    if (state.confirmingDelete) {
        AppAlertDialog(
            onDismissRequest = { state.confirmingDelete = false },
            title = {
                Text(
                    pluralStringResource(R.plurals.files_dialog_delete_title, state.selected.size, state.selected.size)
                )
            },
            text = { Text(stringResource(R.string.files_dialog_delete_message)) },
            confirmButton = {
                PillButton(onClick = state::deleteSelected) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { state.confirmingDelete = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

/** One row: the mark for what it is, what it is called, and what is worth knowing about it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    icon: ImageVector,
    name: String,
    detail: String?,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    SegmentedCard(
        // A selected row tints its card, so a multi-select pass reads at a glance instead of
        // needing the checkbox to be spotted on every row.
        color =
            if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
    ) {
        SegmentedListItem(
            modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
            focusableOnTelevision = false,
            headlineContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                if (detail != null) {
                    Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            leadingContent = { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
            trailingContent = {
                if (selecting) {
                    Checkbox(checked = selected, onCheckedChange = null)
                }
            },
            centerSlots = true,
        )
    }
}

/**
 * A place to start from.
 *
 * The chips the app's lists use carry a count of what they hold, which is the wrong shape here - a folder's size is not
 * known until it is listed, and a chip reading "0" beside "Internal" says something untrue about it.
 */
@Composable
private fun RootChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier =
            Modifier.height(34.dp).clip(MaterialTheme.shapes.large).selectable(selected = selected, onClick = onClick),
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
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                color =
                    if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

/** What an operation is doing, with the one thing a long operation has to offer: stopping it. */
@Composable
private fun ProgressDialog(progress: FileOperations.Progress, onCancel: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                stringResource(
                    when (progress.stage) {
                        FileOperations.Stage.COPYING -> R.string.files_working_copying
                        FileOperations.Stage.MOVING -> R.string.files_working_moving
                        FileOperations.Stage.DELETING -> R.string.files_working_deleting
                        FileOperations.Stage.COMPRESSING -> R.string.files_working_compressing
                        FileOperations.Stage.EXTRACTING -> R.string.files_working_extracting
                    }
                )
            )
        },
        text = {
            Column {
                Text(progress.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(12.dp))
                val fraction = progress.fraction
                if (fraction == null) {
                    // Nothing knows the total yet: the walk that counts the work is itself the
                    // first part of the work, and a bar at zero would say it had not started.
                    LoadingIndicator()
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                }
            }
        },
        confirmButton = {
            PillButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/** A name to type: the three operations that need one, and nothing else about them. */
@Composable
private fun NameDialog(ask: Ask, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember(ask) { mutableStateOf(ask.initial) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ask.title)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(R.string.name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            PillButton(onClick = { onConfirm(value) }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/**
 * Hands the file to another app.
 *
 * The uri points at this app's own provider, and the flag is what lets the receiving app read through it - the grant is
 * scoped to the uri and lasts as long as the intent, so nothing is exposed to anybody the user did not just hand a file
 * to.
 *
 * Returns whether anything took it, so the caller can fall back to showing the file.
 */
internal fun openFileWith(context: Context, path: String, name: String): Boolean {
    val uri =
        Uri.Builder()
            .scheme("content")
            // The authority as it is now: the rename rewrites the manifest's authorities to the new
            // package, so a URI built from the build-time id addresses a provider that is not there.
            .authority("${context.packageName}.files")
            .path(path)
            .build()

    val intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeOf(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    return runCatching { context.startActivity(intent) }.isSuccess
}

/**
 * Reads the start of a file for the preview dialog.
 *
 * Off the main thread and capped, because this is a path the app has no idea about: a directory entry saying 40 GB is a
 * real thing in `/proc` and reading it would be the end of the app.
 */
// The service relays whatever its side of the binder threw, so any exception is the file being unreadable.
@Suppress("TooGenericExceptionCaught")
private fun loadPreview(path: String): Preview =
    try {
        ParcelFileDescriptor.AutoCloseInputStream(PrivilegedFiles.openRead(path)).use { input -> readHead(input, path) }
    } catch (e: Exception) {
        Diag.info(TAG, "no preview of $path", e)
        Preview.Unreadable(path)
    }

/** The first [PREVIEW_LIMIT] bytes, or fewer if that is all there is. */
private fun readHead(input: java.io.InputStream, path: String): Preview {
    val buffer = ByteArray(PREVIEW_LIMIT)
    var filled = 0
    while (filled < buffer.size) {
        val read = input.read(buffer, filled, buffer.size - filled)
        if (read <= 0) break
        filled += read
    }

    val text = buffer.copyOf(filled).toString(Charsets.UTF_8)
    // A NUL is what tells a text file from a photo, and it is what every viewer uses.
    return if (text.contains('\u0000')) {
        Preview.NotText(path)
    } else {
        Preview.Shown(path, text, filled == PREVIEW_LIMIT)
    }
}

/**
 * What the preview dialog is showing, including the two states before there is anything to.
 *
 * The names avoid `Text`, which in this file would be the Material composable rather than the state: a state called
 * Text inside a @Composable reads as the thing that draws it.
 */
private sealed interface Preview {
    val path: String

    data class Loading(override val path: String) : Preview

    data class Shown(override val path: String, val text: String, val truncated: Boolean) : Preview

    data class NotText(override val path: String) : Preview

    data class Unreadable(override val path: String) : Preview
}

@Composable
private fun PreviewDialog(preview: Preview, onDismiss: () -> Unit, onLoaded: (Preview) -> Unit) {
    // The read belongs to the dialog that asked for it: it is the thing on screen while the file
    // is being opened, and the state it lands in - text, not text, unreadable - is its own to
    // show. Keyed by path, so opening a second file replaces the first rather than racing it.
    LaunchedEffect(preview.path) {
        if (preview !is Preview.Loading) return@LaunchedEffect
        onLoaded(withContext(Dispatchers.IO) { loadPreview(preview.path) })
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                preview.path.substringAfterLast('/'),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            when (preview) {
                is Preview.Loading -> LoadingIndicator()

                is Preview.Shown ->
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            text = preview.text,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (preview.truncated) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.files_preview_truncated),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                is Preview.NotText -> Text(stringResource(R.string.files_preview_binary))

                is Preview.Unreadable -> Text(stringResource(R.string.files_preview_failed))
            }
        },
        confirmButton = {
            PillButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

/** A place to start from, which is most of what a file browser's roots are for. */
private data class Root(val path: String, val label: Int)

// The shell's own view of shared storage, which is /sdcard whichever path the app's side would use.
@Suppress("SdCardPath") private const val INTERNAL = "/sdcard"

@Suppress("SdCardPath")
private val Roots =
    listOf(
        Root(INTERNAL, R.string.files_root_internal),
        Root("/sdcard/Android/data", R.string.data),
        Root("/sdcard/Android/obb", R.string.files_root_app_obb),
        // Where the shell itself keeps things, and where every instruction that starts a daemon or
        // pushes a binary into place points: somewhere an app can neither read nor write.
        Root("/data/local/tmp", R.string.files_root_tmp),
        Root("/system", R.string.system),
        Root("/", R.string.files_root_root),
    )

/** How much of a file the preview reads. Enough for a config, a log tail or a script. */
private const val PREVIEW_LIMIT = 64 * 1024

internal fun joinPath(parent: String, name: String): String =
    if (parent.endsWith("/")) parent + name else "$parent/$name"

internal fun toggledIn(selection: Set<String>, path: String): Set<String> =
    if (path in selection) selection - path else selection + path

/** What to call a new zip: one item's name, or the count when several were picked. */
internal fun defaultArchiveName(paths: List<String>): String =
    when {
        paths.isEmpty() -> "archive"
        paths.size == 1 -> paths.first().substringAfterLast('/')
        else -> "${paths.size} items"
    }

internal fun ensureZipSuffix(name: String): String = if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"

/** Size and date on one line: the two things that decide whether a file is the one you want. */
private fun detail(entry: PrivilegedFiles.Entry): String {
    val date = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.modified))
    return "${sizeText(entry.size)} · $date"
}

/** Sizes as a person reads them, because a byte count in a list is a number nobody parses. */
private fun sizeText(bytes: Long): String {
    val (unit, scale) = SizeUnits.firstOrNull { (_, scale) -> bytes >= scale } ?: return "$bytes B"
    return String.format(Locale.US, "%.1f %s", bytes / scale.toDouble(), unit)
}

private const val KIB = 1024L

/** The units a size is written in, largest first. */
private val SizeUnits = listOf("GB" to KIB * KIB * KIB, "MB" to KIB * KIB, "KB" to KIB)

/** What this screen's failures are filed under in the on-device log. */
private const val TAG = "FilesScreen"
