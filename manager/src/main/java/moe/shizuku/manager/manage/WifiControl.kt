package moe.shizuku.manager.manage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.shell.ShellSession
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuStateMachine

/**
 * What can be *done* to the saved wifi networks, as the shell does it.
 *
 * Reading the list is [WifiPasswords], which is one privileged binder call because the keys are not in any output an
 * app or a shell command prints. Doing something to a network is the other way round: the platform's own `cmd wifi`
 * already speaks every operation wanted here - it lists networks with the ids the platform knows them by, forgets one
 * by that id, and connects to one given a security type and a passphrase - and it is written to be run by exactly the
 * uid this app borrows. So there is no hidden interface to reach for and no shape to guess at, and what the app adds is
 * the absent half: the key, which only the privileged read can produce.
 *
 * Every operation is checked rather than trusted. `cmd wifi` prints nothing on success and little on failure, and exits
 * 0 for both, so a write that reports itself done is not evidence that it was: each one re-reads the list afterwards
 * and answers with what is now true. That is also why the results are counts and booleans rather than throwables - the
 * caller shows a person what happened, and "the network is gone from the list" is the thing that happened.
 */
object WifiControl {

    private const val TAG = "WifiControl"

    /** One saved network as `cmd wifi` sees it: the id every write needs, and how it is secured. */
    data class Entry(val id: Int, val ssid: String, val security: String)

    /** The radio's state and, when something is connected, the name it is connected to. */
    data class State(val enabled: Boolean, val connected: String?)

    /**
     * What came of asking to join a network.
     *
     * Three answers rather than a boolean because two of them need saying differently: a phone whose radio is off
     * cannot join anything, and "that did not work" is no help with a switch to flip. The platform's own command is the
     * reason this must be asked either way - `connect-network` exits 0 on a phone with wifi off without joining
     * anything.
     */
    enum class Join {
        CONNECTED,
        RADIO_OFF,
        FAILED,
    }

    /** The platform's own commands: the list, and the one line saying what is joined. */
    private const val LIST = "cmd wifi list-networks"
    private const val STATUS = "cmd wifi status"

    /** One `cmd wifi status` read, which can fail, or run and say neither of its two lines. */
    private sealed interface StatusRead {
        data class Read(val state: State) : StatusRead

        data class Unreadable(val printed: String) : StatusRead

        data object Failed : StatusRead
    }

    suspend fun state(): State? {
        // Asked twice, because this one read comes back with neither of the two lines it prints
        // often enough to matter - a command run through a shell that has just been spawned can
        // answer short - and a state nobody can read is a state the screen cannot act on.
        val first = readStatus()
        return when (val read = if (first is StatusRead.Unreadable) readStatus() else first) {
            is StatusRead.Read -> read.state
            is StatusRead.Unreadable -> {
                // What it did say, so that a short read can be told from an output format that changed.
                Diag.warn(TAG, "$STATUS said neither line twice: " + read.printed.trim().replace('\n', ' '))
                null
            }
            StatusRead.Failed -> null
        }
    }

    private suspend fun readStatus(): StatusRead {
        val (code, printed) = runCommand(STATUS) ?: return StatusRead.Failed
        if (code != 0) return StatusRead.Failed
        val state = WifiCli.stateOf(printed) ?: return StatusRead.Unreadable(printed)

        Diag.info(TAG, "$STATUS: exit $code, ${printed.lines().size} lines, state $state")
        return StatusRead.Read(state)
    }

    /** The saved networks, one row per id, or null when there is no shell to ask. */
    suspend fun saved(): List<Entry>? =
        runCommand(LIST)?.let { (code, printed) ->
            if (code != 0) return@let null
            val entries = WifiCli.entries(printed)
            // Written down because this is the one call whose silence is invisible on the screen: no
            // rows means every row's actions are disabled, which looks exactly like a phone with
            // nothing saved unless somebody can see what the command actually answered.
            Diag.info(TAG, "$LIST: exit $code, ${printed.lines().size} lines, ${entries.size} rows")
            entries
        }

    /**
     * Connects to a saved network, giving `cmd wifi` the key this app already read out of the privileged list.
     *
     * The security type is [WifiPasswords.SavedNetwork.security] - the label the read worked out from the config's own
     * key management - because it is the one describing the key being sent with it.
     */
    suspend fun connect(ssid: String, security: String, password: String): Join {
        // Asked before the command rather than after it: nothing can be joined with the radio off,
        // and saying so is worth more than watching a command do nothing successfully.
        val before = state()
        return if (before?.enabled == false) {
            Diag.info(TAG, "connect to $ssid: not attempted, the radio is off")
            Join.RADIO_OFF
        } else {
            join(ssid, security, password, before?.enabled)
        }
    }

    private suspend fun join(ssid: String, security: String, password: String, radioEnabled: Boolean?): Join {
        val result =
            runCommand(WifiCli.networkCommand("connect-network", ssid, security, password)) ?: return Join.FAILED

        // Read back by name rather than by "something is connected", and by name is where the
        // platform's own exit code stops being an answer: it is 0 for a command that did nothing.
        val after = state()
        val verdict = WifiCli.joinVerdict(radioEnabled, result.first, after?.connected, ssid)

        // A command that failed on a phone whose radio is off failed for that reason, whatever it
        // answered: saying so is the difference between a switch somebody can flip and a password
        // they would go looking for instead.
        val answer = if (verdict == Join.FAILED && after?.enabled == false) Join.RADIO_OFF else verdict

        Diag.info(
            TAG,
            "connect to $ssid: exit ${result.first}, joined now: ${after?.connected ?: "nothing"}, $answer",
        )
        return answer
    }

    /**
     * Adds a network back, from a file rather than from the phone.
     *
     * This is the one write whose security type and key come from outside: an export carries both, because on another
     * phone there is nothing to read them from. The platform's own flags carry the two things a file can also say - a
     * hidden network, and one that may not be joined by itself - so a file written by the app this was ported from
     * comes back as what it described.
     */
    private suspend fun add(network: WifiBackup.Network): Boolean {
        val command = buildString {
            append(WifiCli.networkCommand("add-network", network.ssid, network.security, network.password))
            if (network.hidden) append(" -h")
            if (!network.autojoin) append(" -d")
        }

        val result = runCommand(command) ?: return false
        if (result.first != 0) Diag.warn(TAG, "adding ${network.ssid} exited ${result.first}")
        return result.first == 0
    }

    /**
     * Adds every network a file held, and answers how many of them the phone has now.
     *
     * Counted against one listing taken after the whole file rather than after each network: every check here is a
     * shell command of its own, and a file of thirty networks is thirty of them.
     */
    suspend fun importAll(networks: List<WifiBackup.Network>): Int {
        networks.forEach { network -> runCatching { add(network) } }

        val names = saved().orEmpty().map { it.ssid.lowercase() }.toSet()
        val present = networks.count { it.ssid.lowercase() in names }
        Diag.info(TAG, "import: ${networks.size} in the file, $present on the phone now")
        return present
    }

    /**
     * Forgets one network and answers whether it is gone.
     *
     * The id is the whole point of asking `list-networks` first: `cmd wifi` forgets by the platform's own id, not by
     * name, and two configs of the same name are exactly the case this screen exists to show.
     */
    suspend fun forget(id: Int): Boolean {
        val result = runCommand("cmd wifi forget-network $id") ?: return false
        val gone = saved()?.none { it.id == id } == true
        Diag.info(TAG, "forget $id: exit ${result.first}, gone: $gone")
        return gone
    }

    /**
     * Switches the Wi-Fi client on, for the start that took it down with its hotspot.
     *
     * True when the command ran and succeeded, false when it ran and failed, null when there was no shell to run it in
     * (the server is not up yet).
     */
    suspend fun enable(): Boolean? {
        val result = runCommand("cmd wifi set-wifi-enabled enabled") ?: return null
        return result.first == 0
    }

    /**
     * Forgets every saved network, one at a time, and answers how many went.
     *
     * Asked for as a list of ids rather than by clearing the store: each operation is the same one the single forget
     * uses, so a failure leaves the rest of the list reachable instead of half-cleared, and the count that comes back
     * is what actually disappeared.
     */
    suspend fun forgetAll(): Int {
        val before = saved() ?: return 0
        val forgotten = before.count { entry ->
            runCommand("cmd wifi forget-network ${entry.id}")
            saved()?.none { it.id == entry.id } == true
        }
        Diag.info(TAG, "forget all: $forgotten of ${before.size} gone")
        return forgotten
    }

    /**
     * One command through Shizuku, as (exit code, everything it printed). Null when Shizuku is not running, which is
     * the caller's way of saying "nothing was attempted".
     */
    private suspend fun runCommand(command: String): Pair<Int, String>? =
        withContext(Dispatchers.IO) {
            if (!ShizukuStateMachine.isRunning()) return@withContext null

            val printed = StringBuilder()

            val code =
                runCatching {
                        ShellSession().run(command) { line ->
                            printed.append(line.text).append('\n')
                        }
                    }
                    .getOrElse { throwable ->
                        // Both the stderr the command wrote and the reason it could not run are worth
                        // having in the on-device log: this is a screen where "it did nothing" is
                        // otherwise indistinguishable from a refusal.
                        Diag.warn(TAG, "$command did not run", throwable)
                        return@withContext null
                    }

            if (code != 0) Diag.warn(TAG, "$command exited $code: ${printed.toString().trim()}")
            code to printed.toString()
        }
}
