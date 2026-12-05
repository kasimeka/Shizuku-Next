package moe.shizuku.manager.manage

/**
 * The `cmd wifi` command line, as text: what to type for a network, how to read what the platform prints back, and what
 * a join came to. Nothing here runs a command; [WifiControl] does.
 */
object WifiCli {

    /** The `^` the platform appends to the second security type of a transition-mode network. */
    private const val TRANSITION = '^'

    /** Id, SSID and security: the columns `list-networks` prints. */
    private const val ENTRY_COLUMNS = 3

    /**
     * What a connection attempt came to.
     *
     * A phone that said the radio was off cannot have joined anything whatever the command answered; otherwise the name
     * the status reports afterwards is the answer, and anything but the name that was asked for is a failure.
     */
    internal fun joinVerdict(
        radioEnabled: Boolean?,
        exit: Int,
        joined: String?,
        ssid: String,
    ): WifiControl.Join =
        when {
            radioEnabled == false -> WifiControl.Join.RADIO_OFF
            exit != 0 -> WifiControl.Join.FAILED
            joined?.equals(ssid, ignoreCase = true) == true -> WifiControl.Join.CONNECTED
            else -> WifiControl.Join.FAILED
        }

    /** `cmd wifi <verb> <ssid> <type> [<password>]`, the shape both commands that take a network share. */
    internal fun networkCommand(verb: String, ssid: String, security: String, password: String): String {
        val type = type(security)
        return buildString {
            append("cmd wifi ").append(verb).append(' ').append(quote(ssid)).append(' ').append(type)
            if (password.isNotEmpty() && type != "open" && type != "owe") {
                append(' ').append(quote(password))
            }
        }
    }

    /**
     * The saved networks `cmd wifi` prints, one row per id.
     *
     * Its columns are padded rather than separated, and an SSID has spaces in it, so the split is on runs of two
     * spaces. A network whose security supports a transitional second type is printed twice, the second marked with
     * `^`; both rows are one network, and the first is the one kept.
     */
    internal fun entries(printed: String): List<WifiControl.Entry> {
        val byId = linkedMapOf<Int, WifiControl.Entry>()

        printed.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("Network Id")) return@forEach

            val columns = trimmed.split(TWO_OR_MORE_SPACES)
            if (columns.size < ENTRY_COLUMNS) return@forEach
            val (idColumn, ssidColumn, securityColumn) = columns
            val id = idColumn.toIntOrNull() ?: return@forEach
            val ssid = ssidColumn.trim()
            val security = securityColumn.trim().trimEnd(TRANSITION)
            if (ssid.isEmpty()) return@forEach

            byId.putIfAbsent(id, WifiControl.Entry(id = id, ssid = ssid, security = security))
        }

        return byId.values.sortedBy { it.ssid.lowercase() }
    }

    /**
     * What `cmd wifi status` says, or null when it said neither of the two things it can say.
     *
     * Enabled is claimed only on the platform's own line for it, never by default: a read taken while the radio is
     * being switched prints neither line, and "not disabled" read as enabled is how a phone with wifi switched off
     * comes back saying it is on.
     */
    internal fun stateOf(printed: String): WifiControl.State? =
        when {
            printed.contains("Wifi is disabled", ignoreCase = true) -> WifiControl.State(false, null)
            printed.contains("Wifi is enabled", ignoreCase = true) -> WifiControl.State(true, connected(printed))
            else -> null
        }

    /**
     * Which platform id belongs to each name, from what `cmd wifi` listed.
     *
     * [previous] is kept when the shell's answer is empty while the privileged read says networks exist. A read taken
     * in the moment after a forget has come back with no rows at all - as has a status read with no output whatsoever,
     * which is what the log showed on a device - and taking any of those as the truth would disable every action on the
     * screen that has just been told what it forgot, until somebody refreshed it by hand.
     */
    internal fun idsBySsid(
        saved: List<WifiControl.Entry>,
        networks: Int,
        previous: Map<String, Int>,
    ): Map<String, Int> =
        if (saved.isEmpty() && networks > 0) {
            previous
        } else {
            saved.associate { it.ssid.lowercase() to it.id }
        }

    /** The name in `cmd wifi status`, or null when nothing is connected. */
    internal fun connected(printed: String): String? {
        val match = CONNECTED.find(printed) ?: return null
        val name = (match.groupValues[1].ifEmpty { match.groupValues[2] }).trim()
        return name
            .takeIf { it.isNotEmpty() }
            // What the platform prints when the radio is on and nothing is joined.
            ?.takeIf { !it.startsWith("<") }
    }

    /** The security type `connect-network` wants, from the label the read worked out. */
    internal fun type(security: String): String =
        when {
            security.startsWith("WPA3") -> "wpa3"
            security.startsWith("WPA2") || security.startsWith("WPA") -> "wpa2"
            security.startsWith("WEP") -> "wep"
            security.equals("OWE", ignoreCase = true) -> "owe"
            else -> "open"
        }

    /**
     * A shell word for an argument, quoted when it needs to be.
     *
     * An SSID is a name somebody else chose and a passphrase is whatever was typed, so both can hold a space, a quote
     * or a `$`. Single quotes are what a shell takes literally; the only character they cannot hold is the one that
     * ends them, which is written as a closed quote, an escaped quote and a reopened one.
     */
    internal fun quote(word: String): String = "'" + word.replace("'", "'\\''") + "'"

    private val TWO_OR_MORE_SPACES = Regex("\\s{2,}")

    /** `SSID: "name"`, or the bare form older builds print. */
    private val CONNECTED = Regex("""SSID:\s*(?:"([^"]*)"|([^,]+))""")
}
