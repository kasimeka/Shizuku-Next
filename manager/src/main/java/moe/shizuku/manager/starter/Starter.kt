package moe.shizuku.manager.starter

import android.util.Log
import androidx.lifecycle.asFlow
import java.io.File
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.server.ServerConstants

private val app = ShizukuApplication.application

private const val BINDER_TIMEOUT_MS = 60_000L
private const val STAYED_CHECK_DELAY_MS = 10_000L

object Starter {

    private val starterFile = File(app.applicationInfo.nativeLibraryDir, "libshizuku.so")

    private val userCommand: String = starterFile.absolutePath
    val adbCommand = "adb shell $userCommand"

    /** What adb runs once the server has started before, which links its starter there. */
    const val linkedAdbCommand = "adb shell ${ServerConstants.STARTER_LINK}"
    val internalCommand = "$userCommand --apk=${app.applicationInfo.sourceDir}"

    suspend fun waitForBinder() {
        try {
            withTimeout(BINDER_TIMEOUT_MS) {
                ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
            }
        } catch (e: TimeoutCancellationException) {
            throw TimeoutException("Failed to receive binder within 1 minute").apply { initCause(e) }
        }

        // And then check that it stayed: a binder can arrive, the start be reported as
        // successful, and the server be gone a moment later. Checked from its own scope so the
        // caller ending does not cancel it. Only logged: the watchdog is what acts on a service
        // that stops by itself.
        CoroutineScope(Dispatchers.IO).launch {
            delay(STAYED_CHECK_DELAY_MS)
            ShizukuStateMachine.update()

            // A new start has begun since, or the stop was deliberate: neither is a service that
            // went away.
            if (
                !ShizukuStateMachine.isRunning() &&
                    ShizukuStateMachine.get() != ShizukuStateMachine.State.STARTING &&
                    !ShizukuSettings.getManuallyStopped()
            ) {
                Log.i(AppConstants.TAG, "The service started and then went away again")
            }
        }
    }
}
