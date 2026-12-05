package moe.shizuku.manager.manage

import android.content.Context
import moe.shizuku.manager.utils.runShellCommand

/**
 * The app ops: one app's, read and set, and which apps have one denied.
 *
 * Everything here goes through `cmd appops`, and every write is read back, because the platform exits 0 for an op it
 * does not let anyone change.
 */
object AppOps {

    /**
     * Every op the platform reports for this app, with the ones this app can describe first.
     *
     * Not only the fourteen in [APP_OPS]: an op that is not curated still has to be seen and changed here (issue #147).
     * What the platform reports is the honest list: the shell prints every op the app has a mode for, which is the same
     * set `appops set` will accept, so it is read and shown whole. The curated ones keep their sentences; the rest are
     * named after the platform's own name for them.
     */
    internal fun readOps(context: Context, packageName: String): List<AppOp> {
        // `cmd appops` is the modern entry point; the old `appops` binary still answers on
        // a few releases where the cmd is unavailable.
        val modes =
            parseOpModes(runShellCommand("cmd appops get $packageName") ?: runShellCommand("appops get $packageName"))

        // The curated ones are always drawn, in the order they are written: an op the platform
        // did not print is shown in its default state rather than dropped, which is how this list
        // behaved before it followed the platform.
        val described = APP_OPS.map { choice ->
            AppOp(
                choice.name,
                context.getString(choice.label),
                context.getString(choice.note),
                modes[choice.name] ?: OpMode.DEFAULT,
            )
        }

        val describedNames = described.mapTo(HashSet()) { it.name }
        val rest =
            modes.entries
                .filterNot { it.key in describedNames }
                .sortedBy { it.key }
                .map { (name, mode) -> AppOp(name, prettyOpName(name), null, mode) }

        return described + rest
    }

    /**
     * The ops and modes in `appops get` output.
     *
     * Read from the shell's own answer rather than from a list kept here, because the set of ops belongs to the
     * platform and its vendor: MIUI and OnePlus add their own, and a list compiled into this app would be wrong on both
     * while looking complete. Lines are `OP: mode`, or `OP: mode; telemetry=...`, sometimes under a `Uid mode:` heading
     * that only marks the first line of that block.
     */
    internal fun parseOpModes(output: String?): LinkedHashMap<String, OpMode> {
        val modes = LinkedHashMap<String, OpMode>()
        output?.lineSequence()?.forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach

            // The op is the second-to-last field and the mode is the last, whichever shape the
            // line has; a mode carries a `;` tail when the platform adds timings to it.
            val fields = trimmed.split(':')
            if (fields.size < 2) return@forEach
            val op = fields[fields.size - 2].trim()
            if (!isOpName(op)) return@forEach

            modes[op] = OpMode.from(fields.last().trim().substringBefore(';').trim().substringBefore(' '))
        }
        return modes
    }

    /**
     * A name for an op this app does not describe, from the platform's own name for it.
     *
     * READ_HEART_RATE is a name, not a sentence: underscores become spaces and only the first word is capitalised, so
     * it reads as something in a list beside the described ones.
     */
    internal fun prettyOpName(name: String): String {
        if (!isOpName(name)) return name

        val words = name.split('_').filter { it.isNotEmpty() }
        if (words.isEmpty()) return name
        return words.joinToString(" ") { it.lowercase() }.replaceFirstChar { it.titlecase() }
    }

    /** The platform spells an op in capitals, digits and underscores. */
    private fun isOpName(text: String): Boolean =
        text.isNotEmpty() && text.all { it.isUpperCase() || it == '_' || it.isDigit() }

    /** The mode one op is in, or the default when it has never been set. */
    private fun readOp(packageName: String, op: String): OpMode {
        val output = runShellCommand("cmd appops get $packageName $op") ?: return OpMode.DEFAULT
        val line = output.lineSequence().lastOrNull { it.isNotBlank() } ?: return OpMode.DEFAULT
        val value = line.substringAfterLast(':').trim().substringBefore(';').trim().substringBefore(' ')
        return OpMode.from(value)
    }

    /**
     * Sets one app op, and only reports success if the op actually holds that value.
     *
     * The platform exits 0 for an op it does not let anyone change, so the exit code alone would report a change that
     * never happened. Reading the op back is the difference between a switch that works and one that lies.
     */
    fun setOp(packageName: String, op: String, mode: OpMode): Boolean {
        shellOk("cmd appops set $packageName $op ${mode.id}")
        return readOp(packageName, op) == mode
    }

    /** Sets [op] for one app to allowed or denied, and reports whether it took. */
    fun setOpBlocked(
        packageName: String,
        op: String,
        blocked: Boolean,
    ): Boolean = setOp(packageName, op, if (blocked) OpMode.DENY else OpMode.ALLOW)

    /**
     * The packages with [op] denied, in one command.
     *
     * Asked for the whole mode at once rather than one app at a time, because `cmd appops query-op` prints a package
     * name per line: one shell round trip answers for six hundred apps instead of six hundred of them.
     */
    private fun readOpDenied(op: String): Set<String> = parseOpDenied(runShellCommand("cmd appops query-op $op deny"))

    /**
     * The names `cmd appops query-op` printed, and only the ones that are names.
     *
     * A line that is not a package name is not a package. `query-op` is asked for an op by the name the framework gives
     * it, and a name this platform does not have makes the command print something else entirely - which the screen
     * then counted as one blocked app, with no row to show for it. A package name never contains a space and never
     * starts with a dash, so anything that does is the command talking rather than an app.
     */
    internal fun parseOpDenied(output: String?): Set<String> =
        output
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it.none { c -> c.isWhitespace() } && !it.startsWith("-") }
            ?.toSet() ?: emptySet()

    /**
     * The installed packages, by name, in one command.
     *
     * For the one thing a package name read out of an app op is not allowed to be: an app that is not on the device.
     * The op service keeps its records by uid and answers with names, and a record can outlive what it was made for -
     * an app that has been uninstalled, a name this platform has never had. Counting those is how a screen says "1
     * blocked" over an empty list, and how a tile grows a dot for a feature that is doing nothing at all.
     */
    private fun installedPackageNames(): Set<String> =
        runShellCommand("pm list packages")
            ?.lineSequence()
            ?.map { it.trim().removePrefix("package:") }
            ?.filter { it.isNotEmpty() }
            ?.toSet() ?: emptySet()

    /**
     * The packages with [op] denied, among those the device actually has.
     *
     * What every count of "blocked" in the UI is built from, so that the number and the list under it are the same
     * statement: an app that is not installed cannot be shown, cannot be unblocked from here, and is not something to
     * claim anything about.
     */
    fun readOpDeniedInstalled(op: String): Set<String> = readOpDenied(op) intersect installedPackageNames()
}
