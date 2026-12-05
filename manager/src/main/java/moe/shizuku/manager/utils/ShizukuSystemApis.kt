package moe.shizuku.manager.utils

import android.content.pm.PackageInfo
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.PermissionManagerApis
import rikka.hidden.compat.UserManagerApis
import rikka.hidden.compat.util.SystemServiceBinder
import rikka.shizuku.ShizukuBinderWrapper

object ShizukuSystemApis {

    init {
        SystemServiceBinder.setOnGetBinderListener {
            return@setOnGetBinderListener ShizukuBinderWrapper(it)
        }
    }

    private val users = arrayListOf<UserInfoCompat>()

    // A hidden API behind a binder can fail in any way; the current user alone is the answer then.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun readUsers(): List<UserInfoCompat> {
        val currentUserOnly = listOf(UserInfoCompat(UserHandleCompat.myUserId(), "Owner"))
        if (!ShizukuStateMachine.isRunning()) return currentUserOnly
        return try {
            UserManagerApis.getUsers(true, true, true).map { UserInfoCompat(it.id, it.name) }
        } catch (e: Exception) {
            currentUserOnly
        }
    }

    fun getUsers(): List<UserInfoCompat> {
        synchronized(users) {
            if (users.isEmpty()) users.addAll(readUsers())
            return users
        }
    }

    fun getUsersOrNull(): List<UserInfoCompat>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
                UserManagerApis.getUsers(true, true, true).map { ui ->
                    UserInfoCompat(ui.id, ui.name)
                }
            }
            .getOrNull()
    }

    /**
     * One user's record, read as the shell.
     *
     * Success with a null record means the user does not exist, which is the only confirmation a firewall entry for
     * that user can be pruned on. A failed lookup keeps it.
     */
    fun queryUserInfoAsShell(userId: Int): Result<UserInfoCompat?> {
        if (!ShizukuStateMachine.isRunning()) {
            return Result.failure(IllegalStateException("Shizuku is not running"))
        }
        return runCatching {
            UserManagerApis.getUserInfo(userId)?.let { UserInfoCompat(it.id, it.name) }
        }
    }

    /**
     * Every installed package, as the shell sees it.
     *
     * Not through `InstalledPackagesCompat`, whose first act is to try the *caller's* package manager: inside the
     * server that is the system's, and privileged; inside this app it is the app's own, and filtered, so the list would
     * come back missing user apps.
     *
     * `PackageManagerApis` always goes through the service this object wrapped in `init`, so the answer is the shell's
     * whichever process is asking.
     */
    fun getInstalledPackagesAsShell(flags: Long, userId: Int): List<PackageInfo> {
        if (!ShizukuStateMachine.isRunning()) return emptyList()
        return runCatching {
                PackageManagerApis.getInstalledPackagesNoThrow(flags, userId)
            }
            .getOrElse { emptyList() }
    }

    fun getInstalledPackagesAsShellOrNull(flags: Long, userId: Int): List<PackageInfo>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
                PackageManagerApis.getInstalledPackages(flags, userId)?.list
            }
            .getOrNull()
    }

    /**
     * One package's record, read as the shell.
     *
     * The companion to the list above, and needed for the same reason: a list the shell handed over can name a package
     * this app's own package manager cannot look up, so the detail behind a row has to be read the way the row was.
     */
    fun getPackageInfoAsShell(packageName: String, flags: Long, userId: Int): PackageInfo? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
                PackageManagerApis.getPackageInfoNoThrow(packageName, flags, userId)
            }
            .getOrNull()
    }

    fun queryPackageInfoAsShell(
        packageName: String,
        flags: Long,
        userId: Int,
    ): Result<PackageInfo?> {
        if (!ShizukuStateMachine.isRunning()) {
            return Result.failure(IllegalStateException("Shizuku is not running"))
        }
        return runCatching {
            PackageManagerApis.getPackageInfo(packageName, flags, userId)
        }
    }

    fun grantRuntimePermission(packageName: String, permissionName: String, userId: Int) {
        if (!ShizukuStateMachine.isRunning()) return
        PermissionManagerApis.grantRuntimePermission(packageName, permissionName, userId)
    }

    fun revokeRuntimePermission(packageName: String, permissionName: String, userId: Int) {
        if (!ShizukuStateMachine.isRunning()) return
        PermissionManagerApis.revokeRuntimePermission(packageName, permissionName, userId)
    }
}
