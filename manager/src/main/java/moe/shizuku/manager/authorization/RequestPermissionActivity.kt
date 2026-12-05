package moe.shizuku.manager.authorization

import android.app.Dialog
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.shizuku.manager.Helps
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.databinding.ConfirmationDialogBinding
import moe.shizuku.manager.ktx.toHtml
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.core.res.resolveColor
import rikka.html.text.HtmlCompat
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuManager
import rikka.shizuku.ShizukuPermission
import rikka.shizuku.protocol.Grant
import rikka.shizuku.protocol.GrantDuration
import rikka.shizuku.protocol.PermissionDecision

class RequestPermissionActivity : AppActivity() {

    private companion object {
        const val BINDER_WAIT_MS = 5000L
        const val SHELL_UID = 2000
    }

    private lateinit var dialog: Dialog

    // A binder call rethrows whatever the server threw; the request is then left to time out on the client.
    @Suppress("TooGenericExceptionCaught")
    private fun setResult(requestUid: Int, requestPid: Int, requestCode: Int, allowed: Boolean, onetime: Boolean) {
        val decision =
            PermissionDecision(
                if (allowed) Grant.Allowed else Grant.Denied,
                if (onetime) GrantDuration.OneTime else GrantDuration.Permanent,
            )
        try {
            ShizukuManager.dispatchPermissionConfirmationResult(requestUid, requestPid, requestCode, decision)
        } catch (e: Exception) {
            LOGGER.e(e, "dispatchPermissionConfirmationResult")
        }
    }

    private fun checkSelfPermission(): Boolean {
        // A server that is not the adb shell (one left running by an older build) is not limited
        // the way adb is: it can grant runtime permissions itself, whatever this check answers.
        val notAdbShell = runCatching { Shizuku.requireServer().uid }.getOrDefault(SHELL_UID) != SHELL_UID
        val permission = ShizukuPermission.checkRemote("android.permission.GRANT_RUNTIME_PERMISSIONS") == Grant.Allowed
        if (permission || notAdbShell) return true

        val icon = getDrawable(R.drawable.ic_system_icon)
        icon?.setTint(theme.resolveColor(android.R.attr.colorAccent))

        val dialog =
            MaterialAlertDialogBuilder(this)
                .setIcon(icon)
                .setTitle("Shizuku: ${getString(R.string.app_management_dialog_adb_is_limited_title)}")
                .setMessage(
                    getString(R.string.app_management_dialog_adb_is_limited_message, Helps.ADB.get())
                        .toHtml(HtmlCompat.FROM_HTML_OPTION_TRIM_WHITESPACE)
                )
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener { finish() }
                .create()
        dialog.setOnShowListener {
            (it as AlertDialog).findViewById<TextView>(android.R.id.message)?.movementMethod =
                LinkMovementMethod.getInstance()
        }
        try {
            dialog.show()
        } catch (ignored: Throwable) {}
        return false
    }

    private fun waitForBinder(): Boolean {
        return runBlocking {
            try {
                withTimeout(BINDER_WAIT_MS) {
                    ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
                }
                true
            } catch (e: TimeoutCancellationException) {
                LOGGER.e(e, "Binder not received in 5s")
                false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!waitForBinder()) {
            finish()
            return
        }

        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val requestCode = intent.getIntExtra("requestCode", -1)
        val ai = IntentCompat.getParcelableExtra(intent, "applicationInfo", ApplicationInfo::class.java)
        if (uid == -1 || pid == -1 || ai == null) {
            finish()
            return
        }
        if (!checkSelfPermission()) {
            setResult(uid, pid, requestCode, allowed = false, onetime = true)
            return
        }

        val label = loadLabel(ai)

        val binding =
            ConfirmationDialogBinding.inflate(layoutInflater).apply {
                button1.setOnClickListener {
                    lifecycleScope.launch {
                        if (GrantAuthenticator.authenticate(this@RequestPermissionActivity)) {
                            setResult(uid, pid, requestCode, allowed = true, onetime = false)
                            dialog.dismiss()
                        }
                    }
                }
                button2.setOnClickListener {
                    // This grant lasts only as long as the requesting process, but it still lets
                    // another app borrow the shell, so it asks for the same confirmation as a
                    // permanent grant. A failed prompt leaves the dialog open to try again.
                    lifecycleScope.launch {
                        if (GrantAuthenticator.authenticate(this@RequestPermissionActivity)) {
                            setResult(uid, pid, requestCode, allowed = true, onetime = true)
                            dialog.dismiss()
                        }
                    }
                }
                button3.setOnClickListener {
                    setResult(uid, pid, requestCode, allowed = false, onetime = true)
                    dialog.dismiss()
                }
                title.text =
                    HtmlCompat.fromHtml(
                        getString(
                            R.string.permission_warning_template,
                            label,
                            getString(R.string.permission_group_description),
                        )
                    )
            }

        dialog =
            MaterialAlertDialogBuilder(this)
                .setView(binding.root)
                .setCancelable(false)
                .setOnDismissListener { finish() }
                .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
    }

    // Reads another app's resources, which a broken APK can fail in any way; its package name will do.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun loadLabel(ai: ApplicationInfo): CharSequence =
        try {
            ai.loadLabel(packageManager)
        } catch (e: Exception) {
            ai.packageName
        }
}
