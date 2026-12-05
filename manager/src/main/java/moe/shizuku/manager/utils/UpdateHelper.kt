package moe.shizuku.manager.utils

import android.widget.Toast
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings

object UpdateHelper {
    private val app = ShizukuApplication.application
    private val appContext = ShizukuApplication.appContext

    private val json = Json { ignoreUnknownKeys = true }

    data class Version(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val commit: Int,
    ) : Comparable<Version> {
        override fun compareTo(other: Version): Int =
            compareValuesBy(
                this,
                other,
                { it.major },
                { it.minor },
                { it.patch },
                { it.commit },
            )

        override fun toString(): String = if (commit == 0) "$major.$minor.$patch" else "$major.$minor.$patch.r$commit"

        companion object {
            private val PATTERN = Regex("""(\d+)\.(\d+)\.(\d+)(?:\.r(\d+))?""")

            fun parse(tag: String): Version? {
                val match = PATTERN.find(tag) ?: return null
                val (major, minor, patch) = match.destructured
                // The last group is the optional commit count, empty when the tag has none.
                val commit = match.groupValues.last().toIntOrNull() ?: 0
                return Version(major.toInt(), minor.toInt(), patch.toInt(), commit)
            }
        }
    }

    data class Release(
        val version: Version,
        val filename: String,
        val url: String,
        val digest: String,
    )

    @Serializable
    data class GitHubRelease(
        @SerialName("tag_name") val tagName: String,
        val prerelease: Boolean,
        val assets: List<GitHubAsset>,
    )

    @Serializable
    data class GitHubAsset(
        val name: String,
        @SerialName("browser_download_url") val browserDownloadUrl: String,
        val digest: String,
    )

    private lateinit var latestRelease: Release
    private var fetchedAt = 0L

    /**
     * The outcome of one check. Keeping the failure separate from "nothing newer" is what lets the UI say why a check
     * did not happen, such as a rate-limited or offline one.
     */
    sealed interface CheckResult {
        data object UpToDate : CheckResult

        data class Available(val release: Release) : CheckResult

        data class Failed(val message: String) : CheckResult
    }

    /** A check that failed for a reason worth showing the user, unlike a plain [Exception]. */
    private class UpdateCheckException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private fun showToast(message: CharSequence, long: Boolean = false) =
        Toast.makeText(
                appContext,
                message,
                if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
            )
            .show()

    suspend fun checkAndInstallUpdates() {
        when (val result = check()) {
            is CheckResult.Available -> update()
            is CheckResult.UpToDate -> showToast(appContext.getString(R.string.update_latest_installed))
            is CheckResult.Failed -> showToast(result.message, long = true)
        }
    }

    fun isCheckForUpdatesEnabled(): Boolean = ShizukuSettings.getUpdateMode() != ShizukuSettings.UpdateMode.OFF

    /** A background check: it reports through its result, so it never toasts on its own. */
    suspend fun isNewUpdateAvailable(): Boolean {
        val lastPromptedVersion =
            Version.parse(ShizukuSettings.getLastPromptedVersion()) ?: Version.parse(getVersionName()) ?: return false
        val result = check()
        return result is CheckResult.Available && result.release.version > lastPromptedVersion
    }

    /** A background check as well, used as [update]'s guard; failures are swallowed. */
    suspend fun isUpdateAvailable(): Boolean = check() is CheckResult.Available

    /**
     * Checks for a release and posts one notification about it.
     *
     * The home screen's prompt has its own record: opening the app and seeing that card must not count as having seen a
     * notification, and a notification must not take the card away. The version is recorded only after the post
     * succeeds, so a denied notification permission can be granted later and the next check will offer it again.
     */
    suspend fun checkAndNotify(): Boolean {
        if (!isCheckForUpdatesEnabled()) {
            UpdateNotifier.cancel(appContext)
            return false
        }

        return when (val result = check()) {
            is CheckResult.Available -> notifyOnce(result.release)
            is CheckResult.UpToDate -> {
                UpdateNotifier.cancel(appContext)
                false
            }
            is CheckResult.Failed -> false
        }
    }

    private fun notifyOnce(release: Release): Boolean {
        val version = release.version.toString()
        val lastNotified = Version.parse(ShizukuSettings.getLastNotifiedUpdate())
        val posted =
            (lastNotified == null || release.version > lastNotified) && UpdateNotifier.notify(appContext, version)
        if (posted) ShizukuSettings.setLastNotifiedUpdate(version)
        return posted
    }

    /**
     * Asks GitHub for the newest release and compares it with the running version. Every failure is turned into a
     * message instead of an exception so callers can tell a real "up to date" apart from a check that never happened.
     */
    // Every failure is a result here, by design: the cause of one worth showing is an UpdateCheckException.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun check(): CheckResult =
        try {
            val current = Version.parse(getVersionName())
            val latest = fetchLatestRelease()
            if (current == null || latest.version <= current) CheckResult.UpToDate else CheckResult.Available(latest)
        } catch (e: UpdateCheckException) {
            CheckResult.Failed(e.message ?: appContext.getString(R.string.update_check_failed))
        } catch (e: Exception) {
            CheckResult.Failed(appContext.getString(R.string.update_check_failed))
        }

    fun updateLastPromptedVersion() = ShizukuSettings.setLastPromptedVersion(latestRelease.version.toString())

    /**
     * Forgets that this version has been offered, so the next check offers it again.
     *
     * The prompt is recorded the moment it is shown - that is what keeps it from nagging - and a failed attempt must
     * not spend that record: a refused install (no permission to install unknown apps is the usual one) would otherwise
     * leave the version marked as dealt with, and the update would never come back. Any failure on the way to an
     * install hands the offer back.
     */
    fun clearPromptedVersion() {
        // Said out loud because the symptom it answers is "the update disappeared" and nothing else
        // on the phone would show why it is back.
        Diag.info(
            "UpdateHelper",
            "the update offer was handed back after an attempt that did not install",
        )
        ShizukuSettings.setLastPromptedVersion("")
    }

    suspend fun update() {
        if (!::latestRelease.isInitialized && !isUpdateAvailable()) return

        showToast(appContext.getString(R.string.update_downloading))

        val apk = prepareApk()
        when {
            apk == null -> clearPromptedVersion()
            // The server first: it installs the same file with no confirmation, because it runs as
            // shell. The session installer below is what a phone without a running server gets, and
            // for an app that cannot hold INSTALL_PACKAGES that one always stops at the system's
            // dialog - there is no version of it that does not.
            installWithShizuku(apk) -> {
                Diag.info("UpdateHelper", "the update was installed through the server, with no prompt")
                UpdateNotifier.cancel(appContext)
                showToast(appContext.getString(R.string.update_success))
            }
            else ->
                appContext.installPackage(apk) { isSuccess, _ ->
                    showToast(appContext.getString(if (isSuccess) R.string.update_success else R.string.update_failed))
                    if (isSuccess) UpdateNotifier.cancel(appContext)
                    // The card that offered this update is gone from the home screen either way, and on a
                    // refusal the offer has to come back: see [clearPromptedVersion].
                    if (!isSuccess) clearPromptedVersion()
                }
        }
    }

    /** The release ready to install, or null after telling the user why there is none. */
    private suspend fun prepareApk(): File? {
        val downloaded =
            latestRelease.download()
                ?: run {
                    showToast(appContext.getString(R.string.update_download_failed))
                    return null
                }
        return asThisPackage(downloaded)
            ?: run {
                showToast(appContext.getString(R.string.update_failed))
                null
            }
    }

    /**
     * The downloaded release under this app's package name, rebuilt when this copy is hidden under another one; null
     * when the rebuild fails.
     */
    // The repackaging libraries throw whatever their parsers meet; any failure means there is nothing to install.
    @Suppress("TooGenericExceptionCaught")
    private fun asThisPackage(apk: File): File? {
        val pm = appContext.packageManager
        val apkPackageName = pm.getPackageArchiveInfo(apk.path, 0)?.packageName
        if (app.packageName == apkPackageName) return apk
        return try {
            // The name this copy is listed under goes with it: rebuilding the copy rebuilds the label too, and an
            // update that quietly put this app's name back would undo what the user chose when they hid.
            apk.changePackageName(
                app.packageName,
                displayName =
                    displayNameToKeep(
                        currentLabel = app.applicationInfo.loadLabel(pm).toString(),
                        appName = appContext.getString(R.string.app_name),
                    ),
            )
        } catch (e: Exception) {
            Diag.warn("UpdateHelper", "could not rebuild the update as $apkPackageName", e)
            null
        }
    }

    /**
     * Installs [apk] through the server, answering whether it did.
     *
     * The APK goes to `pm install` over stdin (`-S` takes the byte count), which is the one way to hand it a file that
     * leaves nothing behind: a copy in shared storage would be a second 36 MB of the same APK sitting in the app's
     * directory after every update. `-d` is there because a downgrade is a legitimate update on a phone that has moved
     * back to a release.
     *
     * False on any failure - no server, no permission, a refused install - and the caller falls back to the session
     * installer, which asks the user instead.
     */
    // A remote process: its calls are binder calls, which rethrow whatever the server threw.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun installWithShizuku(apk: File): Boolean =
        withContext(Dispatchers.IO) {
            val process = newShellProcess("pm install -r -d -S ${apk.length()}") ?: return@withContext false

            try {
                process.outputStream.use { out -> apk.inputStream().use { it.copyTo(out) } }
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor()

                val installed = output.contains("Success")
                if (!installed) {
                    Diag.warn(
                        "UpdateHelper",
                        "the server did not install the update: ${output.trim().takeLast(INSTALL_OUTPUT_TAIL)}",
                    )
                }
                installed
            } catch (e: Exception) {
                Diag.warn("UpdateHelper", "the server could not install the update", e)
                false
            } finally {
                runCatching { process.destroy() }
            }
        }

    /**
     * How long a successful response is reused for. The home screen asks on every visit and GitHub allows 60
     * unauthenticated requests an hour per address, so without this a handful of tab switches is enough to earn a rate
     * limit.
     */
    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    /** How much of `pm install`'s output a refusal keeps in the log. */
    private const val INSTALL_OUTPUT_TAIL = 300

    /** GitHub answers an exhausted rate limit with 403, or 429. */
    private const val HTTP_TOO_MANY_REQUESTS = 429

    /** Beyond this the reset time is not worth telling. */
    private const val MAX_RATE_LIMIT_WAIT_MINUTES = 120L

    private const val RELEASES_URL = "https://api.github.com/repos/kasimeka/kirizuku/releases"

    private suspend fun fetchLatestRelease(useCache: Boolean = true): Release =
        withContext(Dispatchers.IO) {
            if (useCache && ::latestRelease.isInitialized && System.currentTimeMillis() - fetchedAt < CACHE_TTL_MS) {
                return@withContext latestRelease
            }

            try {
                requestLatestRelease().also {
                    latestRelease = it
                    fetchedAt = System.currentTimeMillis()
                }
            } catch (e: UpdateCheckException) {
                throw e
            } catch (e: IOException) {
                // No network, DNS failure, TLS trouble: the check never reached GitHub.
                throw UpdateCheckException(appContext.getString(R.string.update_check_offline), e)
            }
        }

    private fun requestLatestRelease(): Release {
        val body =
            SimpleHttp.get(url = RELEASES_URL, headers = mapOf("Accept" to "application/vnd.github+json"))
                .use(::releaseListBody)
        return newestRelease(decodeReleases(body))
            ?: throw UpdateCheckException(appContext.getString(R.string.update_check_no_release))
    }

    private fun releaseListBody(response: SimpleHttp.Response): String {
        if (response.isSuccessful) return response.string()
        // An exhausted rate limit comes back with a JSON object describing the limit rather than the release list, so
        // the body cannot be decoded as one. Say so instead of reporting a generic failure.
        val message =
            if (response.code == HttpURLConnection.HTTP_FORBIDDEN || response.code == HTTP_TOO_MANY_REQUESTS) {
                rateLimitMessage(response)
            } else {
                appContext.getString(R.string.update_check_http_error, response.code)
            }
        throw UpdateCheckException(message)
    }

    private fun decodeReleases(body: String): List<GitHubRelease> =
        try {
            json.decodeFromString<List<GitHubRelease>>(body)
        } catch (e: SerializationException) {
            throw UpdateCheckException(appContext.getString(R.string.update_check_failed), e)
        }

    private fun newestRelease(releases: List<GitHubRelease>): Release? =
        releases
            .filter { ShizukuSettings.getUpdateMode() == ShizukuSettings.UpdateMode.BETA || !it.prerelease }
            .mapNotNull(::toRelease)
            .maxByOrNull { it.version }

    private fun toRelease(release: GitHubRelease): Release? {
        val version = Version.parse(release.tagName) ?: return null
        // Each release carries the debug APK as well, and the API lists it first, so prefer the one that is not debug:
        // it is the only one signed with the release key and able to install over this build.
        val asset =
            release.assets.firstOrNull { it.name.endsWith(".apk") && !it.name.endsWith("-debug.apk") }
                ?: release.assets.firstOrNull { it.name.endsWith(".apk") }
                ?: return null
        return Release(version = version, filename = asset.name, url = asset.browserDownloadUrl, digest = asset.digest)
    }

    private fun rateLimitMessage(response: SimpleHttp.Response): String {
        val minutes =
            response.header("X-RateLimit-Reset")?.toLongOrNull()?.let { resetSeconds ->
                TimeUnit.MILLISECONDS.toMinutes(TimeUnit.SECONDS.toMillis(resetSeconds) - System.currentTimeMillis())
            }
        return if (minutes != null && minutes in 1L..MAX_RATE_LIMIT_WAIT_MINUTES) {
            appContext.getString(R.string.update_check_rate_limited_minutes, minutes)
        } else {
            appContext.getString(R.string.update_check_rate_limited)
        }
    }

    /** The downloaded APK, or null when it could not be fetched or does not match the digest GitHub reports. */
    private suspend fun Release.download(): File? =
        withContext(Dispatchers.IO) {
            val apkFile = File(appContext.cacheDir, filename)
            try {
                SimpleHttp.get(url).use { response -> apkFile.outputStream().use { response.byteStream().copyTo(it) } }
            } catch (e: IOException) {
                Diag.warn("UpdateHelper", "could not download the update", e)
                return@withContext null
            }

            if ("sha256:" + apkFile.sha256() == digest) {
                apkFile
            } else {
                Diag.warn("UpdateHelper", "the downloaded update does not match the digest GitHub reports")
                null
            }
        }

    private fun File.sha256(): String {
        val bytes = readBytes()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
