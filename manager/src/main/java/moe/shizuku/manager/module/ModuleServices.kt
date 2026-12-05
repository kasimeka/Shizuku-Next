package moe.shizuku.manager.module

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.newShellProcess

/** A module's service: the script it leaves running in the background, started and stopped from its card. */
object ModuleServices {

    private const val TAG = "AdbModuleManager"

    /** The services started and not yet stopped, so a user cannot start the same one twice. */
    private val services = ConcurrentHashMap<String, Process>()

    /** Where a service's output is read to, for as long as it runs. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun isServiceRunning(module: AdbModule): Boolean =
        services[module.id]?.let { process ->
            // A process that has exited throws here, and a service that has exited is not running.
            runCatching { process.exitValue() }.isFailure
        } ?: false

    /**
     * Starts the module's service, and leaves it running.
     *
     * What it prints goes to the module's service log rather than to a dialog: a service is the part of a module that
     * runs with nobody watching, and it is read afterwards.
     */
    suspend fun startService(
        module: AdbModule,
        approve: suspend (ModuleCommandRequest) -> Boolean,
    ): ModuleActionResult {
        if (isServiceRunning(module)) return ModuleActionResult(0, "Already running.", "")

        val mode = ModuleSettings.accessMode
        val script = module.serviceScript
        return when {
            !ModuleWebUi.canRunService(module, mode, ModuleSettings.allowsBackground) ->
                failure("Services need Full access and background actions allowed.")
            script == null -> failure("This module has no service script.")
            !module.enabled -> failure("The module is switched off.")
            else -> launchService(module, serviceCommand(module, script, mode), approve)
        }
    }

    private fun serviceCommand(module: AdbModule, script: File, mode: ModuleAccessMode): String =
        moduleScriptCommand(module, script, mode, ModuleSettings.isTrusted(module.id), true)

    private suspend fun launchService(
        module: AdbModule,
        command: String,
        approve: suspend (ModuleCommandRequest) -> Boolean,
    ): ModuleActionResult {
        if (!approve(ModuleCommandRequest(module, command))) {
            return failure("The command was not approved.")
        }
        val process = newShellProcess(command) ?: return failure("Shizuku is not running.")

        services[module.id] = process
        Diag.info(TAG, "service started for ${module.id}")

        scope.launch {
            val output = StringBuilder()
            readCapped(process.inputStream, output)
            runCatching {
                module.lastServiceLog.parentFile?.mkdirs()
                module.lastServiceLog.writeText(output.toString())
            }
            services.remove(module.id)
            Diag.info(TAG, "service for ${module.id} exited")
        }

        return ModuleActionResult(0, "Started.", "")
    }

    fun stopService(module: AdbModule): Boolean = destroyProcess(services.remove(module.id))

    private fun failure(message: String) = ModuleActionResult(-1, "", message)
}
