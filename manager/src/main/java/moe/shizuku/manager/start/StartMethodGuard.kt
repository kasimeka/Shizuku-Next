package moe.shizuku.manager.start

import android.os.Build
import android.util.Log
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings

/**
 * Checks that the configured start method can actually run here.
 *
 * Wireless debugging arrived with Android 11, and a stored wireless choice on an older device has nothing to connect
 * to. That start falls back to USB, which is the method older devices can use. A stored wireless method is also
 * migrated when it is read, because Android never becomes older.
 */
object StartMethodGuard {

    /** Wireless debugging exists from Android 11 onward. */
    fun supportsWirelessDebugging(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.R

    /** The method to use: [configured] unless it cannot run here, in which case USB. */
    @ShizukuSettings.StartMethod
    fun resolve(@ShizukuSettings.StartMethod configured: Int = ShizukuSettings.getStartMethod()): Int {
        if (isAvailable(configured)) return configured
        Log.w(AppConstants.TAG, "Wireless debugging needs Android 11 or newer; using USB for this start")
        return ShizukuSettings.StartMethod.USB
    }

    /** True when this device can run [method]: the wireless methods need Android 11. */
    fun isAvailable(@ShizukuSettings.StartMethod method: Int): Boolean =
        when (method) {
            ShizukuSettings.StartMethod.WIRELESS,
            ShizukuSettings.StartMethod.LOOPBACK -> supportsWirelessDebugging()
            else -> true
        }
}
