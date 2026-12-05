@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.shell.LibraryCommand
import moe.shizuku.manager.shell.ShellBookmarks
import moe.shizuku.manager.shell.ShellCommands
import moe.shizuku.manager.shell.ShellContinuity
import moe.shizuku.manager.shell.ShellHistory
import moe.shizuku.manager.shell.ShellHostCommands
import moe.shizuku.manager.shell.ShellLine
import moe.shizuku.manager.shell.ShellOutput
import moe.shizuku.manager.shell.ShellSession
import moe.shizuku.manager.shell.ShellSuggestion
import moe.shizuku.manager.shell.ShellSuggestions
import moe.shizuku.manager.shell.SuggestionSource
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku

/** How much scrollback to keep. A command like `logcat` would otherwise grow without end. */
private const val MAX_LINES = 2000

/** How many characters of the working directory the path line shows. */
private const val CWD_SHOWN = 24

/** How long the offer to put a deleted bookmark back stays up. */
private const val UNDO_WINDOW_MS = 8000L

/**
 * One of the commands the shell offers, which are the ones the manager already runs itself.
 *
 * [insertOnly] is the split that matters: something that only reads the device can be run by a tap, and something that
 * changes it cannot `pm grant` needs a package and a permission, and a chip that fired it half-written would be a trap.
 * Those write their command into the input instead, so what runs is what you can read.
 */
private data class QuickCommand(
    @param:StringRes val label: Int,
    val command: String,
    val insertOnly: Boolean = false,
    /**
     * Whether a package alone finishes the command. Nothing here is complete on a package except force stop: the rest
     * take an argument after it, and the space left behind is where that argument goes.
     */
    val needsArgument: Boolean = true,
)

private val QUICK =
    listOf(
        QuickCommand(R.string.battery, "dumpsys battery"),
        QuickCommand(R.string.storage, "df -h /data /sdcard"),
        QuickCommand(R.string.device, "getprop ro.product.model; getprop ro.build.version.release"),
        QuickCommand(R.string.shell_quick_apps, "pm list packages -3 | sort"),
        QuickCommand(R.string.grant_permission, "pm grant ", insertOnly = true),
        QuickCommand(R.string.revoke_permission, "pm revoke ", insertOnly = true),
        QuickCommand(R.string.shell_quick_app_ops, "cmd appops set ", insertOnly = true),
        QuickCommand(R.string.force_stop, "am force-stop ", insertOnly = true, needsArgument = false),
    )

/**
 * What the shell screen holds, and the things it does with it.
 *
 * The session, the output and the channel it arrives on are [ShellContinuity]'s and outlive the screen; this is the
 * rest, which lives as long as the screen does. Coroutines run in the screen's [scope].
 */
private class ShellState(
    private val context: Context,
    private val scope: CoroutineScope,
    fieldState: MutableState<TextFieldValue>,
) {
    val session = ShellContinuity.session
    val lines = ShellContinuity.lines
    // The command runs off the main thread and writes here; the UI drains it on the main
    // one, which is why streaming output does not need a recomposition per line.
    val incoming = ShellContinuity.incoming

    // A TextFieldValue rather than a plain String, for one reason: a chip that fills the
    // input has to leave the caret at the end of what it wrote. With a String the caret
    // stayed where it was at the start of an empty field so the rest of the command was
    // typed in front of the template ("com.foo pm grant").
    var field by fieldState
    var running by mutableStateOf(false)
    var cwd by mutableStateOf(session.cwd)
    // A chip that fills the input leaves the cursor in it, so the command can be finished
    // without reaching for the field again.
    val focus = FocusRequester()
    // A chip that needs an app to act on asks for one, rather than handing over a template
    // with a hole where the package goes.
    var pickFor by mutableStateOf<QuickCommand?>(null)

    /** Whether the list of what has been run is open. */
    var historyOpen by mutableStateOf(false)

    // Commands worth keeping: the ones that took a while to work out. Read once per screen.
    var bookmarks by mutableStateOf(ShellBookmarks.load(context))
    var sheetOpen by mutableStateOf(false)
    var naming by mutableStateOf<NameRequest?>(null)
    var sortByName by mutableStateOf(false)
    val feedback = SnackbarHostState()
    // Deleting happens in the sheet, and a snackbar lives behind a modal sheet rather than over
    // it, so the offer to undo is made where the deletion was: in the sheet's own header, for
    // as long as the undo is useful.
    var undoable by mutableStateOf<ShellBookmarks.Bookmark?>(null)

    // The library, and the command being filled in from it. A command with placeholders is
    // asked about before it is put in the input, so what is filled in is a whole command.
    var libraryOpen by mutableStateOf(false)
    var libraryQuery by mutableStateOf("")
    var pending by mutableStateOf<LibraryCommand?>(null)
    var values by mutableStateOf<Map<String, String>>(emptyMap())
    var packageFor by mutableStateOf<String?>(null)

    // Finding one line in a few thousand. The rows are kept and the matches marked rather than
    // filtered: in a dump, the line above the answer is usually part of the answer.
    var searching by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var matchAt by mutableIntStateOf(0)
    var menuOpen by mutableStateOf(false)
    var expanded by mutableStateOf(false)
    // Opening the search puts the caret in it, because a search box that has to be tapped
    // after being opened is a search box with a step missing.
    val searchFocus = FocusRequester()

    // Read once, and shared: the suggestions offer these apps and their permissions, and the
    // picker is the same list in a dialog.
    var installed by mutableStateOf<List<PackageInfo>>(emptyList())
    var uid by mutableIntStateOf(-1)
    // What has been run, newest first, kept in the app's preferences: the arrows above the
    // input walk it and the history sheet lists the same list, so a command survives leaving
    // the screen.
    var history by mutableStateOf(ShellHistory.load(context))
    var historyIndex by mutableIntStateOf(-1)

    fun feed(line: ShellLine) {
        incoming.trySend(line)
    }

    fun notify(@StringRes message: Int) {
        scope.launch { feedback.showSnackbar(context.getString(message)) }
    }

    /**
     * Runs one line of input, or handles the two commands that are this side's business: `cd`, which the shell resolves
     * for us, and `export`, which has nothing to live in.
     */
    fun submit(raw: String) {
        // `adb shell ls` is what a computer types, and it arrives here out of habit. The
        // prefix is dropped and said out loud, because a command that ran somewhere other
        // than where it looks like it ran is worth one line of honesty.
        val inner = ShellSuggestions.withoutAdbPrefix(raw)
        val command = unquoted((inner ?: raw).trim())
        if (command.isEmpty() || running) return

        field = TextFieldValue("")
        // `clear` is this screen's own command, and it runs before the echo so the echo goes
        // with it: a shell with no terminal would instead paint a screen it does not have and
        // hand back the escape codes for it.
        if (command == "clear") {
            lines.clear()
        } else {
            if (inner != null)
                feed(ShellLine(context.getString(R.string.shell_adb_prefix_dropped), ShellLine.Kind.INFO))
            feed(ShellLine("$cwd $ $command", ShellLine.Kind.COMMAND))
            history = ShellHistory.record(context, command)
            historyIndex = -1
            dispatch(command)
        }
    }

    private fun dispatch(command: String) {
        // The computer's half of adb, answered here for the same reason as `exit`: "not found"
        // from a shell that never had these commands explains nothing, and this is the one
        // mistake somebody used to a computer makes first.
        val hostHint = ShellHostCommands.hintFor(command)
        when {
            session.isPlainCd(command) -> changeDirectory(session.cdTarget(command))
            session.export(command) ->
                feed(ShellLine("exported ${command.trim().removePrefix("export").trim()}", ShellLine.Kind.INFO))
            // One more that the shell cannot answer for itself: `exit` would exit a shell that does
            // not outlive the command anyway.
            command == "exit" -> feed(ShellLine(context.getString(R.string.shell_exit_note), ShellLine.Kind.INFO))
            hostHint != null -> feed(ShellLine(context.getString(hostHint).stripHtmlTags(), ShellLine.Kind.INFO))
            else -> run(command)
        }
    }

    private fun changeDirectory(target: String) {
        running = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { session.cd(target) }.getOrDefault(false) }
            if (!ok) feed(ShellLine("cd: no such directory: $target", ShellLine.Kind.ERROR))
            cwd = session.cwd
            running = false
        }
    }

    private fun run(command: String) {
        running = true
        scope.launch {
            val code = withContext(Dispatchers.IO) { runCatching { session.run(command, ::feed) }.getOrDefault(-1) }
            if (code != 0) feed(ShellLine("exit $code", ShellLine.Kind.EXIT))
            running = false
        }
    }

    /** Puts a whole command in the input, with the caret after it, ready to run or edit. */
    fun fill(text: String) {
        field = TextFieldValue(text, TextRange(text.length))
        focus.requestFocus()
    }

    /**
     * Fills the input from a chip and a picked package: the template, the package, and the space the next argument goes
     * in, with the caret after it.
     */
    fun fillFromChip(quick: QuickCommand, packageName: String) {
        fill(
            buildString {
                append(quick.command)
                append(packageName)
                if (quick.needsArgument) append(' ')
            }
        )
    }

    /**
     * Puts whatever is on the clipboard in the input.
     *
     * The clipboard is read on the tap rather than watched, so the button never reports the state of something else,
     * and a multi-line copy is joined: a shell runs one line, and pasting three lines into the field would only look
     * like three commands.
     */
    fun pasteFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text =
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()

        if (text.isNullOrEmpty()) {
            notify(R.string.shell_paste_empty)
            return
        }

        val single = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        fill(single)
    }

    fun name(request: NameRequest, name: String) {
        when (request) {
            is NameRequest.Rename -> {
                // No notice for this one: the name changes in the list in front of you.
                ShellBookmarks.rename(context, request.bookmark.id, name)
                bookmarks = ShellBookmarks.load(context)
            }

            is NameRequest.Save -> saveBookmark(request.command, name)
        }
        naming = null
    }

    private fun saveBookmark(command: String, name: String) {
        if (command.isBlank()) return
        bookmarks = listOf(ShellBookmarks.add(context, name, command)) + bookmarks
        notify(R.string.saved)
    }

    /**
     * Removing one offers to put it back, the way the rest of the app treats a destructive tap: a name worth keeping is
     * usually a command worth keeping, and a mis-tap should cost one more tap rather than the entry.
     */
    fun deleteBookmark(bookmark: ShellBookmarks.Bookmark) {
        bookmarks = bookmarks.filterNot { it.id == bookmark.id }
        ShellBookmarks.remove(context, bookmark.id)
        undoable = bookmark
    }

    fun recall(direction: Int) {
        if (history.isEmpty()) return

        // Newest first in the store: -1 walks back through what was run and +1 forward, and
        // walking past the newest is the blank input the walk started from.
        historyIndex = (historyIndex - direction).coerceIn(-1, history.size - 1)
        val recalled = if (historyIndex < 0) "" else history[historyIndex].command
        field = TextFieldValue(recalled, TextRange(recalled.length))
    }

    fun copy(clipboard: Clipboard, text: String) {
        scope.launch {
            notify(
                if (copyToClipboard(clipboard, text)) R.string.toast_copied_to_clipboard else R.string.shell_copy_failed
            )
        }
    }
}

/**
 * A command copied out of a guide often arrives wrapped in quotes, which the shell would otherwise hand to the command
 * as part of its first argument.
 */
internal fun unquoted(command: String): String {
    val quoted = command.length >= 2 && listOf("\"", "'").any { command.startsWith(it) && command.endsWith(it) }
    return if (quoted) command.substring(1, command.length - 1).trim() else command
}

/**
 * The shell, in the app rather than in a terminal app.
 *
 * Every command is its own process see [ShellSession] for why a real tty is not on offer here with the working
 * directory and anything exported to `export` carried from one to the next, so it reads like a session even though
 * nothing outlives a command. Commands run through Shizuku, as the uid the server runs as.
 */
@Composable
fun ShellScreen(bottomPadding: Dp = 0.dp, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val fieldState = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    // The session, the output and the channel it arrives on outlive this screen, because it is
    // opened from the Labs list rather than being a page: leaving it to check something and
    // coming back has to find what was run still there. See ShellContinuity.
    val state = remember { ShellState(context, scope, fieldState) }
    val listState = rememberLazyListState()
    val lines = state.lines

    LaunchedEffect(state.searching) { if (state.searching) runCatching { state.searchFocus.requestFocus() } }

    // Recomputed when the output grows or the query changes, and never per frame.
    val printed = remember(lines.size) { lines.map { it.text } }
    val matches = remember(lines.size, state.searchQuery) { ShellOutput.matchingLines(printed, state.searchQuery) }

    // Writing the output out, through the system file picker: no storage permission, and the
    // file lands where the user chose rather than somewhere only this app can reach.
    val saveOutput =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val saved =
                runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(printed.joinToString("\n").toByteArray())
                        }
                        true
                    }
                    .getOrDefault(false)
            state.notify(if (saved) R.string.saved else R.string.shell_output_save_failed)
        }

    val suggestions = remember(state.installed) { ShellSuggestions.from(context.packageManager, state.installed) }

    LaunchedEffect(Unit) {
        // The suggestions are about other apps, so this has to be the shell's list rather than
        // this app's: a permission held by a package the app cannot see is still a permission
        // worth completing.
        state.installed =
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION") InstalledPackages.all(context, PackageManager.GET_PERMISSIONS)
            }
        state.uid =
            withContext(Dispatchers.IO) {
                runCatching { if (Shizuku.pingBinder()) Shizuku.requireServer().uid else -1 }.getOrDefault(-1)
            }
        state.feed(ShellLine(resources.getString(R.string.shell_intro), ShellLine.Kind.INFO))
        // Where it opens is the shell's call: shared storage if the device has it, the tmp
        // directory otherwise. Either way it is only a starting point.
        state.cwd =
            withContext(Dispatchers.IO) {
                runCatching { state.session.openInPreferredDirectory() }.getOrDefault(state.session.cwd)
            }
    }

    // A search that counted the matches without going to them would be a riddle, so each step
    // through them is a scroll.
    LaunchedEffect(state.matchAt, matches) {
        matches.getOrNull(state.matchAt)?.let { listState.animateScrollToItem(it) }
    }

    LaunchedEffect(Unit) {
        for (line in state.incoming) {
            val atBottom = !listState.canScrollForward
            lines.add(line)
            if (lines.size > MAX_LINES) lines.removeRange(0, lines.size - MAX_LINES)
            // Follow the output unless the reader has scrolled back to read something.
            if (atBottom) listState.scrollToItem(lines.lastIndex)
        }
    }

    Column(
        modifier =
            Modifier.fillMaxSize()
                // The keyboard covers the input otherwise, and a shell without its input line is
                // just a log.
                .imePadding()
                // The input line is the last thing on this screen and the navigation bar floats
                // over the bottom of every page, so the page has to end above it: without this the
                // field and the Run button sit under the bar, which is the one control a shell
                // cannot do without.
                .padding(bottom = bottomPadding)
    ) {
        if (state.searching) {
            ShellSearchBar(state, matches)
        } else {
            ShellTopBar(state, printed, onBack, onSave = { saveOutput.launch(defaultFileName()) })
        }

        CwdLine(state.cwd)

        if (!ShizukuStateMachine.isRunning()) NeedsBackendNotice()

        OutputLog(state, listState, matches)

        // The tools give the log the whole screen when it is expanded: an output worth
        // searching is an output worth reading without a chip row in the way.
        if (!state.expanded) {
            ChipRow(state, suggestions)
            InputRow(state)
        }
    }

    ShellDialogs(state)
}

/**
 * The search takes the bar rather than a row of its own: the title says nothing while you are looking for a line, and
 * the space is worth more to the query.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellSearchBar(state: ShellState, matches: List<Int>) {
    TopAppBar(
        title = {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = {
                    state.searchQuery = it
                    state.matchAt = 0
                },
                modifier = Modifier.fillMaxWidth().focusRequester(state.searchFocus),
                placeholder = { Text(stringResource(R.string.shell_search_hint)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
            )
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(
                onClick = {
                    state.searching = false
                    state.searchQuery = ""
                }
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.shell_search_close),
                )
            }
        },
        actions = {
            if (state.searchQuery.isNotBlank()) {
                Text(
                    stringResource(
                        R.string.shell_search_position,
                        if (matches.isEmpty()) 0 else state.matchAt + 1,
                        matches.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = { state.matchAt = (state.matchAt - 1 + matches.size) % matches.size },
                    enabled = matches.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.shell_search_previous),
                    )
                }
                IconButton(
                    onClick = { state.matchAt = (state.matchAt + 1) % matches.size },
                    enabled = matches.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.shell_search_next),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTopBar(state: ShellState, printed: List<String>, onBack: (() -> Unit)?, onSave: () -> Unit) {
    val watch = LocalWatch.current
    TopAppBar(
        title = {
            Column {
                Text(
                    stringResource(R.string.shell),
                    style = if (watch) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = if (watch) 1 else Int.MAX_VALUE,
                    overflow = if (watch) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                Text(
                    text = backendStatus(state.uid, watch),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        windowInsets = watchTopAppBarInsets(),
        // An arrow only when this was opened from the Labs list, where the arrow is the way back.
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                    )
                }
            }
        },
        actions = {
            // Always offered, because the most common thing to do with a shell is run
            // something copied from somewhere else, and that is the first thing you
            // want on an empty screen as much as on a full one.
            IconButton(onClick = state::pasteFromClipboard) {
                Icon(
                    Icons.Filled.ContentPaste,
                    contentDescription = stringResource(R.string.shell_paste),
                )
            }
            if (!watch && state.field.text.isNotBlank()) {
                IconButton(onClick = { state.naming = NameRequest.Save(command = state.field.text.trim()) }) {
                    Icon(
                        Icons.Outlined.BookmarkAdd,
                        contentDescription = stringResource(R.string.shell_bookmark_save),
                    )
                }
            }
            if (state.lines.isNotEmpty()) {
                if (!watch) {
                    IconButton(onClick = { state.searching = true }) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = stringResource(R.string.shell_search),
                        )
                    }
                }
                // The rest are used often enough to keep, and rare enough not to hold a
                // place in the bar on a screen where the log wants the room.
                IconButton(onClick = { state.menuOpen = true }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.shell_more),
                    )
                }
                OutputMenu(state, printed, onSave)
            }
        },
    )
}

@Composable
private fun backendStatus(uid: Int, watch: Boolean): String =
    if (uid >= 0) {
        stringResource(
            if (watch) R.string.shell_backend_shizuku_status_short else R.string.shell_backend_shizuku_status,
            uid,
        )
    } else {
        stringResource(if (watch) R.string.shell_backend_offline_short else R.string.shell_backend_offline)
    }

@Composable
private fun OutputMenu(state: ShellState, printed: List<String>, onSave: () -> Unit) {
    val clipboard = LocalClipboard.current
    DropdownMenu(
        expanded = state.menuOpen,
        onDismissRequest = { state.menuOpen = false },
    ) {
        if (LocalWatch.current) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shell_search)) },
                onClick = {
                    state.menuOpen = false
                    state.searching = true
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.copy)) },
            onClick = {
                state.menuOpen = false
                val text = ShellOutput.clipboardText(printed)
                if (text == null) {
                    state.notify(R.string.shell_copy_too_large)
                } else {
                    state.copy(clipboard, text)
                }
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.save)) },
            onClick = {
                state.menuOpen = false
                onSave()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(if (state.expanded) R.string.shell_collapse else R.string.shell_expand)) },
            onClick = {
                state.menuOpen = false
                state.expanded = !state.expanded
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.clear)) },
            onClick = {
                state.menuOpen = false
                state.lines.clear()
            },
        )
    }
}

// The clipboard is another process, and a clip it refuses (too large for the binder, or no
// longer allowed) arrives as whatever that call threw.
@Suppress("TooGenericExceptionCaught")
internal suspend fun copyToClipboard(clipboard: Clipboard, text: String): Boolean =
    try {
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("plain text", text)))
        true
    } catch (e: Exception) {
        Log.w(AppConstants.TAG, "Could not copy the shell output", e)
        false
    }

@Composable
private fun CwdLine(cwd: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            // The tail is the part that says where you are, so a long path keeps its
            // end and loses its beginning rather than the other way round.
            text = if (cwd.length > CWD_SHOWN) "…" + cwd.takeLast(CWD_SHOWN - 1) else cwd,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun NeedsBackendNotice() {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                    RoundedCornerShape(12.dp),
                )
                .padding(16.dp)
    ) {
        Text(
            stringResource(R.string.shell_needs_a_backend),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.OutputLog(state: ShellState, listState: LazyListState, matches: List<Int>) {
    val scope = rememberCoroutineScope()
    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            itemsIndexed(state.lines, key = { _, line -> line.id }) { index, line ->
                // One container per line, because a selection that spans lazy items can
                // name a line the list has already dropped. Compose then looks that id up
                // in the current selectables and throws when it is gone. Within a line,
                // a word or the whole line is still selectable.
                SelectionContainer {
                    OutputLineText(
                        line = line,
                        query = if (state.searching) state.searchQuery else "",
                        current = matches.getOrNull(state.matchAt) == index,
                    )
                }
            }
        }
        // Only while the log has run on past what is on screen: a button in the corner
        // that is almost always doing nothing is a button that should not be there. New
        // output scrolls the log itself, so this is for coming back after reading back.
        if (listState.canScrollForward) {
            SmallFloatingActionButton(
                onClick = {
                    scope.launch {
                        if (state.lines.isNotEmpty()) listState.animateScrollToItem(state.lines.lastIndex)
                    }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) {
                Icon(
                    Icons.Rounded.KeyboardDoubleArrowDown,
                    contentDescription = stringResource(R.string.shell_jump_to_newest),
                )
            }
        }

        // At the bottom of the log rather than the screen: the input row and the keyboard
        // are both down there, and a message about a bookmark does not need to sit on them.
        SnackbarHost(
            hostState = state.feedback,
            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        )
    }
}

/**
 * One row with two jobs, at the same height either way so starting to type does not move the log under the reader's
 * eyes: the quick commands when nothing is typed, and suggestions for what is being typed once there is. The saved
 * commands lead the row in both a row that lost its way into them the moment something was typed would hide the very
 * command that was just saved.
 */
@Composable
private fun ChipRow(state: ShellState, suggestions: SuggestionSource) {
    val text = state.field.text
    Box(modifier = Modifier.fillMaxWidth().height(64.dp)) {
        val offered =
            remember(text, suggestions) {
                if (text.isBlank()) emptyList() else ShellSuggestions.forInput(text, suggestions)
            }
        LazyRow(
            // CenterStart, not CenterVertically: this is a Box, and the row should start at
            // the left edge while it is centred in the row's height.
            modifier = Modifier.align(Alignment.CenterStart),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ToolChip(R.string.history, Icons.Outlined.History, enabled = !state.running) {
                    state.historyOpen = true
                }
            }
            item {
                ToolChip(R.string.saved, Icons.Outlined.BookmarkBorder, enabled = !state.running) {
                    state.sheetOpen = true
                }
            }
            item {
                ToolChip(R.string.shell_library, Icons.Outlined.LibraryBooks, enabled = !state.running) {
                    state.libraryOpen = true
                }
            }
            if (text.isBlank()) {
                items(QUICK) { quick ->
                    AssistChip(
                        onClick = { if (quick.insertOnly) state.pickFor = quick else state.submit(quick.command) },
                        enabled = !state.running,
                        label = { Text(stringResource(quick.label)) },
                    )
                }
            } else {
                items(offered) { suggestion ->
                    SuggestionCard(
                        suggestion = suggestion,
                        onClick = { state.fill(ShellSuggestions.insertInto(text, suggestion.insert)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolChip(@StringRes label: Int, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        label = { Text(stringResource(label)) },
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
    )
}

@Composable
private fun InputRow(state: ShellState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.field,
            onValueChange = { state.field = it },
            modifier = Modifier.weight(1f).focusRequester(state.focus),
            placeholder = { Text(stringResource(R.string.shell_input_hint)) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { state.submit(state.field.text) }),
            colors =
                OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                ),
        )
        IconButton(onClick = { state.recall(-1) }, enabled = state.history.isNotEmpty()) {
            Icon(
                Icons.Filled.KeyboardArrowUp,
                contentDescription = stringResource(R.string.shell_history_previous),
            )
        }
        IconButton(onClick = { state.recall(1) }, enabled = state.history.isNotEmpty()) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.shell_history_next),
            )
        }
        if (state.running) {
            IconButton(onClick = { state.session.stop() }) {
                Icon(
                    Icons.Filled.Stop,
                    contentDescription = stringResource(R.string.stop),
                )
            }
        } else {
            IconButton(onClick = { state.submit(state.field.text) }, enabled = state.field.text.isNotBlank()) {
                Icon(
                    Icons.Filled.Send,
                    contentDescription = stringResource(R.string.run),
                )
            }
        }
    }
}

@Composable
private fun ShellDialogs(state: ShellState) {
    val context = LocalContext.current

    state.naming?.let { request ->
        NameDialog(
            title =
                stringResource(if (request is NameRequest.Rename) R.string.rename else R.string.shell_bookmark_save),
            initial = request.initialName(),
            onDismiss = { state.naming = null },
            onConfirm = { name -> state.name(request, name) },
        )
    }

    if (state.historyOpen) {
        ShellHistorySheet(
            entries = state.history,
            onFill = { command ->
                state.historyOpen = false
                state.fill(command)
            },
            onRun = { command ->
                state.historyOpen = false
                state.submit(command)
            },
            onForget = { command -> state.history = ShellHistory.forget(context, command) },
            onClear = { state.history = ShellHistory.clear(context) },
            onDismiss = { state.historyOpen = false },
        )
    }

    if (state.libraryOpen) {
        LibrarySheet(
            query = state.libraryQuery,
            onQueryChange = { state.libraryQuery = it },
            onDismiss = { state.libraryOpen = false },
            onPick = { entry ->
                state.libraryOpen = false
                if (ShellCommands.variablesOf(entry.command).isEmpty()) {
                    state.fill(entry.command)
                } else {
                    // The sheet goes first so the dialog is not stacked behind it.
                    state.pending = entry
                    state.values = emptyMap()
                }
            },
        )
    }

    state.pending?.let { entry ->
        VariablesDialog(
            command = entry.command,
            values = state.values,
            onValueChange = { name, value -> state.values += (name to value) },
            onPickPackage = { name -> state.packageFor = name },
            onDismiss = {
                state.pending = null
                state.values = emptyMap()
            },
            onConfirm = {
                state.fill(ShellCommands.filled(entry.command, state.values))
                state.pending = null
                state.values = emptyMap()
            },
        )
    }

    state.packageFor?.let { name ->
        PackagePickerDialog(
            title = stringResource(R.string.shell_variables_pick_app),
            installed = state.installed,
            onDismiss = { state.packageFor = null },
        ) { packageName ->
            state.values += (name to packageName)
            state.packageFor = null
        }
    }

    if (state.sheetOpen) BookmarksSheet(state)

    state.pickFor?.let { quick ->
        PackagePickerDialog(
            title = stringResource(quick.label),
            installed = state.installed,
            onDismiss = { state.pickFor = null },
        ) { packageName ->
            state.pickFor = null
            state.fillFromChip(quick, packageName)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookmarksSheet(state: ShellState) {
    ModalBottomSheet(onDismissRequest = { state.sheetOpen = false }) {
        val bookmarks = state.bookmarks
        val ordered =
            if (state.sortByName) {
                bookmarks.sortedBy { it.name.lowercase() }
            } else {
                bookmarks.sortedByDescending { it.addedAt }
            }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.saved),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (bookmarks.size > 1) {
                PillButtonQuiet(onClick = { state.sortByName = !state.sortByName }) {
                    Text(stringResource(if (state.sortByName) R.string.name else R.string.shell_bookmark_sort_newest))
                }
            }
        }

        // The undo offer, in the sheet rather than in a snackbar: a snackbar is behind a
        // modal sheet, which is exactly where nobody would see it.
        state.undoable?.let { deleted -> UndoRow(state, deleted) }

        if (ordered.isEmpty()) {
            Text(
                stringResource(R.string.shell_bookmark_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(ordered, key = { it.id }) { bookmark -> BookmarkRow(state, bookmark) }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun UndoRow(state: ShellState, deleted: ShellBookmarks.Bookmark) {
    val context = LocalContext.current
    LaunchedEffect(deleted.id) {
        delay(UNDO_WINDOW_MS)
        if (state.undoable?.id == deleted.id) state.undoable = null
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.log_session_deleted, deleted.name),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        PillButtonQuiet(
            onClick = {
                ShellBookmarks.restore(context, deleted)
                state.bookmarks = ShellBookmarks.load(context)
                state.undoable = null
            }
        ) {
            Text(stringResource(R.string.action_undo))
        }
    }
}

@Composable
private fun BookmarkRow(state: ShellState, bookmark: ShellBookmarks.Bookmark) {
    ListItem(
        // The row fills the input rather than running it. A saved command is
        // one that changes something often enough to have been worth saving,
        // so it is put where it can be read and run deliberately; the play
        // button beside it is for when it is already known to be right.
        modifier =
            Modifier.clickable {
                state.fill(bookmark.command)
                state.sheetOpen = false
            },
        headlineContent = { Text(bookmark.name) },
        supportingContent = {
            Text(
                bookmark.command,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row {
                IconButton(
                    onClick = {
                        state.sheetOpen = false
                        state.submit(bookmark.command)
                    }
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.run),
                    )
                }
                IconButton(onClick = { state.naming = NameRequest.Rename(bookmark) }) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.rename),
                    )
                }
                IconButton(onClick = { state.deleteBookmark(bookmark) }) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.delete),
                    )
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A name for a saved output that sorts by when it was taken and says what made it. */
private fun defaultFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    return "shell-$stamp.txt"
}

/**
 * One line of output, with the matches in the current search marked.
 *
 * The line holding the match being looked at is marked more strongly than the rest, so the counter in the bar and the
 * place on screen are the same thing.
 */
@Composable
private fun OutputLineText(line: ShellLine, query: String, current: Boolean) {
    val colour =
        when (line.kind) {
            ShellLine.Kind.COMMAND -> MaterialTheme.colorScheme.primary
            ShellLine.Kind.ERROR -> MaterialTheme.colorScheme.error
            ShellLine.Kind.EXIT -> MaterialTheme.colorScheme.error
            ShellLine.Kind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
            ShellLine.Kind.OUTPUT -> MaterialTheme.colorScheme.onSurface
        }

    if (query.isBlank()) {
        Text(
            text = line.text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = colour,
        )
        return
    }

    val mark =
        if (current) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.primaryContainer
        }
    val onMark =
        if (current) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        }

    val marked = buildAnnotatedString {
        var cursor = 0
        ShellOutput.matchRangesOf(line.text, query).forEach { range ->
            if (range.first > cursor) append(line.text.substring(cursor, range.first))
            withStyle(SpanStyle(background = mark, color = onMark)) {
                append(line.text.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
        if (cursor < line.text.length) append(line.text.substring(cursor))
    }

    Text(
        text = marked,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = colour,
    )
}

/**
 * One suggestion, as a small card: what tapping it writes, and what it is. The second line is what makes it usable
 * `Greenify` and `com.oasisfeng.greenify` are the same thing only once you have seen both, and `CAMERA` is only the end
 * of a permission nobody types out in full.
 */
@Composable
private fun SuggestionCard(suggestion: ShellSuggestion, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.widthIn(min = 148.dp, max = 288.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                suggestion.label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                suggestion.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What the name dialog is for: a command being saved, or a bookmark being renamed. */
private sealed interface NameRequest {
    /** What the field starts with. */
    fun initialName(): String

    class Save(val command: String) : NameRequest {
        override fun initialName() = command.substringBefore(' ')
    }

    class Rename(val bookmark: ShellBookmarks.Bookmark) : NameRequest {
        override fun initialName() = bookmark.name
    }
}

/** Asks what to call a command, for saving it or renaming it. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            PillButton(onClick = { onConfirm(name) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/**
 * The app a chip is about to act on.
 *
 * Read straight from the local package manager, so it needs no server and lists what is installed rather than what has
 * asked Shizuku for anything. Search is by label or package name, which is why it sits above a list of every app on the
 * device.
 */
@Composable
private fun PackagePickerDialog(
    title: String,
    installed: List<PackageInfo>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val pm = context.packageManager
    var query by remember { mutableStateOf("") }
    val loading = installed.isEmpty()
    val apps = remember(installed) { installed.sortedBy { appLabel(pm, it).lowercase() } }

    val shown =
        remember(apps, query) {
            val q = query.trim()
            if (q.isEmpty()) {
                apps
            } else {
                apps.filter {
                    appLabel(pm, it).contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
                }
            }
        }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search_apps)) },
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
                when {
                    loading ->
                        Box(
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingIndicator()
                        }

                    shown.isEmpty() ->
                        Text(
                            stringResource(R.string.apps_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )

                    else ->
                        LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                            items(shown, key = { it.rowKey() }) { pi ->
                                ListItem(
                                    modifier = Modifier.clickable { onPick(pi.packageName) },
                                    leadingContent = { AppIcon(pi) },
                                    headlineContent = { Text(appLabel(pm, pi)) },
                                    supportingContent = {
                                        Text(
                                            pi.packageName,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                )
                            }
                        }
                }
            }
        },
        // Picking an app is the whole answer, so there is nothing left to confirm.
        confirmButton = {},
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
