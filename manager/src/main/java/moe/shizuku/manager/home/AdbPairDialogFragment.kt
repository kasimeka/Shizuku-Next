package moe.shizuku.manager.home

import android.annotation.SuppressLint
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.ConnectException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbInvalidPairingCodeException
import moe.shizuku.manager.adb.AdbKey
import moe.shizuku.manager.adb.AdbKeyException
import moe.shizuku.manager.adb.AdbMdns
import moe.shizuku.manager.adb.AdbPairingClient
import moe.shizuku.manager.adb.PreferenceAdbKeyStore
import moe.shizuku.manager.databinding.AdbPairDialogBinding
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.SettingsHelper

class AdbPairDialogFragment : DialogFragment() {

    private lateinit var binding: AdbPairDialogBinding

    /** Run when the dialog closes, including a successful pairing. */
    var dismissAction: (() -> Unit)? = null

    private val viewModel: ViewModel by activityViewModels()

    // The fragment's own inflater is built from this dialog, so asking for it here would recurse.
    @SuppressLint("UseGetLayoutInflater")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        binding = AdbPairDialogBinding.inflate(LayoutInflater.from(context))

        val builder =
            MaterialAlertDialogBuilder(context).apply {
                setTitle(R.string.dialog_adb_pairing_title)
                setView(binding.root)
                setNegativeButton(android.R.string.cancel, null)
                setPositiveButton(android.R.string.ok, null)
            }
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener { onDialogShow(dialog) }
        viewModel.result.observe(this) { showResult(context, it) }
        return dialog
    }

    private fun onDialogShow(dialog: AlertDialog) {
        binding.pairingCode.editText!!.doAfterTextChanged {
            binding.pairingCode.error = null
        }

        binding.pairingCode.error = null

        binding.developerOptions.setOnClickListener {
            SettingsHelper.launchOrHighlightWirelessDebugging(it.context)
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val context = it.context
            val port = binding.port.editText!!.text.toString().toIntOrNull()
            if (port == null || port !in VALID_PORTS) {
                binding.port.error = context.getString(R.string.dialog_adb_invalid_port)
                return@setOnClickListener
            }

            val password = binding.pairingCode.editText!!.text.toString()

            viewModel.run(port, password)
        }

        // Discovery normally fills this in. When it finds nothing, the port shown in the
        // system pairing dialog can be typed instead, so the field stays usable either way.
        viewModel.port.observe(this) { port ->
            val field = binding.port.editText!!
            if (port > 0 && field.text.isNullOrEmpty()) {
                field.setText(String.format(Locale.ROOT, "%d", port))
            }
        }
    }

    /** Null is a pairing that went through. */
    private fun showResult(context: Context, error: Throwable?) {
        when (error) {
            null -> dismissAllowingStateLoss()
            is ConnectException -> binding.port.error = context.getString(R.string.cannot_connect_port)
            is AdbInvalidPairingCodeException ->
                binding.pairingCode.error = context.getString(R.string.paring_code_is_wrong)
            is AdbKeyException ->
                Toast.makeText(context, context.getString(R.string.adb_error_key_store), Toast.LENGTH_LONG)
                    .apply { setGravity(Gravity.CENTER, 0, 0) }
                    .show()
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        dismissAction?.invoke()
    }

    private companion object {
        val VALID_PORTS = 1..65535
    }
}

class ViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = getApplication<Application>().applicationContext

    private val _result = MutableLiveData<Throwable?>()
    val result = _result as LiveData<Throwable?>

    private val _port = MutableLiveData<Int>()
    val port = _port as LiveData<Int>

    @Volatile private var resolvedHost: String = "127.0.0.1"

    private val adbMdns: AdbMdns =
        AdbMdns(appContext, AdbMdns.TLS_PAIRING) {
            if (it.second > 0) resolvedHost = it.first
            _port.postValue(it.second)
        }

    init {
        adbMdns.start()
    }

    fun run(port: Int, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val host = resolvedHost
            val key = loadKey() ?: return@launch

            AdbPairingClient(host, port, password, key)
                .runCatching {
                    start()
                }
                .onFailure {
                    _result.postValue(it)
                    LOGGER.w(it, "ADB pairing failed")
                }
                .onSuccess {
                    if (it) {
                        _result.postValue(null)
                    }
                }
        }
    }

    // The keystore and its ciphers fail in ways of their own; every failure is the same answer to the user.
    @Suppress("TooGenericExceptionCaught")
    private fun loadKey(): AdbKey? =
        try {
            AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), "shizuku")
        } catch (e: Exception) {
            LOGGER.w(e, "Could not load the ADB key")
            _result.postValue(AdbKeyException(e))
            null
        }

    override fun onCleared() {
        super.onCleared()
        adbMdns.stop()
    }
}
