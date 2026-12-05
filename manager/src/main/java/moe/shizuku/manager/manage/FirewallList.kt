package moe.shizuku.manager.manage

import androidx.core.content.edit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuSystemApis

/**
 * This app's own record of the firewall list: what it blocked, and which of those lose only mobile data.
 *
 * The platform can answer for one package at a time and not for the list, so the list is kept here; [AppFirewall] is
 * what asks the platform and writes the rules.
 */
object FirewallList {

    /** Where the firewall list's own record of what it blocked is kept. */
    private const val PREF_FIREWALL_BLOCKED = "firewall_blocked_packages"

    /** Where the apps that lose only mobile data are kept. */
    private const val PREF_FIREWALL_MOBILE_ONLY = "firewall_mobile_only_packages"

    /** Apps this list should block only on metered networks. */
    fun readFirewallMobileOnly(): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(PREF_FIREWALL_MOBILE_ONLY, emptySet()).orEmpty().toSet()

    /**
     * The packages this app has blocked with the platform's firewall, as far as it knows.
     *
     * The platform can answer for one package at a time and there is no way to ask it for the list - the command needs
     * a package name, and six hundred shell round trips is not a screen anybody would wait for - so the set is
     * remembered here, written whenever this app blocks or unblocks something. The app's own page asks the platform
     * directly, because one answer is cheap, and that page is where the truth is read: another app can block a package
     * through the same chain, and this list will not know it.
     */
    fun readFirewallBlocked(): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(PREF_FIREWALL_BLOCKED, emptySet()).orEmpty().toSet()

    /**
     * Filters recorded firewall entries down to packages still on the device.
     *
     * Only prunes entries belonging to users whose shell package listing completed with results; entries for users
     * whose listing failed or was skipped are preserved so a partial enumeration never drops a work-profile block. An
     * entry is also dropped when the shell confirms its user no longer exists, which is what a removed work profile
     * leaves behind.
     */
    internal fun installedFirewallBlocked(
        recorded: Set<String>,
        installed: Set<String>,
        enumeratedUsers: Set<Int>,
        deletedUsers: Set<Int> = emptySet(),
    ): Set<String> {
        if (enumeratedUsers.isEmpty() && deletedUsers.isEmpty()) return recorded
        return recorded.filterTo(mutableSetOf()) { key ->
            val userId = FirewallKey.userIdOf(key)
            userId !in deletedUsers && (userId !in enumeratedUsers || key in installed)
        }
    }

    /**
     * Applies a prune snapshot to the latest recorded set without dropping entries added while package enumeration was
     * in flight.
     */
    internal fun applyFirewallPrune(
        current: Set<String>,
        recordedBefore: Set<String>,
        activeAfter: Set<String>,
    ): Set<String> = current - (recordedBefore - activeAfter)

    private data class FirewallEnumeration(
        val installedKeys: Set<String>,
        val enumeratedUsers: Set<Int>,
        val deletedUsers: Set<Int>,
    )

    private val firewallBlockedLock = Any()

    private fun enumerateInstalledFirewallKeys(recorded: Set<String>): FirewallEnumeration {
        val users = ShizukuSystemApis.getUsersOrNull() ?: return FirewallEnumeration(emptySet(), emptySet(), emptySet())
        val listed = users.mapNotNull { user ->
            ShizukuSystemApis.getInstalledPackagesAsShellOrNull(0L, user.id)
                ?.takeIf { it.isNotEmpty() }
                ?.let { user.id to it }
        }
        val enumeratedUsers = listed.mapTo(mutableSetOf()) { it.first }
        val installed =
            listed
                .flatMap { (_, packages) ->
                    packages.mapNotNull { pi ->
                        pi.applicationInfo?.uid?.let { FirewallKey.fromUid(it, pi.packageName) }
                    }
                }
                .toSet()
        // A user missing from the list above can be deleted or just filtered out of it, so each
        // one is asked for directly: only a successful lookup with no record confirms deletion.
        val knownUsers = users.mapTo(mutableSetOf()) { it.id }
        val deletedUsers =
            recorded
                .mapTo(mutableSetOf()) { FirewallKey.userIdOf(it) }
                .filterNot { it in knownUsers }
                .filterTo(mutableSetOf()) { userId ->
                    val info = ShizukuSystemApis.queryUserInfoAsShell(userId)
                    info.isSuccess && info.getOrNull() == null
                }
        return FirewallEnumeration(installed, enumeratedUsers, deletedUsers)
    }

    /**
     * The packages blocked with the firewall that are still installed, pruning stale records for apps uninstalled since
     * they were blocked.
     */
    fun readFirewallBlockedInstalled(): Set<String> {
        val recorded = readFirewallBlocked()
        val active = if (recorded.isEmpty()) recorded else stillInstalled(recorded)
        return if (active == recorded) active else pruneFirewallBlocked(recorded, active)
    }

    private fun stillInstalled(recorded: Set<String>): Set<String> {
        val enumeration = enumerateInstalledFirewallKeys(recorded)
        return installedFirewallBlocked(
            recorded,
            enumeration.installedKeys,
            enumeration.enumeratedUsers,
            enumeration.deletedUsers,
        )
    }

    private fun pruneFirewallBlocked(recorded: Set<String>, active: Set<String>): Set<String> =
        synchronized(firewallBlockedLock) {
            val current = readFirewallBlocked()
            val updated = applyFirewallPrune(current, recorded, active)
            if (updated.size != current.size) {
                ShizukuSettings.getPreferences().edit { putStringSet(PREF_FIREWALL_BLOCKED, updated) }
            }
            updated
        }

    /** Writes down that this app has blocked or unblocked [key]. */
    internal fun rememberFirewallBlocked(
        key: String,
        blocked: Boolean,
    ) {
        synchronized(firewallBlockedLock) {
            val known = if (blocked) readFirewallBlocked() + key else readFirewallBlocked() - key
            ShizukuSettings.getPreferences().edit { putStringSet(PREF_FIREWALL_BLOCKED, known) }
        }
    }

    /** Writes down whether [key] loses only mobile data. */
    internal fun rememberMobileOnly(key: String, mobileOnly: Boolean) {
        val known = readFirewallMobileOnly()
        ShizukuSettings.getPreferences().edit {
            putStringSet(PREF_FIREWALL_MOBILE_ONLY, if (mobileOnly) known + key else known - key)
        }
    }
}
