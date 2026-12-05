package moe.shizuku.manager.manage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.util.Log
import androidx.annotation.StringRes
import java.security.MessageDigest
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand

private const val TAG = "PackageTools"

/** `PermissionInfo.PROTECTION_INTERNAL`, which the SDK only exposes from API 33. */
private const val PROTECTION_INTERNAL = 4

/** How much of the signing certificate's SHA-256 the detail screen shows, in hex digits. */
private const val SIGNATURE_DIGITS = 32

/** Protected enough that granting it hands the app real power over the device. */
private val DANGEROUS_GRANTS =
    setOf(
        "android.permission.INSTALL_PACKAGES",
        "android.permission.DELETE_PACKAGES",
        "android.permission.READ_LOGS",
        "android.permission.WRITE_SECURE_SETTINGS",
        "android.permission.CHANGE_COMPONENT_ENABLED_STATE",
        "android.permission.FORCE_STOP_PACKAGES",
        "android.permission.MANAGE_USB",
        "android.permission.DUMP",
        "android.permission.PACKAGE_USAGE_STATS",
    )

/** Which half of the detail screen a permission belongs to. */
enum class PermissionKind {
    PRIVILEGED,
    RUNTIME,
}

/**
 * One permission an app declares.
 *
 * [changeable] is the honest part: adb (and so Shizuku) can only change a permission the platform marks as
 * *development* or *dangerous*. Everything else a plain `signature` permission, for instance is shown because the app
 * asked for it, but the switch is disabled rather than left to fail.
 */
data class AppPermission(
    val name: String,
    val short: String,
    val kind: PermissionKind,
    val granted: Boolean,
    val changeable: Boolean,
    val protection: String,
    val dangerous: Boolean,
)

enum class OpMode(val id: String) {
    DEFAULT("default"),
    ALLOW("allow"),
    IGNORE("ignore"),
    DENY("deny");

    companion object {
        fun from(value: String?): OpMode = entries.firstOrNull { it.id == value?.lowercase() } ?: DEFAULT
    }
}

data class AppOp(
    val name: String,
    /** Already resolved: an op the app does not describe is named after the platform's name. */
    val label: String,
    /** What it does, for the ops worth a sentence; null for the rest. */
    val note: String?,
    val mode: OpMode,
)

/** One curated app op that the batch editor can apply to selected apps. */
data class AppOpChoice(
    val name: String,
    @param:StringRes val label: Int,
    @param:StringRes val note: Int,
)

/**
 * The app standby buckets, least to most restricted.
 *
 * [settable] marks the one bucket adb cannot assign: an app lands in "exempted" because the system put it there (it is
 * on the battery optimisation exemption list), so it is reported but never offered as a choice and `am
 * set-standby-bucket <pkg> exempted` silently does nothing, which is why it is worth saying so rather than letting a
 * switch lie.
 */
enum class StandbyBucket(
    val id: String,
    @param:StringRes val label: Int,
    @param:StringRes val note: Int,
    val settable: Boolean = true,
) {
    EXEMPTED(
        "exempted",
        R.string.app_bucket_exempted,
        R.string.app_bucket_exempted_note,
        settable = false,
    ),
    ACTIVE("active", R.string.app_bucket_active, R.string.app_bucket_active_note),
    WORKING_SET("working_set", R.string.default_label, R.string.app_bucket_default_note),
    FREQUENT("frequent", R.string.app_bucket_frequent, R.string.app_bucket_frequent_note),
    RARE("rare", R.string.app_bucket_rare, R.string.app_bucket_rare_note),
    RESTRICTED("restricted", R.string.app_bucket_restricted, R.string.app_bucket_restricted_note),
    NEVER("never", R.string.app_bucket_never, R.string.app_bucket_never_note);

    companion object {
        /**
         * `am get-standby-bucket` answers with the bucket number, and the names are accepted too both are read, because
         * the answer has changed shape across releases.
         */
        fun from(raw: String?): StandbyBucket? =
            when (raw?.trim()?.lowercase()) {
                "5",
                "exempted" -> EXEMPTED
                "10",
                "active" -> ACTIVE
                "20",
                "working_set",
                "working",
                "default" -> WORKING_SET
                "30",
                "frequent" -> FREQUENT
                "40",
                "rare" -> RARE
                "45",
                "restricted" -> RESTRICTED
                "50",
                "never" -> NEVER
                else -> null
            }
    }
}

/** Everything the detail screen shows, read in one pass. */
data class AppDetail(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val uid: Int,
    val targetSdk: Int,
    val minSdk: Int,
    val abi: String?,
    val dataDir: String?,
    val signature: String?,
    val installer: String?,
    val debuggable: Boolean,
    val backupAllowed: Boolean,
    val systemApp: Boolean,
    val uninstalled: Boolean,
    val suspended: Boolean,
    val enabled: Boolean,
    val firstInstall: Long,
    val lastUpdate: Long,
    val hasLauncher: Boolean,
    val permissions: List<AppPermission>,
    val ops: List<AppOp>,
    val bucket: StandbyBucket?,
    val batteryUnrestricted: Boolean,

    /**
     * Whether the platform is dropping this app's traffic. Null when nothing could be asked: the answer needs a running
     * server.
     */
    val networkBlocked: Boolean?,

    /** The app's rotation mode. Null on a platform without the Android 16 rotation feature. */
    val rotationMode: RotationMode?,
)

/**
 * The app ops worth exposing, in the order they are shown.
 *
 * Chosen rather than complete: the platform has hundreds and most of them are noise, or are the same switch as a
 * runtime permission that the permissions section above already offers. These are the ones with an effect somebody can
 * describe in a sentence and expect, and every one of them was measured changing through adb before it was listed.
 *
 * The camera and the microphone are here for a reason worth stating, since the permission section already covers both:
 * revoking a permission is visible to the app and makes it ask again, while denying the *op* underneath leaves the
 * permission granted and makes the data come back empty. That is the switch for an app that will not take no for an
 * answer.
 */
internal val APP_OPS =
    listOf(
        AppOpChoice("RUN_IN_BACKGROUND", R.string.app_op_background, R.string.app_op_background_note),
        // The blunter half of the same question, and the one autostart managers reach for: it
        // denies background execution whether or not the app is on screen, which takes its boot
        // receivers with it. They are separate ops because the platform treats them that way, and
        // the pairing is worth keeping visible: denying one is a decision about how an app may run,
        // not a setting that quietly does the same thing twice.
        AppOpChoice("RUN_ANY_IN_BACKGROUND", R.string.app_op_any_background, R.string.app_op_any_background_note),
        AppOpChoice("START_FOREGROUND", R.string.app_op_foreground, R.string.app_op_foreground_note),
        AppOpChoice("WAKE_LOCK", R.string.app_op_wake_lock, R.string.app_op_wake_lock_note),
        AppOpChoice("POST_NOTIFICATION", R.string.app_op_notifications, R.string.app_op_notifications_note),
        AppOpChoice("READ_CLIPBOARD", R.string.app_op_clipboard, R.string.app_op_clipboard_note),
        AppOpChoice("SYSTEM_ALERT_WINDOW", R.string.app_op_overlay, R.string.app_op_overlay_note),
        AppOpChoice("REQUEST_INSTALL_PACKAGES", R.string.app_op_install, R.string.app_op_install_note),
        AppOpChoice("TOAST_WINDOW", R.string.app_op_toast, R.string.app_op_toast_note),
        AppOpChoice("PROJECT_MEDIA", R.string.app_op_project_media, R.string.app_op_project_media_note),
        AppOpChoice("RECORD_AUDIO", R.string.app_op_record_audio, R.string.app_op_record_audio_note),
        AppOpChoice("CAMERA", R.string.app_op_camera, R.string.app_op_camera_note),
        AppOpChoice("VIBRATE", R.string.vibrate, R.string.app_op_vibrate_note),
        AppOpChoice("MOCK_LOCATION", R.string.app_op_mock_location, R.string.app_op_mock_location_note),
        AppOpChoice("PICTURE_IN_PICTURE", R.string.app_op_pip, R.string.app_op_pip_note),
    )

/*
 * Not in that list, because the platform refuses to let adb change them measured, not
 * assumed: `cmd appops set ... allow` exits 0 and the op reads back unchanged for
 * SCHEDULE_EXACT_ALARM, WRITE_SETTINGS, MANAGE_EXTERNAL_STORAGE and GET_USAGE_STATS. They
 * are special access in system settings now, which is also where the user has to go for
 * them. Offering a switch that silently does nothing would be worse than not offering it,
 * and the App ops section says so instead.
 */

object PackageTools {

    // ---- reading -----------------------------------------------------------------

    /**
     * Reads one app. Local package-manager calls where they exist, because they do not need the server and cannot fail
     * because it is down; the three facts that only shell can read (ops, bucket, battery exemption) come back empty
     * when it is.
     */
    fun loadDetail(context: Context, packageName: String): AppDetail? {
        val pm = context.packageManager
        val flags =
            PackageManager.GET_PERMISSIONS or
                PackageManager.MATCH_UNINSTALLED_PACKAGES or
                // Without it `signingInfo` comes back null and the signature reads as missing rather than as unread.
                PackageManager.GET_SIGNING_CERTIFICATES

        // Through [InstalledPackages], not this app's package manager: a package the shell listed
        // may be one this app cannot look up, and a row that opens onto "not found" is worse than
        // a row that was never there.
        val info = InstalledPackages.one(context, packageName, flags) ?: return null

        val ai = info.applicationInfo
        val uninstalled = ai == null
        val label = runCatching { ai?.loadLabel(pm)?.toString() ?: packageName }.getOrDefault(packageName)

        val running = ShizukuStateMachine.isRunning()

        return AppDetail(
            packageName = packageName,
            label = label,
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            uid = ai?.uid ?: 0,
            targetSdk = ai?.targetSdkVersion ?: 0,
            minSdk = ai?.minSdkVersion ?: 0,
            abi = abiOf(ai),
            dataDir = ai?.dataDir,
            signature = signatureOf(info),
            installer = installerOf(context, packageName),
            debuggable = ai.hasFlag(ApplicationInfo.FLAG_DEBUGGABLE),
            backupAllowed = ai.hasFlag(ApplicationInfo.FLAG_ALLOW_BACKUP),
            systemApp = ai.hasFlag(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP),
            uninstalled = uninstalled,
            suspended = ai.hasFlag(ApplicationInfo.FLAG_SUSPENDED),
            enabled = ai?.enabled == true,
            firstInstall = info.firstInstallTime,
            lastUpdate = info.lastUpdateTime,
            hasLauncher = runCatching { pm.getLaunchIntentForPackage(packageName) != null }.getOrDefault(false),
            permissions = permissionsOf(pm, info),
            ops = if (running) AppOps.readOps(context, packageName) else emptyList(),
            bucket = if (running) readBucket(packageName) else null,
            batteryUnrestricted = running && isBatteryUnrestricted(packageName),
            networkBlocked = if (running) AppFirewall.readNetworkBlockedForDisplay(context, packageName) else null,
            rotationMode = if (RotationOverride.isSupported()) RotationOverride.modeFor(packageName) else null,
        )
    }

    private fun ApplicationInfo?.hasFlag(flag: Int): Boolean = this != null && (flags and flag) != 0

    /**
     * Splits the declared permissions in two and works out what can be changed.
     *
     * The classification comes from the platform's own [PermissionInfo] rather than a list we maintain: a release that
     * adds a permission should not need a release of ours. The curated names are only a fallback for permissions the
     * package manager will not describe to us (some signature permissions of other packages are not readable from an
     * app), so a known-important one is still shown instead of silently dropped.
     */
    private fun permissionsOf(pm: PackageManager, info: PackageInfo): List<AppPermission> {
        val declared = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: IntArray(0)

        return declared
            .mapIndexedNotNull { i, name ->
                name?.let {
                    permissionOf(pm, it, flags.getOrElse(i) { 0 } and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0)
                }
            }
            .sortedWith(compareBy({ it.kind != PermissionKind.PRIVILEGED }, { it.short }))
    }

    /** One declared permission, or null for one that is neither runtime nor privileged. */
    private fun permissionOf(pm: PackageManager, name: String, granted: Boolean): AppPermission? {
        val pi = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
        val base = pi?.protection ?: 0
        val protectionFlags = pi?.protectionFlags ?: 0
        val development = protectionFlags and PermissionInfo.PROTECTION_FLAG_DEVELOPMENT != 0
        val privileged = protectionFlags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED != 0
        val dangerous = base == PermissionInfo.PROTECTION_DANGEROUS
        val signature = base == PermissionInfo.PROTECTION_SIGNATURE
        val internal = base == PROTECTION_INTERNAL

        val known = name in DANGEROUS_GRANTS
        val kind =
            when {
                dangerous -> PermissionKind.RUNTIME
                signature || privileged || internal || development -> PermissionKind.PRIVILEGED
                // Nothing to go on, but we know this one matters.
                known -> PermissionKind.PRIVILEGED
                else -> null
            }

        return kind?.let {
            AppPermission(
                name = name,
                short = name.substringAfterLast('.'),
                kind = it,
                granted = granted,
                // What adb is actually allowed to change. Everything else is shown
                // read-only instead of pretending a toggle would work.
                changeable = development || (dangerous && pi != null),
                protection = protectionLabel(base, development, privileged, dangerous, pi),
                dangerous = dangerous || known,
            )
        }
    }

    private fun protectionLabel(
        base: Int,
        development: Boolean,
        privileged: Boolean,
        dangerous: Boolean,
        pi: PermissionInfo?,
    ): String {
        if (pi == null) return "unknown"
        val parts = ArrayList<String>(3)
        parts.add(
            when {
                dangerous -> "dangerous"
                base == PermissionInfo.PROTECTION_SIGNATURE -> "signature"
                base == PROTECTION_INTERNAL -> "internal"
                else -> "normal"
            }
        )
        if (privileged) parts.add("privileged")
        if (development) parts.add("development")
        return parts.joinToString("|")
    }

    private fun readBucket(packageName: String): StandbyBucket? =
        StandbyBucket.from(runShellCommand("am get-standby-bucket $packageName"))

    private fun isBatteryUnrestricted(packageName: String): Boolean {
        val output = runShellCommand("dumpsys deviceidle whitelist") ?: return false
        // Lines are "<list>,<package>", where the list is "system" or "user".
        return output.lineSequence().any {
            it.trim().substringAfter(',', "").trim() == packageName
        }
    }

    /**
     * The ABI the app was installed for, taken from the directory its native libraries were unpacked into
     * (`.../lib/arm64`). `ApplicationInfo.primaryCpuAbi` holds the same answer but is not part of the public SDK, and
     * the APK path does not mention it on Android 11+ the libraries sit beside the APK rather than inside its path.
     *
     * Null means the app ships no native code, which the row shows as nothing to report.
     */
    private fun abiOf(ai: ApplicationInfo?): String? =
        ai?.nativeLibraryDir?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    private fun signatureOf(info: PackageInfo): String? =
        runCatching {
                val bytes = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return null

                MessageDigest.getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                    .take(SIGNATURE_DIGITS) + "…"
            }
            .getOrNull()

    private fun installerOf(context: Context, packageName: String): String? =
        runCatching { context.packageManager.getInstallSourceInfo(packageName).installingPackageName }.getOrNull()

    /** The permission state as the platform reports it the only answer worth trusting. */
    private fun granted(context: Context, packageName: String, permission: String): Boolean? =
        runCatching {
                // Read as the shell, like the list that named the app: a package this app cannot see
                // is one whose declared permissions it cannot read either, and the answer would be a
                // null that reads as "not granted" rather than as "could not tell".
                val info =
                    InstalledPackages.one(context, packageName, PackageManager.GET_PERMISSIONS)
                        ?: return@runCatching null
                val declared = info.requestedPermissions ?: return@runCatching null
                val flags = info.requestedPermissionsFlags ?: return@runCatching null
                val index = declared.indexOf(permission)
                if (index < 0) return@runCatching null
                flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            }
            .getOrNull()

    // ---- writing -----------------------------------------------------------------

    /**
     * Grants or revokes one permission, and reports what actually happened.
     *
     * The IPC call is tried first because it is the same call `pm` makes, without the process. But it can land on a
     * permission the platform refuses to change, and some releases answer a refused change with silence so the
     * permission's own state is what decides the result, not the call's return, and the shell is tried as a second
     * opinion before giving up.
     */
    fun setPermission(context: Context, packageName: String, permission: String, grant: Boolean): Boolean {
        if (!ShizukuStateMachine.isRunning()) return false
        val userId = UserHandleCompat.myUserId()

        runCatching {
            if (grant) ShizukuSystemApis.grantRuntimePermission(packageName, permission, userId)
            else ShizukuSystemApis.revokeRuntimePermission(packageName, permission, userId)
        }
        if (granted(context, packageName, permission) == grant) return true

        val verb = if (grant) "grant" else "revoke"
        shellOk("pm $verb --user $userId $packageName $permission")
        return granted(context, packageName, permission) == grant
    }

    fun setBucket(packageName: String, bucket: StandbyBucket): Boolean {
        shellOk("am set-standby-bucket $packageName ${bucket.id}")
        return readBucket(packageName) == bucket
    }

    fun setBatteryUnrestricted(packageName: String, unrestricted: Boolean): Boolean {
        val sign = if (unrestricted) "+" else "-"
        // The two entry points that exist across the range we support; the second is the
        // newer one and is where the first goes missing.
        val ran =
            shellOk("dumpsys deviceidle whitelist $sign$packageName") ||
                shellOk("cmd deviceidle whitelist $sign$packageName")
        return ran && isBatteryUnrestricted(packageName) == unrestricted
    }

    fun forceStop(packageName: String): Boolean = shellOk("am force-stop $packageName")

    fun clearData(packageName: String): Boolean = shellOk("pm clear --user ${UserHandleCompat.myUserId()} $packageName")

    fun setSuspended(packageName: String, suspended: Boolean): Boolean {
        val verb = if (suspended) "suspend" else "unsuspend"
        return shellOk("pm $verb --user ${UserHandleCompat.myUserId()} $packageName")
    }

    /**
     * Disabling is a state change the package manager reports back, so [setDisabled] can check it landed instead of
     * trusting the command's exit code alone.
     */
    fun setDisabled(context: Context, packageName: String, disabled: Boolean): Boolean {
        val userId = UserHandleCompat.myUserId()
        val verb = if (disabled) "disable-user" else "enable"
        shellOk("pm $verb --user $userId $packageName")
        val now =
            runCatching {
                    context.packageManager.getApplicationInfo(packageName, 0).enabled
                }
                .getOrNull() ?: return false
        return now != disabled
    }

    fun uninstallForUser(context: Context, packageName: String): Boolean {
        val userId = UserHandleCompat.myUserId()
        shellOk("pm uninstall --user $userId $packageName")
        return runCatching {
                context.packageManager.getApplicationInfo(packageName, 0)
                false
            }
            .getOrDefault(true)
    }

    fun restoreSystemApp(context: Context, packageName: String): Boolean {
        val userId = UserHandleCompat.myUserId()
        shellOk("pm install-existing --user $userId $packageName")
        return runCatching {
                context.packageManager.getApplicationInfo(packageName, 0)
                true
            }
            .getOrDefault(false)
    }
}

// ---- shell plumbing ----------------------------------------------------------

/**
 * Runs [cmd] and reports its exit code.
 *
 * [runShellCommand] returns the output, which is nothing at all for the commands that matter here `am force-stop`
 * prints nothing on success, so an empty answer cannot be told from a failure. Asking the shell for the status instead
 * makes success and failure distinguishable, which is what lets a row say "it did not work" honestly.
 */
private fun shellExit(cmd: String): Int? =
    runShellCommand("{ $cmd ; } > /dev/null 2>&1; echo \$?")
        ?.lineSequence()
        ?.lastOrNull { it.isNotBlank() }
        ?.trim()
        ?.toIntOrNull()

internal fun shellOk(cmd: String): Boolean {
    val code = shellExit(cmd)
    if (code != 0) Log.w(TAG, "Shell command failed ($code): $cmd")
    return code == 0
}
