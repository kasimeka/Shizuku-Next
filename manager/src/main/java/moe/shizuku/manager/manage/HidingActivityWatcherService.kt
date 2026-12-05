package moe.shizuku.manager.manage

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import androidx.annotation.Keep
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Shizuku UserService (uid 2000) that registers a synchronous [android.app.IActivityController] via
 * [ActivityManager.getService] so listed apps have debug settings hidden *before* `Application.onCreate` /
 * `Activity.onCreate` runs.
 */
@Keep
class HidingActivityWatcherService() : IHidingActivityWatcher.Stub() {

    @Suppress("UNUSED_PARAMETER") constructor(context: Context) : this()

    private val packages = AtomicReference<Set<String>>(emptySet())
    private val callbackRef = AtomicReference<IHidingActivityCallback?>(null)
    private var registered = false

    private val controllerBinder =
        object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                when (code) {
                    INTERFACE_TRANSACTION -> {
                        reply?.writeString(CONTROLLER_DESCRIPTOR)
                        return true
                    }

                    TRANSACTION_ACTIVITY_STARTING -> {
                        data.enforceInterface(CONTROLLER_DESCRIPTOR)
                        if (data.readInt() != 0) {
                            Intent.CREATOR.createFromParcel(data)
                        }
                        val pkg = data.readString()
                        if (pkg != null && pkg in packages.get()) {
                            runCatching { callbackRef.get()?.onListedActivityStarting(pkg) }
                        }
                        reply?.writeNoException()
                        reply?.writeInt(1)
                        return true
                    }

                    TRANSACTION_ACTIVITY_RESUMING,
                    TRANSACTION_APP_CRASHED -> {
                        data.enforceInterface(CONTROLLER_DESCRIPTOR)
                        reply?.writeNoException()
                        reply?.writeInt(1)
                        return true
                    }

                    TRANSACTION_APP_EARLY_NOT_RESPONDING,
                    TRANSACTION_APP_NOT_RESPONDING -> {
                        data.enforceInterface(CONTROLLER_DESCRIPTOR)
                        reply?.writeNoException()
                        reply?.writeInt(0)
                        return true
                    }

                    TRANSACTION_SYSTEM_NOT_RESPONDING -> {
                        data.enforceInterface(CONTROLLER_DESCRIPTOR)
                        reply?.writeNoException()
                        reply?.writeInt(-1)
                        return true
                    }

                    else -> return super.onTransact(code, data, reply, flags)
                }
            }
        }

    override fun start(packages: Array<out String>?, callback: IHidingActivityCallback?): Boolean {
        this.packages.set(packages?.toSet().orEmpty())
        callbackRef.set(callback)
        if (registered) return true
        registered = setActivityController(createControllerProxy())
        return registered
    }

    override fun updatePackages(packages: Array<out String>?) {
        this.packages.set(packages?.toSet().orEmpty())
    }

    override fun stop() {
        packages.set(emptySet())
        callbackRef.set(null)
        if (registered) {
            setActivityController(null)
            registered = false
        }
    }

    override fun destroy() {
        stop()
        exitProcess(0)
    }

    private fun createControllerProxy(): Any {
        val iface = Class.forName(CONTROLLER_DESCRIPTOR)
        return Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, _ ->
            when (method.name) {
                "asBinder" -> controllerBinder
                "toString" -> "HidingActivityController"
                "hashCode" -> System.identityHashCode(controllerBinder)
                "equals" -> false
                else -> null
            }
        }
    }

    private fun setActivityController(controller: Any?): Boolean =
        runCatching {
                // Hidden API restrictions, and the bypass, start at Android 9.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                    HiddenApiBypass.addHiddenApiExemptions("Landroid/app/")
                val am = ActivityManager::class.java.getMethod("getService").invoke(null) ?: return false
                val iface = Class.forName(CONTROLLER_DESCRIPTOR)
                val method = am.javaClass.getMethod("setActivityController", iface, Boolean::class.javaPrimitiveType)
                method.invoke(am, controller, false)
                true
            }
            .getOrDefault(false)

    companion object {
        private const val CONTROLLER_DESCRIPTOR = "android.app.IActivityController"
        private const val TRANSACTION_ACTIVITY_STARTING = IBinder.FIRST_CALL_TRANSACTION
        private const val TRANSACTION_ACTIVITY_RESUMING = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val TRANSACTION_APP_CRASHED = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TRANSACTION_APP_EARLY_NOT_RESPONDING = IBinder.FIRST_CALL_TRANSACTION + 3
        private const val TRANSACTION_APP_NOT_RESPONDING = IBinder.FIRST_CALL_TRANSACTION + 4
        private const val TRANSACTION_SYSTEM_NOT_RESPONDING = IBinder.FIRST_CALL_TRANSACTION + 5
    }
}
