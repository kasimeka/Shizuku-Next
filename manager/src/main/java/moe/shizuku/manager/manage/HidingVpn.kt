package moe.shizuku.manager.manage

import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand

/**
 * The VPN signal: a tunnel is not a setting, so it is taken down by stopping the client that owns it, and brought back
 * by asking the same client for it.
 */
object HidingVpn {

    private const val TAG = AppConstants.TAG

    private const val PREF_VPN_CLIENT = "hiding_vpn_client"

    private const val PREF_VPN_CHOSEN = "hiding_vpn_chosen"

    /**
     * Whether a VPN is up, asked of the platform rather than the shell.
     *
     * In-process and free: the tunnel is a network, and a network is something any app holding ACCESS_NETWORK_STATE can
     * see. That is what makes "back to what it was" possible at all - an app that only knows how to force-stop a client
     * can turn a VPN on that was never on.
     */
    // A one-off look across every network; the callback that replaces allNetworks answers only over time.
    @Suppress("DEPRECATION")
    private fun vpnUp(): Boolean =
        runCatching {
                val manager = connectivity() ?: return false
                manager.allNetworks
                    .mapNotNull { manager.getNetworkCapabilities(it) }
                    .any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
            }
            .getOrDefault(false)

    private fun connectivity(): ConnectivityManager? =
        ShizukuApplication.application.getSystemService(ConnectivityManager::class.java)

    /**
     * The apps that could be holding a tunnel, which is every app declaring a VpnService.
     *
     * Asked of the package manager rather than guessed from the network: a VPN network does not name its owner in
     * anything a normal app may read, and the field that does is hidden API. VpnService answers to an intent action, so
     * the clients are exactly the packages that declare one - in-process, no permission, and needing the `<queries>`
     * entry in the manifest that package visibility demands.
     */
    fun vpnCandidates(): List<String> =
        runCatching {
                val manager = ShizukuApplication.application.packageManager
                manager
                    .queryIntentServices(Intent("android.net.VpnService"), 0)
                    .map { it.serviceInfo.packageName }
                    .distinct()
            }
            .getOrDefault(emptyList())

    /**
     * The client to act on: the one chosen, or the only one there is.
     *
     * More than one candidate and no choice made means this refuses rather than guesses, because stopping the wrong
     * client is a tunnel taken down that can never be put back - the client that was running is the only thing that
     * knows how to bring it back.
     */
    private fun vpnClientPackage(): String? =
        chosenVpnClient()
            ?: run {
                // Deliberately not "the first known client": a known name is not the same as the
                // client behind the tunnel, and stopping one while starting another would leave the
                // device without the VPN it had and with one it did not ask for.
                val candidates = vpnCandidates()
                candidates.singleOrNull().also {
                    if (it == null)
                        Diag.warn(TAG, "a VPN is up and ${candidates.size} clients could hold it: $candidates")
                }
            }

    fun chosenVpnClient(): String? = ShizukuSettings.getPreferences().getString(PREF_VPN_CHOSEN, null)

    /** Set once a choice has been made, so a second client cannot be acted on by accident. */
    fun chooseVpnClient(packageName: String) {
        ShizukuSettings.getPreferences().edit { putString(PREF_VPN_CHOSEN, packageName) }
    }

    internal fun rememberedVpnClient(): String? = ShizukuSettings.getPreferences().getString(PREF_VPN_CLIENT, null)

    private fun rememberVpnClient(packageName: String) {
        ShizukuSettings.getPreferences().edit { putString(PREF_VPN_CLIENT, packageName) }
    }

    private fun forgetVpnClient() {
        ShizukuSettings.getPreferences().edit { remove(PREF_VPN_CLIENT) }
    }

    /** Hidden means: this app took a tunnel down, and it is still down. */
    internal fun vpnTakenDown(): Boolean = rememberedVpnClient() != null && !vpnUp()

    /**
     * Takes the tunnel down by stopping the client that owns it.
     *
     * Nothing to do when no VPN is up: the device is not on a tunnel and this app did not take one away, so there is
     * nothing to remember and nothing to put back later.
     */
    internal fun takeVpnDown(): Boolean {
        if (!vpnUp()) {
            forgetVpnClient()
            return true
        }

        val client = vpnClientPackage()
        if (client == null) {
            Diag.warn(TAG, "a VPN is up and the client behind it was not identified")
            return false
        }

        rememberVpnClient(client)
        runShellCommand("am force-stop $client")
        // Asked, not assumed: the tunnel is gone when the platform says there is no VPN network.
        return !vpnUp()
    }

    /**
     * Asks the same client for the tunnel back, and only if this app took it away.
     *
     * Five clients are known by the commands that start their tunnels, taken from what VPNOnOff sends: a client whose
     * own start action is known is asked directly, and anything else is relaunched and left to reconnect on its own -
     * which some do and some do not, so the record is dropped either way rather than claiming a tunnel that may not be
     * there.
     */
    internal fun bringVpnBack(): Boolean {
        val client = rememberedVpnClient() ?: return true

        // Somebody else already brought it back, or it never really went down.
        if (vpnUp()) {
            forgetVpnClient()
            return true
        }

        if (!Hiding.shellAvailable()) return false

        val command = VPN_START[client] ?: "monkey -p $client -c android.intent.category.LAUNCHER 1"
        Diag.info(TAG, "asking $client for the tunnel back")
        runShellCommand(command)
        forgetVpnClient()
        return true
    }

    private val VPN_START =
        mapOf(
            "com.github.metacubex.clash.meta" to
                "am start -a com.github.metacubex.clash.meta.action.START_CLASH " +
                    "-n com.github.metacubex.clash.meta/com.github.kr328.clash.ExternalControlActivity " +
                    "--activity-multiple-task --activity-no-history --activity-no-animation " +
                    "--activity-exclude-from-recents",
            "com.appshub.bettbox" to
                "am start -a com.appshub.bettbox.action.START " +
                    "-n com.appshub.bettbox/com.appshub.bettbox.TempActivity " +
                    "--activity-multiple-task --activity-no-history --activity-no-animation " +
                    "--activity-exclude-from-recents",
            "com.follow.clash" to
                "am start -a com.follow.clash.action.START -n com.follow.clash/.TempActivity " +
                    "--activity-multiple-task --activity-no-history --activity-no-animation " +
                    "--activity-exclude-from-recents",
            "com.getsurfboard" to "am start -a android.intent.action.VIEW -d surfboard:///start -p com.getsurfboard",
            "com.nebula.clashmi" to
                "cmd deviceidle tempwhitelist -d 10000 com.nebula.clashmi >/dev/null 2>&1; " +
                    "am broadcast --user current --receiver-foreground --include-stopped-packages " +
                    "-a com.nebula.clashmi.action.CONNECT " +
                    "-n com.nebula.clashmi/com.nebula.clashmi.AutomationCommandReceiver",
        )
}
