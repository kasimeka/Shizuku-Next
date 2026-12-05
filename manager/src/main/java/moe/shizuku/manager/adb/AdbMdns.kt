package moe.shizuku.manager.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.lifecycle.Observer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import moe.shizuku.manager.BuildConfig

private const val TAG = "AdbMdns"

class AdbMdns(
    context: Context,
    private val serviceType: String,
    private val observer: Observer<Pair<String, Int>>,
) {

    @Volatile private var running = false

    @Volatile private var serviceName: String? = null

    // A fresh one for every search: NsdManager refuses a listener it has not finished with, and a
    // search that is stopped and started again straight away has not finished with the last one.
    @Volatile private var listener = newDiscoveryListener()
    private val nsdManager: NsdManager = context.getSystemService(NsdManager::class.java)

    /**
     * The service being resolved, and the ones found while it was.
     *
     * NsdManager resolves one service at a time on Android 11 to 13: a second resolve asked for while the first is out
     * is refused, and the service is simply never looked at. A device that advertises more than one adb port - the
     * phone's own, a stale announcement, a second adb instance - would lose every port after the first to a race that
     * looks like discovery finding nothing, so they are queued and resolved one after another.
     */
    @Volatile private var pendingResolve: NsdServiceInfo? = null
    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolveLock = Any()

    private fun newDiscoveryListener() =
        DiscoveryListener(onFound = { onServiceFound(it) }, onLost = { onServiceLost(it) })

    // NsdManager documents IllegalArgumentException, and rethrows a system server failure as
    // whatever runtime exception it was: either way discovery is not running.
    @Suppress("TooGenericExceptionCaught")
    fun start() {
        if (running) return
        running = true
        listener = newDiscoveryListener()
        try {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            // Discovery that could not be started is not discovery that is running, and a later
            // start() has to be able to try again.
            Log.w(TAG, "onStartDiscoveryFailed: $serviceType", e)
            running = false
        }
    }

    // As in start(): a stop the platform refuses leaves nothing for this class to undo.
    @Suppress("TooGenericExceptionCaught")
    fun stop() {
        if (!running) return
        running = false
        // Anything still queued belongs to a search that is over, and resolving it would hand
        // a closed flow a port it can no longer use.
        synchronized(resolveLock) {
            resolveQueue.clear()
            pendingResolve = null
        }
        // Asked for whether or not the started callback has arrived yet: discovery can be
        // starting when this is called, and the request to stop it is what ends it either way.
        try {
            nsdManager.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            Log.w(TAG, "onStopDiscoveryFailed: $serviceType", e)
        }
    }

    private fun onServiceFound(info: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (pendingResolve == null) {
                resolve(info)
            } else {
                resolveQueue.add(info)
            }
        }
    }

    /**
     * Resolves [info], and forgets it if the platform refuses so the queue is not stuck behind a service that will
     * never answer.
     *
     * Kept on resolveService on every version: registerServiceInfoCallback, which replaces it, keeps watching the
     * service until it is unregistered, and the queue above is built on one answer per resolve.
     */
    @Suppress("TooGenericExceptionCaught", "DEPRECATION") // as in start()
    private fun resolve(info: NsdServiceInfo) {
        pendingResolve = info
        try {
            nsdManager.resolveService(
                info,
                ResolveListener(onFailed = { drainResolveQueue() }, onResolved = { onServiceResolved(it) }),
            )
        } catch (e: Exception) {
            Log.w(TAG, "onResolveFailed: ${info.serviceName}", e)
            drainResolveQueue()
        }
    }

    private fun drainResolveQueue() {
        synchronized(resolveLock) {
            pendingResolve = null
            if (!running) {
                resolveQueue.clear()
                return
            }
            val next = resolveQueue.poll() ?: return
            resolve(next)
        }
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        if (info.serviceName == serviceName) observer.onChanged("" to -1)
    }

    private fun onServiceResolved(resolvedService: NsdServiceInfo) {
        val host = resolvedService.hostAddress() ?: return
        if (running && isLocalAddress(host) && isPortAvailable(host, resolvedService.port)) {
            serviceName = resolvedService.serviceName
            observer.onChanged(host to resolvedService.port)
        }
        drainResolveQueue()
    }

    private fun NsdServiceInfo.hostAddress(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            hostAddresses.firstOrNull()?.hostAddress
        } else {
            @Suppress("DEPRECATION") host?.hostAddress
        }

    private fun isLocalAddress(host: String) =
        NetworkInterface.getNetworkInterfaces().asSequence().any { networkInterface ->
            networkInterface.inetAddresses.asSequence().any { host == it.hostAddress }
        }

    /** Whether something (adbd, by the time this is asked) holds the port: binding it fails when it does. */
    private fun isPortAvailable(host: String, port: Int) =
        try {
            ServerSocket().use {
                it.bind(InetSocketAddress(host, port), 1)
                false
            }
        } catch (_: IOException) {
            true
        }

    private class DiscoveryListener(
        private val onFound: (NsdServiceInfo) -> Unit,
        private val onLost: (NsdServiceInfo) -> Unit,
    ) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onDiscoveryStarted: $serviceType")
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onStartDiscoveryFailed: $serviceType, $errorCode")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onDiscoveryStopped: $serviceType")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onStopDiscoveryFailed: $serviceType, $errorCode")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onServiceFound: ${serviceInfo.serviceName}")
            onFound(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            if (BuildConfig.DEBUG) Log.v(TAG, "onServiceLost: ${serviceInfo.serviceName}")
            onLost(serviceInfo)
        }
    }

    private class ResolveListener(
        private val onFailed: () -> Unit,
        private val onResolved: (NsdServiceInfo) -> Unit,
    ) : NsdManager.ResolveListener {
        override fun onResolveFailed(nsdServiceInfo: NsdServiceInfo, i: Int) {
            Log.w(TAG, "onResolveFailed: ${nsdServiceInfo.serviceName}, code=$i")
            onFailed()
        }

        override fun onServiceResolved(nsdServiceInfo: NsdServiceInfo) {
            onResolved(nsdServiceInfo)
        }
    }

    companion object {
        const val TLS_CONNECT = "_adb-tls-connect._tcp"
        const val TLS_PAIRING = "_adb-tls-pairing._tcp"
    }
}
