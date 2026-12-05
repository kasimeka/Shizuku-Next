package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.annotation.StringRes
import moe.shizuku.manager.R

/** Which slice of the installed apps to list. */
enum class ManageFilter {
    ALL,

    /** Apps the user brought, which are the safe ones to change. */
    USER,

    /** Apps that came with the system image, where changing anything is riskier. */
    SYSTEM,

    /**
     * Apps that are installed but not running: disabled with the package manager, or suspended. Both mean the same
     * thing to whoever is looking for them here.
     */
    DISABLED,

    /**
     * Apps with no launcher entry, so they never appear in the app drawer services, system pieces and background
     * components. The same meaning the Apps tab gives it.
     */
    HIDDEN,
}

@StringRes
internal fun ManageFilter.labelRes(): Int =
    when (this) {
        ManageFilter.ALL -> R.string.all
        ManageFilter.USER -> R.string.user
        ManageFilter.SYSTEM -> R.string.system
        ManageFilter.DISABLED -> R.string.disabled
        ManageFilter.HIDDEN -> R.string.hidden
    }

/**
 * The installed apps by kind, worked out once per read. An app that is no longer installed keeps its row but has no
 * application record, so it belongs to neither user nor system: it stays reachable through All.
 *
 * Hidden is not here: it is a package manager question per app, asked off the main thread and passed in.
 */
internal class PackageKinds(private val apps: List<PackageInfo>) {
    val system =
        apps
            .filter { (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }
            .toSet()
    val user = apps.filter { it.applicationInfo != null && it.packageName !in system }.map { it.packageName }.toSet()
    val disabled =
        apps
            .filter {
                val ai = it.applicationInfo ?: return@filter false
                !ai.enabled || (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
            }
            .map { it.packageName }
            .toSet()

    fun count(filter: ManageFilter, hidden: Set<String>): Int =
        when (filter) {
            ManageFilter.ALL -> apps.size
            ManageFilter.USER -> user.size
            ManageFilter.SYSTEM -> system.size
            ManageFilter.DISABLED -> disabled.size
            ManageFilter.HIDDEN -> hidden.size
        }

    fun select(filter: ManageFilter, hidden: Set<String>): List<PackageInfo> =
        when (filter) {
            ManageFilter.ALL -> apps
            ManageFilter.USER -> apps.filter { it.packageName in user }
            ManageFilter.SYSTEM -> apps.filter { it.packageName in system }
            ManageFilter.DISABLED -> apps.filter { it.packageName in disabled }
            ManageFilter.HIDDEN -> apps.filter { it.packageName in hidden }
        }
}
