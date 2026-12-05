package rikka.shizuku.server

import android.os.FileObserver
import android.util.Log
import java.io.File
import java.util.Collections
import java.util.concurrent.CopyOnWriteArraySet
import moe.shizuku.server.BuildConfig

interface ApkChangedListener {
    fun onApkChanged()
}

private const val TAG = "ShizukuServer"

/** inotify's IN_IGNORED: the watch was removed, by the observer being stopped or the folder going away. */
private const val IN_IGNORED = 0x00008000

/** inotify's IN_ISDIR: the event is about a directory. */
private const val IN_ISDIR = 0x40000000

private val observers = Collections.synchronizedMap(HashMap<String, ApkChangedObserver>())

object ApkChangedObservers {

    /**
     * Starts watching the folder that holds [apkPath] and adds [listener].
     *
     * Returns false when the folder is not there yet, so the caller can retry instead of leaving the watch
     * unregistered.
     */
    @JvmStatic
    fun start(apkPath: String, listener: ApkChangedListener): Boolean {
        // inotify watches the inode, and while a process still holds the file DELETE_SELF is not triggered, so the
        // parent folder is watched instead.
        val path = File(apkPath).parent ?: return false
        return synchronized(observers) {
            val observer = observers[path] ?: watch(path)
            observer?.addListener(listener)
            observer != null
        }
    }

    /** A new observer on [path], registered and watching, or null when the folder is not there. */
    private fun watch(path: String): ApkChangedObserver? =
        if (File(path).isDirectory) {
            ApkChangedObserver(path).also {
                observers[path] = it
                it.startWatching()
            }
        } else {
            null
        }

    /**
     * Removes [listener] from every observer and stops any observer left without listeners.
     *
     * The map is synchronized while it is iterated because an APK event removes its own observer from another thread.
     */
    @JvmStatic
    fun stop(listener: ApkChangedListener) {
        synchronized(observers) {
            val iterator = observers.entries.iterator()
            while (iterator.hasNext()) {
                val observer = iterator.next().value
                observer.removeListener(listener)

                if (!observer.hasListeners()) {
                    iterator.remove()
                    observer.stopWatching()
                }
            }
        }
    }
}

/** Watches one APK folder for a `base.apk` deletion. */
@Suppress("DEPRECATION") // FileObserver(File, Int) is API 29, and minSdk is 24.
class ApkChangedObserver(private val path: String) : FileObserver(path, DELETE) {

    private val listeners = CopyOnWriteArraySet<ApkChangedListener>()

    /** Adds [listener], returning false when it was already registered. */
    fun addListener(listener: ApkChangedListener): Boolean {
        return listeners.add(listener)
    }

    /** Removes [listener], returning false when it was not registered. */
    fun removeListener(listener: ApkChangedListener): Boolean {
        return listeners.remove(listener)
    }

    /** True while at least one listener still needs this observer. */
    fun hasListeners(): Boolean {
        return listeners.isNotEmpty()
    }

    /**
     * Stops the watch on a `base.apk` deletion, removes this observer from the shared map, and tells every listener.
     */
    override fun onEvent(event: Int, path: String?) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "onEvent: ${eventToString(event)} $path")
        }

        if ((event and IN_IGNORED) != 0 || path == null) {
            return
        }

        if (path == "base.apk") {
            stopWatching()
            // Out of the map as well, or a later start() for the same folder would be handed
            // this stopped observer back and the new listener would never hear anything.
            observers.remove(this.path, this)
            ArrayList(listeners).forEach { it.onApkChanged() }
        }
    }

    /** Starts the inotify watch and logs its path. */
    override fun startWatching() {
        super.startWatching()
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "start watching $path")
        }
    }

    /** Stops the inotify watch and logs its path. */
    override fun stopWatching() {
        super.stopWatching()
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "stop watching $path")
        }
    }
}

private val EVENT_NAMES =
    listOf(
        FileObserver.ACCESS to "ACCESS",
        FileObserver.MODIFY to "MODIFY",
        FileObserver.ATTRIB to "ATTRIB",
        FileObserver.CLOSE_WRITE to "CLOSE_WRITE",
        FileObserver.CLOSE_NOWRITE to "CLOSE_NOWRITE",
        FileObserver.OPEN to "OPEN",
        FileObserver.MOVED_FROM to "MOVED_FROM",
        FileObserver.MOVED_TO to "MOVED_TO",
        FileObserver.CREATE to "CREATE",
        FileObserver.DELETE to "DELETE",
        FileObserver.DELETE_SELF to "DELETE_SELF",
        FileObserver.MOVE_SELF to "MOVE_SELF",
        IN_IGNORED to "IN_IGNORED",
        IN_ISDIR to "IN_ISDIR",
    )

/** The names of the bits set in [event], joined with " | ". */
internal fun eventToString(event: Int): String =
    EVENT_NAMES.filter { (mask, _) -> event and mask == mask }.joinToString(" | ") { it.second }
