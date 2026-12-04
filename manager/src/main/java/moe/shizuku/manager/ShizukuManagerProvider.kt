package moe.shizuku.manager

import android.os.Bundle
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuManager
import rikka.shizuku.ShizukuProvider
import rikka.shizuku.protocol.UserServiceAttach
import rikka.shizuku.protocol.deliveredBinder
import rikka.shizuku.protocol.deliveryBundle
import rikka.shizuku.server.ktx.workerHandler

class ShizukuManagerProvider : ShizukuProvider() {

    companion object {
        private const val METHOD_SEND_USER_SERVICE = "sendUserService"
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (extras == null) return null

        return if (method == METHOD_SEND_USER_SERVICE) {
            try {
                val attach = UserServiceAttach.parse(extras) ?: return null
                val binder = extras.deliveredBinder() ?: return null

                return runBlocking {
                    try {
                        withTimeout(5000) {
                            ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
                            withContext(workerHandler.asCoroutineDispatcher()) {
                                try {
                                    ShizukuManager.attachUserService(binder, attach)
                                    Shizuku.binder?.let(::deliveryBundle)
                                } catch (e: Throwable) {
                                    LOGGER.e(e, "attachUserService ${attach.token}")
                                    null
                                }
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        LOGGER.e(e, "Binder not received in 5s")
                        null
                    }
                }
            } catch (e: Throwable) {
                LOGGER.e(e, "sendUserService")
                null
            }
        } else {
            super.call(method, arg, extras)
        }
    }
}
