package moe.shizuku.manager

import android.os.Bundle
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuManager
import rikka.shizuku.ShizukuProvider
import rikka.shizuku.protocol.UserServiceHandover
import rikka.shizuku.protocol.deliveryBundle
import rikka.shizuku.server.ktx.workerHandler

class ShizukuManagerProvider : ShizukuProvider() {

    companion object {
        private const val METHOD_SEND_USER_SERVICE = "sendUserService"
        private const val BINDER_WAIT_MS = 5000L
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        when {
            extras == null -> null
            method == METHOD_SEND_USER_SERVICE -> sendUserService(extras)
            else -> super.call(method, arg, extras)
        }

    // Another app's bundle is unparcelled here: a malformed one must not take the provider down.
    @Suppress("TooGenericExceptionCaught")
    private fun sendUserService(extras: Bundle): Bundle? =
        try {
            UserServiceHandover.parse(extras)?.let { handover -> runBlocking { attachWhenRunning(handover) } }
        } catch (e: Exception) {
            LOGGER.e(e, "sendUserService")
            null
        }

    private suspend fun attachWhenRunning(handover: UserServiceHandover): Bundle? =
        try {
            withTimeout(BINDER_WAIT_MS) {
                ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
                withContext(workerHandler.asCoroutineDispatcher()) { attach(handover) }
            }
        } catch (e: TimeoutCancellationException) {
            LOGGER.e(e, "Binder not received in 5s")
            null
        }

    // A binder call rethrows whatever the server threw, so the set is open.
    @Suppress("TooGenericExceptionCaught")
    private fun attach(handover: UserServiceHandover): Bundle? =
        try {
            ShizukuManager.attachUserService(handover)
            Shizuku.binder?.let(::deliveryBundle)
        } catch (e: Exception) {
            LOGGER.e(e, "attachUserService ${handover.attach.token}")
            null
        }
}
