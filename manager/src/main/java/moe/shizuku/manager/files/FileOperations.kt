package moe.shizuku.manager.files

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The things done *to* files, as opposed to with them.
 *
 * All of it runs here rather than in the service, which is a decision worth stating: the service hands over descriptors
 * and nothing else, so a copy is one process reading and writing through two of them. That is what makes progress and
 * cancelling possible at all - the app knows how far along it is because it is the one moving the bytes - where a copy
 * implemented in the service would be a blocking call with nothing to report until it finished.
 *
 * Every operation stops at the first thing it cannot do and says which. A half-finished copy or a zip missing its last
 * entry is worse than a failure, because a failure is a thing a person can see and do something about.
 */
object FileOperations {

    /** How much is moved between the two descriptors at a time. */
    private const val CHUNK_BYTES = 64 * 1024

    enum class Stage {
        COPYING,
        MOVING,
        DELETING,
        COMPRESSING,
        EXTRACTING,
    }

    /** How far along an operation is, in bytes where bytes are being moved and in files where not. */
    data class Progress(
        val stage: Stage,
        val name: String,
        val done: Long,
        val total: Long,
    ) {
        /** 0f..1f, or null where nothing knows the total - a delete, and a walk not yet finished. */
        val fraction: Float?
            get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }

    sealed interface Outcome {
        data object Done : Outcome

        data object Cancelled : Outcome

        data class Failed(val message: String) : Outcome
    }

    suspend fun copy(
        paths: List<String>,
        into: String,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome =
        run("copy") {
            val jobs = plan(paths, into)
            val transfer =
                Transfer(Stage.COPYING, jobs.sumOf { (from, _) -> weigh(from, cancelled) }, onProgress, cancelled)
            var moved = 0L
            for ((from, to) in jobs) {
                if (cancelled()) return@run Outcome.Cancelled
                moved += transfer.copy(from, to, moved) ?: return@run Outcome.Cancelled
            }
            Outcome.Done
        }

    /**
     * Moves, by renaming where it can.
     *
     * A rename is instant and a copy is not, and the only thing that tells them apart is the filesystem: the service is
     * asked first, and only when it says no does the slow path run.
     */
    suspend fun move(
        paths: List<String>,
        into: String,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome =
        run("move") {
            val jobs = plan(paths, into)
            val total = jobs.sumOf { (from, _) -> weigh(from, cancelled) }
            val transfer = Transfer(Stage.MOVING, total, onProgress, cancelled)
            var moved = 0L

            for ((from, to) in jobs) {
                if (cancelled()) return@run Outcome.Cancelled
                val renamed = runCatching { PrivilegedFiles.rename(from, to) }.getOrDefault(false)
                if (renamed) {
                    moved += weigh(from, cancelled)
                    onProgress(Progress(Stage.MOVING, name(to), moved, total))
                    continue
                }
                // Another filesystem, or a rename the platform refused: same work as a copy, with the
                // source taken away afterwards - and only afterwards, so a failed move leaves the
                // file where it was.
                moved += transfer.copy(from, to, moved) ?: return@run Outcome.Cancelled
                if (!runCatching { PrivilegedFiles.delete(from) }.isSuccess) {
                    return@run Outcome.Failed("copied, but could not remove $from")
                }
            }
            Outcome.Done
        }

    suspend fun remove(paths: List<String>, onProgress: (Progress) -> Unit): Outcome =
        run("remove") {
            paths.forEachIndexed { index, path ->
                onProgress(Progress(Stage.DELETING, name(path), index.toLong(), paths.size.toLong()))
                if (!runCatching { PrivilegedFiles.delete(path) }.isSuccess) {
                    return@run Outcome.Failed("could not remove ${name(path)}")
                }
            }
            Outcome.Done
        }

    /**
     * Writes a zip of everything under [paths].
     *
     * Entry names are relative to each source's own parent, which is how a zip made from a folder unpacks into that
     * folder rather than into a pile of loose files.
     */
    suspend fun compress(
        paths: List<String>,
        target: String,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome =
        run("compress") {
            val total = paths.sumOf { weigh(it, cancelled) }

            ZipOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(PrivilegedFiles.openWrite(target))).use { zip ->
                val entries = paths.flatMap { zipSources(it, cancelled) }
                if (cancelled()) Outcome.Cancelled else writeEntries(zip, entries, total, onProgress, cancelled)
            }
        }

    /** Unpacks [archive] into [into], refusing any entry that tries to escape it. */
    suspend fun extract(
        archive: String,
        into: String,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome =
        run("extract") {
            if (!PrivilegedFiles.exists(into)) PrivilegedFiles.mkdir(into)

            PrivilegedFiles.openRead(archive).use { descriptor ->
                ZipInputStream(ParcelFileDescriptor.AutoCloseInputStream(descriptor)).use { zip ->
                    unzip(zip, into, onProgress, cancelled)
                }
            }
        }

    /** Where each source goes when copied into [into], named to avoid what is already there. */
    private fun plan(paths: List<String>, into: String): List<Pair<String, String>> {
        val taken = HashSet<String>()
        return paths.map { from ->
            val wanted = join(into, name(from))
            var candidate = wanted
            var counter = 1
            while (candidate in taken || PrivilegedFiles.exists(candidate)) {
                candidate = "$wanted ($counter)"
                counter++
            }
            taken.add(candidate)
            from to candidate
        }
    }

    /** One copy or move under way: what it reports itself as, and how much it moves in all. */
    private class Transfer(
        val stage: Stage,
        val total: Long,
        val onProgress: (Progress) -> Unit,
        val cancelled: () -> Boolean,
    )

    /**
     * Copies one path onto another, recursing into directories.
     *
     * Returns the bytes moved, or null if it was cancelled - a count rather than a flag because the caller is keeping
     * the running total the progress bar reads.
     */
    private fun Transfer.copy(from: String, to: String, alreadyMoved: Long): Long? {
        val entry = entryOf(from) ?: return if (cancelled()) null else fail(from)
        return if (entry.directory) copyDirectory(from, to, alreadyMoved) else copyFile(from, to, alreadyMoved)
    }

    private fun Transfer.copyFile(from: String, to: String, alreadyMoved: Long): Long? =
        ParcelFileDescriptor.AutoCloseInputStream(PrivilegedFiles.openRead(from))
            .use { input ->
                ParcelFileDescriptor.AutoCloseOutputStream(PrivilegedFiles.openWrite(to)).use { output ->
                    pump(input, output, cancelled)
                }
            }
            ?.also { moved -> onProgress(Progress(stage, name(from), alreadyMoved + moved, total)) }

    private fun Transfer.copyDirectory(from: String, to: String, alreadyMoved: Long): Long? {
        if (!PrivilegedFiles.exists(to) && runCatching { PrivilegedFiles.mkdir(to) }.isFailure) fail(from)

        var moved = 0L
        val finished =
            PrivilegedFiles.list(from).all { child ->
                !cancelled() &&
                    copy(join(from, child.name), join(to, child.name), alreadyMoved + moved)?.also { moved += it } !=
                        null
            }
        return if (finished) moved else null
    }

    /** One entry of a zip being written: the file it comes from, and the name it is filed under. */
    private class ZipSource(val path: String, val name: String, val directory: Boolean)

    /** Everything under [source], named relative to its parent. */
    private fun zipSources(source: String, cancelled: () -> Boolean): List<ZipSource> {
        val root = File(source).parent.orEmpty()
        return buildList {
                collect(source, cancelled) { path, directory ->
                    add(ZipSource(path, path.removePrefix(root).removePrefix("/"), directory))
                }
            }
            .filter { it.name.isNotEmpty() }
    }

    private fun writeEntries(
        zip: ZipOutputStream,
        entries: List<ZipSource>,
        total: Long,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome {
        var written = 0L
        val finished = entries.all { entry ->
            val bytes = writeEntry(zip, entry, cancelled)
            if (bytes != null) {
                written += bytes
                if (!entry.directory) onProgress(Progress(Stage.COMPRESSING, name(entry.path), written, total))
            }
            bytes != null
        }
        return if (finished) Outcome.Done else Outcome.Cancelled
    }

    /** Writes one entry into [zip], and answers the bytes it held, or null when it was cancelled. */
    private fun writeEntry(zip: ZipOutputStream, entry: ZipSource, cancelled: () -> Boolean): Long? =
        when {
            cancelled() -> null
            entry.directory -> {
                // The trailing slash is what makes an unzipper see a directory rather than an empty file.
                zip.putNextEntry(ZipEntry("${entry.name}/"))
                zip.closeEntry()
                0L
            }
            else -> {
                zip.putNextEntry(ZipEntry(entry.name))
                ParcelFileDescriptor.AutoCloseInputStream(PrivilegedFiles.openRead(entry.path))
                    .use { input -> pump(input, zip, cancelled) }
                    ?.also { zip.closeEntry() }
            }
        }

    private fun unzip(
        zip: ZipInputStream,
        into: String,
        onProgress: (Progress) -> Unit,
        cancelled: () -> Boolean,
    ): Outcome {
        var done = 0L
        val stopped =
            generateSequence { if (cancelled()) null else zip.nextEntry }
                .firstNotNullOfOrNull { entry ->
                    // Zip-slip: an archive may name `../../etc/passwd`, and following that name is how
                    // extracting a harmless-looking zip writes outside the folder it was pointed at.
                    val target = join(into, entry.name)
                    if (!isInside(into, target)) {
                        return@firstNotNullOfOrNull Outcome.Failed("${entry.name} points outside ${name(into)}")
                    }

                    done +=
                        unzipEntry(zip, entry.isDirectory, target, cancelled)
                            ?: return@firstNotNullOfOrNull Outcome.Cancelled
                    zip.closeEntry()
                    onProgress(Progress(Stage.EXTRACTING, name(entry.name), done, entry.size.coerceAtLeast(0)))
                    null
                }
        return stopped ?: if (cancelled()) Outcome.Cancelled else Outcome.Done
    }

    /** Writes the entry [zip] is at to [target], and answers the bytes it held, or null when it was cancelled. */
    private fun unzipEntry(zip: ZipInputStream, directory: Boolean, target: String, cancelled: () -> Boolean): Long? =
        if (directory) {
            runCatching { PrivilegedFiles.mkdir(target) }
            0L
        } else {
            ParcelFileDescriptor.AutoCloseOutputStream(PrivilegedFiles.openWrite(target)).use { out ->
                pump(zip, out, cancelled)
            }
        }

    /** What the parent believes is at [path], or null when the parent cannot say. */
    private fun entryOf(path: String): PrivilegedFiles.Entry? =
        runCatching {
                PrivilegedFiles.list(File(path).parent ?: "/").firstOrNull { it.name == name(path) }
            }
            .getOrNull()

    /** A file that vanished between the listing and the copy is a failure, not a silent skip. */
    private fun fail(path: String): Nothing = throw IOException("$path is no longer there")

    /** How many bytes are under a path, counted so a progress bar has a denominator. */
    private fun weigh(path: String, cancelled: () -> Boolean): Long {
        if (cancelled()) return 0
        val entry = entryOf(path) ?: return 0
        return if (entry.directory) {
            runCatching { PrivilegedFiles.list(path).sumOf { child -> weigh(join(path, child.name), cancelled) } }
                .getOrDefault(0)
        } else {
            entry.size
        }
    }

    /** Every path under one, deepest last, with whether it is a directory. */
    private fun collect(path: String, cancelled: () -> Boolean, onEach: (String, Boolean) -> Unit) {
        if (cancelled()) return
        val entry = entryOf(path) ?: return
        onEach(path, entry.directory)
        if (!entry.directory) return

        runCatching {
            PrivilegedFiles.list(path).forEach { child ->
                if (cancelled()) return@forEach
                collect(join(path, child.name), cancelled, onEach)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught") // Whatever stops a file operation is shown as its outcome.
    private inline fun run(what: String, block: () -> Outcome): Outcome =
        try {
            block()
        } catch (e: Exception) {
            Outcome.Failed(e.message ?: "could not $what")
        }

    /** Moves bytes until the input ends, reporting how many, or null when it was cancelled. */
    private fun pump(input: InputStream, output: OutputStream, cancelled: () -> Boolean): Long? {
        val buffer = ByteArray(CHUNK_BYTES)
        var moved = 0L
        while (true) {
            if (cancelled()) return null
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            moved += read
        }
        // Flushed rather than left to close: a zip is finished by its own close, and a stream that
        // is still holding the tail is how the last chunk goes missing.
        output.flush()
        return moved
    }

    private fun isInside(into: String, target: String): Boolean {
        val parent = File(into).canonicalPathOrNull() ?: return false
        val child = File(target).canonicalPathOrNull() ?: return false
        return child == parent || child.startsWith("$parent/")
    }

    private fun File.canonicalPathOrNull(): String? = runCatching { canonicalPath }.getOrNull()

    private fun name(path: String): String = path.substringAfterLast('/')

    private fun join(parent: String, child: String): String =
        if (parent.endsWith("/")) parent + child else "$parent/$child"
}
