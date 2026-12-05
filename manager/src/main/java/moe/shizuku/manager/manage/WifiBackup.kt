package moe.shizuku.manager.manage

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * The saved networks as a file, and back again.
 *
 * The shape is the one the app this screen was ported from writes, rather than one of our own: a bare JSON array of
 * `{ssid, security, password}`, where `security` is the list of security types the network is saved with. A file
 * exported by either app can therefore be read by the other, and that is worth more than a format with our name on it.
 *
 * Two wrappings sit on top of that text, both also theirs so the two stay interchangeable: gzip, and a password. The
 * password one is a container rather than a rewritten file - the format byte, a salt, an initialisation vector and the
 * ciphertext - because the thing being encrypted may be either of the others, and because a header that says how to
 * read the rest is what lets a reader tell an encrypted file from a plain one at all.
 *
 * Passwords here are all about the file and never about the phone: nothing is derived from the device, no key is stored
 * anywhere, and losing the password loses the file. That is the honest trade for an export whose whole contents are
 * other people's wifi keys.
 */
object WifiBackup {

    /** One network in a file: everything needed to put it back on a phone. */
    data class Network(
        val ssid: String,
        val password: String,
        val security: String,
        /** Their field, kept on import: a hidden network is added with the platform's flag. */
        val hidden: Boolean = false,
        /** Their field, kept on import: a network that may not be joined on its own. */
        val autojoin: Boolean = true,
    )

    /** What a file holds before anything is done to it. */
    enum class Format {
        PLAIN,
        COMPRESSED,
    }

    /** How a file is wrapped, told apart by its own first bytes rather than by its name. */
    enum class Kind {
        TEXT,
        GZIP,
        ENCRYPTED,

        /** Not one of the three: an empty file, or something that is not from here at all. */
        UNKNOWN,
    }

    /** What came out of a file. */
    sealed interface Decoded {
        data class Networks(val networks: List<Network>) : Decoded

        /** It is encrypted and no password was given: ask, then try again with one. */
        object NeedsPassword : Decoded

        /** The wrong password, or not one of these files at all. */
        object Failed : Decoded
    }

    private const val SPACE = ' '.code.toByte()
    private const val TAB = '\t'.code.toByte()
    private const val NEWLINE = '\n'.code.toByte()
    private const val RETURN = '\r'.code.toByte()
    private const val OPEN_BRACKET = '['.code.toByte()
    private const val OPEN_BRACE = '{'.code.toByte()

    /** What a file is, from its first bytes. */
    fun kind(bytes: ByteArray): Kind =
        when {
            bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() -> Kind.GZIP
            // Skipping the whitespace a pretty-printed file may open with, so "[ ..." is still text.
            bytes
                .firstOrNull { it != SPACE && it != TAB && it != NEWLINE && it != RETURN }
                ?.let { it == OPEN_BRACKET || it == OPEN_BRACE } == true -> Kind.TEXT

            // A container is a format number, a salt, a vector and a body. Asking for all of that is
            // what keeps any other file that happens to start with a 0 from being reported as one this
            // app should ask a password for.
            bytes.size >= WifiBackupCipher.MIN_CONTAINER_BYTES && bytes[0].toInt() in 0 until Format.entries.size ->
                Kind.ENCRYPTED

            else -> Kind.UNKNOWN
        }

    /** The file to write, encrypted when a password is given. */
    fun encode(networks: List<Network>, format: Format, password: String?): ByteArray {
        val body =
            when (format) {
                Format.PLAIN -> text(networks).toByteArray(Charsets.UTF_8)
                Format.COMPRESSED -> gzip(text(networks).toByteArray(Charsets.UTF_8))
            }

        return if (password.isNullOrEmpty()) body else WifiBackupCipher.encrypt(body, password, format)
    }

    /** What the file holds, or why it could not be read. */
    fun decode(bytes: ByteArray, password: String?): Decoded =
        when (kind(bytes)) {
            Kind.UNKNOWN -> Decoded.Failed
            Kind.ENCRYPTED -> decodeEncrypted(bytes, password)
            Kind.GZIP -> runCatching { gunzip(bytes) }.getOrNull()?.let(::networksOf) ?: Decoded.Failed
            Kind.TEXT -> networksOf(bytes)
        }

    private fun decodeEncrypted(bytes: ByteArray, password: String?): Decoded =
        if (password.isNullOrEmpty()) {
            Decoded.NeedsPassword
        } else {
            WifiBackupCipher.decrypt(bytes, password)?.let { decode(it, password = null) } ?: Decoded.Failed
        }

    private fun networksOf(body: ByteArray): Decoded =
        runCatching { parse(String(body, Charsets.UTF_8)) }.getOrNull()?.let { Decoded.Networks(it) } ?: Decoded.Failed

    /** The name a file is offered with, which is how a person tells two exports apart. */
    fun fileName(format: Format, encrypted: Boolean, stamp: String): String {
        val base =
            when (format) {
                Format.PLAIN -> "json"
                Format.COMPRESSED -> "json.gz"
            }
        return "shizuku-wifi-$stamp.$base" + if (encrypted) ".bin" else ""
    }

    /**
     * The networks as their JSON, so the two apps read each other's files.
     *
     * `security` is an array here because that is the shape being read back: a network can be saved with more than one
     * type, and the platform's own listing prints the second one beside the first. Ours are written from the single
     * label this app worked out, in the names they use.
     */
    internal fun text(networks: List<Network>): String {
        val array = JSONArray()
        networks.forEach { network ->
            array.put(
                JSONObject().apply {
                    put("ssid", network.ssid)
                    put("security", JSONArray().put(securityName(network.security)))
                    put("password", network.password)
                }
            )
        }
        return array.toString()
    }

    /**
     * A file's networks.
     *
     * A bare array is theirs and an object with a `networks` key is ours, and both are read: the point of writing their
     * shape is that neither app has to care which one wrote a file.
     */
    internal fun parse(text: String): List<Network> {
        val trimmed = text.trim()
        val array =
            when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                else -> JSONObject(trimmed).optJSONArray("networks") ?: JSONArray()
            }

        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val ssid = item.optString("ssid").takeIf { it.isNotEmpty() } ?: return@mapNotNull null

            Network(
                ssid = ssid,
                password = item.optString("password"),
                // Ours is a string and theirs is a list of them; either is read as the one label
                // this app has for a security type, which is enough to add the network back.
                security = securityLabel(item.opt("security")),
                hidden = item.optBoolean("hidden", false),
                autojoin = item.optBoolean("autojoin", true),
            )
        }
    }

    /** One security type, from either shape a file can hold, as the label this app shows. */
    internal fun securityLabel(value: Any?): String {
        val first =
            when (value) {
                is JSONArray -> value.optString(0)
                is String -> value
                else -> ""
            }

        // Back to the label this app shows for it, so a network reads the same after a round trip:
        // the file holds their names, and exactly one of them is not spelled the same as ours.
        val name = first.trim().uppercase().ifEmpty { "OPEN" }
        return if (name == "OPEN") "Open" else name
    }

    /** The name their files use for a label of ours. */
    internal fun securityName(label: String): String = label.trim().uppercase().ifEmpty { "OPEN" }

    private fun gzip(content: ByteArray): ByteArray =
        ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(content) }
            out.toByteArray()
        }

    private fun gunzip(content: ByteArray): ByteArray = GZIPInputStream(content.inputStream()).use { it.readBytes() }
}
