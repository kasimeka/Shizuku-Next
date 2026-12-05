package moe.shizuku.manager.shell

import android.annotation.SuppressLint
import android.util.Log
import java.io.BufferedReader
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku

/** One line of output, and what it is. */
data class ShellLine(val text: String, val kind: Kind) {
    /**
     * Identifies this line in the transcript, so the list can keep a line's composition when older lines are dropped.
     * Data class equality stays about the text and kind.
     */
    val id: Long = nextId.getAndIncrement()

    enum class Kind {
        COMMAND,
        OUTPUT,
        ERROR,
        INFO,
        EXIT,
    }

    private companion object {
        val nextId = AtomicLong()
    }
}

/**
 * A shell that is not a terminal.
 *
 * There is no tty to be had from an app. kish allocates its pty on the server, and only when the caller's own stdin
 * already is one; an app has no terminal and cannot open `/dev/ptmx`, so anything that insists on a tty an interactive
 * `nano`, an ssh password prompt cannot be run from here. That is what kish is for.
 *
 * What is possible is one command at a time, and that is enough for most of it as long as the two things people notice
 * are carried: every command is prefixed with the session's working directory and the variables that have been
 * exported, so `cd` and `export` behave the way a session does even though each command is its own process.
 */
class ShellSession {

    /** Where the next command runs. Resolved by the shell, never by string arithmetic. */
    var cwd: String = DEFAULT_CWD
        private set

    private val exports = linkedMapOf<String, String>()

    /** The process a command is running in, so Stop has something to destroy. */
    @Volatile private var running: Process? = null

    fun stop() {
        runCatching { running?.destroy() }
    }

    /** The script handed to `sh`. */
    private fun script(command: String): String = buildString {
        exports.forEach { (name, value) ->
            append("export ").append(name).append('=').append(quote(value)).append('\n')
        }
        // A directory that has gone missing (an unmounted card, a path deleted behind the
        // session) must not swallow the command that was just typed: say so and run it where
        // the shell already is, rather than exiting and leaving a prompt that did nothing.
        append("cd ")
            .append(quote(cwd))
            .append(" 2>/dev/null || echo ")
            .append(quote("sh: cannot enter $cwd"))
            .append(" >&2\n")
        append(command)
    }

    /**
     * Runs [command] through the Shizuku server and streams its output to [sink].
     *
     * Blocking: callers run it off the main thread. Returns the exit code, or -1 when the command could not be run at
     * all (or was stopped).
     */
    // Shizuku.newProcess rethrows remote failures as RuntimeException, and any failure belongs
    // in the transcript rather than in a crash.
    @Suppress("TooGenericExceptionCaught")
    fun run(command: String, sink: (ShellLine) -> Unit): Int {
        if (!ShizukuStateMachine.isRunning()) {
            sink(ShellLine("Shizuku is not running.", ShellLine.Kind.ERROR))
            return -1
        }
        return try {
            val process = Shizuku.newProcess(listOf("sh", "-c", script(command)))

            running = process
            // Both streams are read on their own thread: a command that writes a lot would
            // otherwise block on a full pipe while the other stream is being read.
            val out = pump(process.inputStream.bufferedReader(), ShellLine.Kind.OUTPUT, sink)
            val err = pump(process.errorStream.bufferedReader(), ShellLine.Kind.ERROR, sink)

            val code = process.waitFor()
            out.join()
            err.join()
            // Stop removed the process underneath it, so there is no exit code to report.
            val stopped = runCatching { process.exitValue() }.isFailure
            runCatching { process.destroy() }
            running = null
            if (stopped) -1 else code
        } catch (e: Exception) {
            Log.w(AppConstants.TAG, "Shell command failed", e)
            sink(ShellLine(e.message ?: e.javaClass.simpleName, ShellLine.Kind.ERROR))
            running = null
            -1
        }
    }

    /**
     * The directory the session opens in.
     *
     * Shared storage when the device has it, because that is where files live that the rest of the phone can also see,
     * and `/data/local/tmp` otherwise which every device has and the shell can always write. This is only where
     * commands *start*: the shell runs as the uid Shizuku runs as, so `cd /system` or `cd /sdcard` are a `cd` away.
     *
     * Nothing of Shizuku's own is ever written there - not by this, not by the starter's log, not by anything else -
     * because a file named after this app in a directory every app can list is one of the things other apps look for to
     * decide a device runs Shizuku. What the user's own commands leave there is the user's doing.
     */
    // The path is resolved by the shell, as the shell user, not by this app.
    @SuppressLint("SdCardPath")
    fun openInPreferredDirectory(): String {
        if (ShizukuStateMachine.isRunning() && !cd("/sdcard")) cd(DEFAULT_CWD)
        return cwd
    }

    /** `cd`, resolved and verified by the shell itself so `..`, `~` and symlinks stay its business rather than ours. */
    fun cd(target: String): Boolean {
        val printed = StringBuilder()
        val code =
            run("cd $target && pwd") { line ->
                if (line.kind == ShellLine.Kind.OUTPUT) printed.append(line.text).append('\n')
            }
        val resolved = printed.toString().trim()
        if (code != 0 || resolved.isEmpty()) return false
        cwd = resolved
        return true
    }

    /**
     * True when [command] is a bare `cd` this side should handle.
     *
     * A compound command that merely contains one `cd /system && ls` is not: its `cd` belongs to that command's own
     * shell, and reading the whole line as a path is how the session once ended up in a directory called "/system &&
     * ls".
     */
    fun isPlainCd(command: String): Boolean = CD.matches(command)

    fun cdTarget(command: String): String =
        CD.matchEntire(command)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "/"

    /**
     * `export NAME=VALUE`, kept on this side rather than in a shell's memory, because no shell outlives the command
     * that would have held it.
     */
    fun export(assignment: String): Boolean {
        val match = EXPORT.matchEntire(assignment) ?: return false
        exports[match.groupValues[1]] = match.groupValues[2].trim().removeSurrounding("\"").removeSurrounding("'")
        return true
    }

    private fun pump(
        reader: BufferedReader,
        kind: ShellLine.Kind,
        sink: (ShellLine) -> Unit,
    ): Thread =
        Thread {
                try {
                    reader.useLines { lines -> lines.forEach { sink(ShellLine(it, kind)) } }
                } catch (e: IOException) {
                    // The stream ends when the process does, and when Stop destroys it.
                    if (BuildConfig.DEBUG) Log.d(AppConstants.TAG, "Shell stream ended: ${e.message}")
                }
            }
            .apply {
                isDaemon = true
                start()
            }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    companion object {
        /** A directory that exists on every device and needs no permission to enter. */
        private const val DEFAULT_CWD = "/data/local/tmp"

        private val EXPORT = Regex("""^\s*export\s+([A-Za-z_][A-Za-z0-9_]*)=(.*)$""")

        /** A bare `cd`, or `cd <one token with no shell syntax in it>`, and nothing else. */
        private val CD = Regex("""^\s*cd(?:\s+([^\s;&|<>()]+))?\s*$""")
    }
}
