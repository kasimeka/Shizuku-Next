package moe.shizuku.manager.adb

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import java.net.ConnectException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import rikka.core.ktx.unsafeLazy

/**
 * The notification flow of pairing: searches for the pairing service and takes the code as a reply to its notification.
 */
class AdbPairingService : Service() {

    companion object {

        const val NOTIFICATION_CHANNEL = "adb_pairing"
        const val NOTIFICATION_ID = 1

        private const val TAG = "AdbPairingService"

        private const val REPLY_REQUEST_ID = 1
        private const val STOP_REQUEST_ID = 2
        private const val RETRY_REQUEST_ID = 3
        private const val LAUNCH_REQUEST_ID = 4
        private const val START_REQUEST_ID = 5
        private const val START_ACTION = "start"
        private const val STOP_ACTION = "stop"
        private const val REPLY_ACTION = "reply"
        private const val REMOTE_INPUT_RESULT_KEY = "paring_code"
        private const val PORT_KEY = "paring_code"
        private const val HOST_KEY = "pairing_host"

        fun startIntent(context: Context): Intent =
            Intent(context, AdbPairingService::class.java).setAction(START_ACTION)

        fun stopIntent(context: Context): Intent = Intent(context, AdbPairingService::class.java).setAction(STOP_ACTION)

        internal fun replyIntent(context: Context, host: String, port: Int): Intent =
            Intent(context, AdbPairingService::class.java)
                .setAction(REPLY_ACTION)
                .putExtra(HOST_KEY, host)
                .putExtra(PORT_KEY, port)
    }

    /** The running search; null while none is running. */
    private var adbMdns: AdbMdns? = null

    private val observer =
        Observer<Pair<String, Int>> { (host, port) ->
            if (BuildConfig.DEBUG) Log.i(TAG, "Pairing service host: $host, port: $port")
            if (port <= 0) return@Observer

            // Since the service could be killed before user finishing input,
            // we need to put the host and port into Intent
            val notification = createInputNotification(host, port)

            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }

    override fun onCreate() {
        super.onCreate()

        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(
                        NOTIFICATION_CHANNEL,
                        getString(R.string.notification_channel_adb_pairing),
                        NotificationManager.IMPORTANCE_HIGH,
                    )
                    .apply {
                        setSound(null, null)
                        setShowBadge(false)
                        setAllowBubbles(false)
                    }
            )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification =
            when (intent?.action) {
                START_ACTION -> onStart()
                REPLY_ACTION -> {
                    val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REMOTE_INPUT_RESULT_KEY) ?: ""
                    val host = intent.getStringExtra(HOST_KEY) ?: "127.0.0.1"
                    val port = intent.getIntExtra(PORT_KEY, -1)
                    if (port != -1) {
                        onInput(code.toString(), host, port)
                    } else {
                        onStart()
                    }
                }
                STOP_ACTION -> {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    null
                }
                else -> return START_NOT_STICKY
            }
        if (notification != null) promote(notification)
        return START_REDELIVER_INTENT
    }

    /** Makes this a foreground service, and posts the notification anyway where the platform refuses. */
    private fun promote(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                promoteOrPost(notification)
            } else {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST)
            }
        } catch (e: IllegalStateException) {
            Log.e(TAG, "startForeground failed", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "startForeground failed", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun promoteOrPost(notification: Notification) {
        try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST)
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.e(TAG, "startForeground failed", e)
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    override fun onTimeout(startId: Int) {
        Toast.makeText(this, R.string.toast_pairing_timeout, Toast.LENGTH_SHORT).show()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startSearch() {
        if (adbMdns != null) return
        adbMdns = AdbMdns(this, AdbMdns.TLS_PAIRING, observer).apply { start() }
    }

    private fun stopSearch() {
        adbMdns?.stop()
        adbMdns = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopSearch()
    }

    private fun onStart(): Notification {
        startSearch()
        return searchingNotification
    }

    // The pairing outlives the reply that started it, and stops this service when it is done.
    @OptIn(DelicateCoroutinesApi::class)
    private fun onInput(code: String, host: String, port: Int): Notification {
        GlobalScope.launch(Dispatchers.IO) {
            val key =
                runCatching { AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), "shizuku") }
                    .getOrElse {
                        Log.w(TAG, "Failed to load adb key", it)
                        return@launch
                    }

            handleResult(AdbPairingClient(host, port, code, key).runCatching { start() })
        }

        return workingNotification
    }

    private fun handleResult(result: Result<Boolean>) {
        stopForeground(STOP_FOREGROUND_DETACH)

        val success = result.getOrDefault(false)
        val title: String
        val text: String?
        if (success) {
            Log.i(TAG, "Pair succeed")
            title = getString(R.string.notification_adb_pairing_succeed_title)
            text = getString(R.string.notification_adb_pairing_succeed_text)
            stopSearch()
        } else {
            val exception = result.exceptionOrNull()
            Log.w(TAG, "Pair failed", exception)
            title = getString(R.string.notification_adb_pairing_failed_title)
            text =
                when (exception) {
                    is ConnectException -> getString(R.string.cannot_connect_port)
                    is AdbInvalidPairingCodeException -> getString(R.string.paring_code_is_wrong)
                    is AdbKeyException -> getString(R.string.adb_error_key_store)
                    else -> exception?.let { Log.getStackTraceString(it) }
                }
        }

        getSystemService(NotificationManager::class.java)
            .notify(
                NOTIFICATION_ID,
                Notification.Builder(this, NOTIFICATION_CHANNEL)
                    .setColor(getColor(R.color.notification))
                    .setSmallIcon(R.drawable.ic_system_icon)
                    .setContentTitle(title)
                    .setContentText(text)
                    .apply {
                        if (success) {
                            setContentIntent(launchPendingIntent)
                            addAction(startNotificationAction)
                            setAutoCancel(true)
                        } else {
                            addAction(retryNotificationAction)
                        }
                    }
                    .build(),
            )
        stopSelf()
    }

    private val launchIntent by unsafeLazy {
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    private val launchPendingIntent by unsafeLazy {
        PendingIntent.getActivity(
            this,
            LAUNCH_REQUEST_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private val startNotificationAction by unsafeLazy {
        val startIntent = Intent(launchIntent).putExtra(AppConstants.EXTRA_START_SERVICE_VIA_WADB, true)

        val pendingIntent =
            PendingIntent.getActivity(
                this,
                START_REQUEST_ID,
                startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        Notification.Action.Builder(
                null,
                getString(R.string.start),
                pendingIntent,
            )
            .build()
    }

    private val stopNotificationAction by unsafeLazy {
        val pendingIntent =
            PendingIntent.getService(
                this,
                STOP_REQUEST_ID,
                stopIntent(this),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0,
            )

        Notification.Action.Builder(
                null,
                getString(R.string.notification_adb_pairing_stop_searching),
                pendingIntent,
            )
            .build()
    }

    private val retryNotificationAction by unsafeLazy {
        val pendingIntent =
            PendingIntent.getService(
                this,
                RETRY_REQUEST_ID,
                startIntent(this),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0,
            )

        Notification.Action.Builder(
                null,
                getString(R.string.retry),
                pendingIntent,
            )
            .build()
    }

    private val replyNotificationAction by unsafeLazy {
        val remoteInput =
            RemoteInput.Builder(REMOTE_INPUT_RESULT_KEY).run {
                setLabel(getString(R.string.dialog_adb_pairing_paring_code))
                build()
            }

        val pendingIntent =
            PendingIntent.getForegroundService(
                this,
                REPLY_REQUEST_ID,
                replyIntent(this, "127.0.0.1", -1),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                else PendingIntent.FLAG_UPDATE_CURRENT,
            )

        Notification.Action.Builder(
                null,
                getString(R.string.notification_adb_pairing_input_paring_code),
                pendingIntent,
            )
            .addRemoteInput(remoteInput)
            .build()
    }

    private fun replyNotificationAction(host: String, port: Int): Notification.Action {
        // Ensure pending intent is created
        val action = replyNotificationAction

        PendingIntent.getForegroundService(
            this,
            REPLY_REQUEST_ID,
            replyIntent(this, host, port),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            else PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return action
    }

    private val searchingNotification by unsafeLazy {
        Notification.Builder(this, NOTIFICATION_CHANNEL)
            .setColor(getColor(R.color.notification))
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(getString(R.string.notification_adb_pairing_searching_for_service_title))
            .addAction(stopNotificationAction)
            .build()
    }

    private fun createInputNotification(host: String, port: Int): Notification {
        return Notification.Builder(this, NOTIFICATION_CHANNEL)
            .setColor(getColor(R.color.notification))
            .setContentTitle(getString(R.string.notification_adb_pairing_service_found_title))
            .setSmallIcon(R.drawable.ic_system_icon)
            .addAction(replyNotificationAction(host, port))
            .build()
    }

    private val workingNotification by unsafeLazy {
        Notification.Builder(this, NOTIFICATION_CHANNEL)
            .setColor(getColor(R.color.notification))
            .setContentTitle(getString(R.string.notification_adb_pairing_working_title))
            .setSmallIcon(R.drawable.ic_system_icon)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
