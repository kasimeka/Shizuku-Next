package moe.shizuku.manager.manage

import android.content.Context
import android.os.Build
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand

/**
 * One app's firewall rule, as the platform holds it: read, set, moved between chains, and put back after the framework
 * lost it.
 */
object AppFirewall {

    private const val TAG = "PackageTools"

    /** Whether the metered deny chain exists on this platform. */
    fun supportsMobileOnly(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Moves a blocked app between the all-network chain and the metered chain.
     *
     * The rule is cleared on the old chain before it is set on the new one, because a uid can be denied by both. If the
     * new rule cannot be set, the old one is put back so the switch does not leave an app unblocked. An app that is not
     * currently blocked only changes its preference.
     */
    fun setFirewallMobileOnly(context: Context, key: String, mobileOnly: Boolean): Boolean {
        if (!supportsMobileOnly()) return false

        if ((key in FirewallList.readFirewallMobileOnly()) == mobileOnly) return true

        val blocked = key in FirewallList.readFirewallBlocked() || readNetworkBlocked(context, key) == true
        val moved = !blocked || moveChain(context, key, mobileOnly)
        if (moved) FirewallList.rememberMobileOnly(key, mobileOnly)
        return moved
    }

    /**
     * Moves a blocked app's rule to the chain [mobileOnly] names, putting the old one back when the new will not take.
     */
    private fun moveChain(context: Context, key: String, mobileOnly: Boolean): Boolean {
        val uid = uidOf(context, FirewallKey.packageOf(key), FirewallKey.userIdOf(key)) ?: return false
        val oldChain = if (mobileOnly) FirewallApi.CHAIN else FirewallApi.CHAIN_METERED
        val newChain = if (mobileOnly) FirewallApi.CHAIN_METERED else FirewallApi.CHAIN

        return when {
            !FirewallApi.setBlocked(uid, false, oldChain) -> false
            FirewallApi.setBlocked(uid, true, newChain) -> true
            else -> {
                FirewallApi.setBlocked(uid, true, oldChain)
                false
            }
        }
    }

    /**
     * Whether the platform's firewall is dropping this app's traffic.
     *
     * Asked rather than remembered: the bit belongs to the platform, another app can set it (ShizuWall does exactly
     * this for a living), and a switch has to show what is true now rather than what this app last asked for. The
     * command answers `package:deny` or `package:allow` on stdout.
     */
    private fun readNetworkBlocked(context: Context, key: String): Boolean? {

        val packageName = FirewallKey.packageOf(key)
        val userId = FirewallKey.userIdOf(key)
        val chain = firewallChain(key)

        // The command only knows this user's packages, so another profile is asked through the
        // uid the firewall actually holds. The metered chain is not the command's either.
        val fromCommand =
            if (chain == FirewallApi.CHAIN && userId == UserHandleCompat.myUserId()) commandBlocked(packageName)
            else null

        // The command could not say - it is missing on some ROMs, which is the whole reason for the
        // fallback - so the platform is asked through the interface the command is a front end for.
        return fromCommand
            ?: uidOf(context, packageName, userId)?.let { FirewallApi.isBlocked(FirewallApi.blockedRule(it, chain)) }
    }

    private fun commandBlocked(packageName: String): Boolean? {
        val answer = runShellCommand("cmd connectivity get-package-networking-enabled $packageName")
        return when {
            answer?.endsWith(":deny") == true -> true
            answer?.endsWith(":allow") == true -> false
            else -> null
        }
    }

    /**
     * The state the app's own page shows.
     *
     * Android 13 can set a rule but not read it back, so the platform's answer is null there. This app's record is then
     * the only state available; it is not the platform's, but it is the state this app wrote and the switch can still
     * change it.
     */
    internal fun readNetworkBlockedForDisplay(context: Context, key: String): Boolean? =
        readNetworkBlocked(context, key) ?: (key in FirewallList.readFirewallBlocked())

    private data class UidLookup(val uid: Int?, val confirmedAbsent: Boolean)

    private fun lookupUid(context: Context, packageName: String, userId: Int): UidLookup {
        val shellResult = ShizukuSystemApis.queryPackageInfoAsShell(packageName, 0L, userId)
        return if (shellResult.isSuccess) {
            val info = shellResult.getOrNull()
            UidLookup(uid = info?.applicationInfo?.uid, confirmedAbsent = info == null)
        } else {
            UidLookup(uid = localUid(context, packageName, userId), confirmedAbsent = false)
        }
    }

    /** This app's own answer, which only knows the user it runs as. */
    private fun localUid(context: Context, packageName: String, userId: Int): Int? =
        if (userId == UserHandleCompat.myUserId()) {
            runCatching { context.packageManager.getPackageInfo(packageName, 0)?.applicationInfo?.uid }.getOrNull()
        } else {
            null
        }

    /**
     * The uid the platform's firewall knows a package by.
     *
     * Asked of the shell when running so apps hidden by package visibility or belonging to another user still resolve.
     */
    private fun uidOf(context: Context, packageName: String, userId: Int): Int? =
        lookupUid(context, packageName, userId).uid

    /**
     * Whether unblocking a key with no uid should be treated as done.
     *
     * Only when the shell lookup itself succeeded and confirmed the package is absent: a failed lookup or stopped shell
     * must keep the record so a still-blocked app is not silently dropped.
     */
    internal fun unblockMissingUidApplied(blocked: Boolean, confirmedAbsent: Boolean): Boolean =
        !blocked && confirmedAbsent

    /** The chain this app belongs to: the metered one when it is marked mobile-only. */
    private fun firewallChain(key: String): Int =
        if (supportsMobileOnly() && key in FirewallList.readFirewallMobileOnly()) {
            FirewallApi.CHAIN_METERED
        } else {
            FirewallApi.CHAIN
        }

    /**
     * Blocks or allows this app's traffic with the platform's own firewall, no VPN involved.
     *
     * The bit lives in a chain that is off by default and does nothing until it is on, so the chain is switched on
     * first. It is left on afterwards on purpose: switching it off would allow every app anything else has blocked
     * through it, which is not this switch's business. Android's own description of the chain calls it one for
     * debugging, which is why the row says what it is rather than pretending it is a documented feature.
     */
    fun setNetworkBlocked(context: Context, key: String, blocked: Boolean): Boolean {

        if (FirewallChain.isOn() != true) {
            FirewallChain.setOn(true)
        }

        val userId = FirewallKey.userIdOf(key)
        val chain = firewallChain(key)
        val lookup = lookupUid(context, FirewallKey.packageOf(key), userId)
        val uid = lookup.uid
        return when {
            uid == null -> dropMissing(key, blocked, lookup.confirmedAbsent)
            // The command only names this user's packages on the all-network chain; another user
            // and the metered chain go straight to the interface.
            chain == FirewallApi.CHAIN &&
                userId == UserHandleCompat.myUserId() &&
                blockByCommand(context, key, blocked) -> true
            else -> blockByInterface(key, uid, chain, blocked)
        }
    }

    /** A key with no uid: an unblock of a package that is confirmed gone is done, anything else is not. */
    private fun dropMissing(key: String, blocked: Boolean, confirmedAbsent: Boolean): Boolean {
        val dropped = unblockMissingUidApplied(blocked, confirmedAbsent)
        if (dropped) {
            Diag.info(TAG, "Firewall $key: package is gone, dropping stale block")
            FirewallList.rememberFirewallBlocked(key, false)
        } else {
            Diag.warn(TAG, "Firewall $key: no uid for the rule")
        }
        return dropped
    }

    /**
     * The command first, but its exit code is not the answer: a ROM can accept the verb and leave the rule where it
     * was. What it did is read back, and the caller sets the same rule through the interface behind the command when
     * the answer is not the one asked for.
     */
    private fun blockByCommand(context: Context, key: String, blocked: Boolean): Boolean {
        val value = if (blocked) "false" else "true"
        val commandWrote =
            shellOk("cmd connectivity set-package-networking-enabled $value ${FirewallKey.packageOf(key)}")
        val commandRead = readNetworkBlocked(context, key)
        val applied = FirewallApi.writeApplied(commandWrote, blocked, commandRead)
        Diag.info(TAG, "Firewall $key: block=$blocked command=$commandWrote read=$commandRead")
        if (applied) FirewallList.rememberFirewallBlocked(key, blocked)
        return applied
    }

    /**
     * The rule through the interface the command is a front end for, for a ROM whose connectivity command has no such
     * verb or has one that does not take.
     */
    private fun blockByInterface(key: String, uid: Int, chain: Int, blocked: Boolean): Boolean {
        val wrote = FirewallApi.setBlocked(uid, blocked, chain)
        if (!wrote) Diag.warn(TAG, "Firewall $key: the interface refused the rule")
        val observed = if (wrote) FirewallApi.isBlocked(FirewallApi.blockedRule(uid, chain)) else null
        val applied = FirewallApi.writeApplied(wrote = wrote, requested = blocked, observed = observed)
        if (wrote) Diag.info(TAG, "Firewall $key via the interface: read=$observed")

        // Recorded only once the platform agreed, because this is what the Firewall list shows
        // and a list that says a package is blocked when it is not is worse than no list.
        if (applied) FirewallList.rememberFirewallBlocked(key, blocked)
        return applied
    }

    /**
     * The blocked packages the platform no longer has blocked.
     *
     * Recorded by this app, still installed, and not blocked where the platform was asked - the platform is the
     * authority, so a block that is still in place needs nothing done to it. Split out from the shell work so the
     * decision can be reasoned about without a device: the answering lambda is the only part of it that needs one.
     */
    internal fun toReapply(
        recorded: Set<String>,
        installed: Set<String>,
        blockedNow: (String) -> Boolean,
    ): Set<String> = (recorded intersect installed).filterNot(blockedNow).toSet()

    /**
     * Puts back the blocks that are no longer in place, and returns how many took.
     *
     * A block is `cmd connectivity` state, which belongs to the framework and goes with it: a full reboot clears it,
     * and so does a soft one, where the kernel keeps running and only the framework restarts. That is why this asks the
     * platform what is still blocked rather than trying to work out whether a reboot happened - what matters is the
     * state, not the cause. It also covers a change made by something else in the same session.
     *
     * Only packages the device still has are asked about: an app uninstalled since is not one to reach for behind the
     * user's back, and blocking a package name nobody has installed is a command with nothing to do.
     */
    fun reapplyNetworkBlocked(context: Context): Int {
        val recorded = FirewallList.readFirewallBlocked()
        if (recorded.isEmpty()) return 0

        // Android 13 has no reader, so its record is the only evidence there is: the list is put
        // back rather than assumed to have survived. Everywhere else a failed read still counts
        // as blocked, because blocking it again would fail for the same reason.
        val canRead = FirewallChain.canReadRule()
        val gone =
            toReapply(recorded, installedFirewallKeys(context)) { key ->
                !canRead || readNetworkBlocked(context, key) != false
            }
        return gone.count { setNetworkBlocked(context, it, true) }
    }

    /** The firewall keys the device still has, including work profiles and clones. */
    private fun installedFirewallKeys(context: Context): Set<String> =
        InstalledPackages.allUsers(context, 0)
            .mapNotNull { pi ->
                pi.applicationInfo?.uid?.let { FirewallKey.fromUid(it, pi.packageName) }
            }
            .toSet()
}
