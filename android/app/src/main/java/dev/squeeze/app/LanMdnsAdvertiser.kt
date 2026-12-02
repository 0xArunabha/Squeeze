package dev.squeeze.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.util.Locale

/**
 * Advertises active LAN Drop transfer servers on the local network using Android NsdManager (`_squeeze-drop._tcp.`)
 * so `squeeze send` / `squeeze pull` can find the phone automatically without manual IP typing.
 */
class LanMdnsAdvertiser(private val context: Context) {
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    var registeredServiceName: String? = null
        private set

    fun start(
        port: Int,
        useTls: Boolean,
        fingerprintSha256: String,
        destinationLabel: String,
        onRegistered: (String) -> Unit = {},
    ) {
        stop()
        if (port <= 0) return

        val wifi = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()
        runCatching {
            val lock = wifi?.createMulticastLock("squeeze_mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }

        val mgr = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return
        nsdManager = mgr

        val model = (Build.MODEL ?: "Phone").replace(Regex("[^A-Za-z0-9-]"), "").take(18).ifBlank { "Phone" }
        val info = NsdServiceInfo().apply {
            serviceName = "Squeeze-$model"
            serviceType = SERVICE_TYPE
            setPort(port)
            runCatching {
                setAttribute("ver", "2")
                setAttribute("tls", if (useTls) "1" else "0")
                if (fingerprintSha256.isNotBlank()) {
                    setAttribute("fp", fingerprintSha256.take(64).lowercase(Locale.US))
                }
                setAttribute("dest", destinationLabel.take(32))
            }
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {
                val actual = nsdServiceInfo.serviceName
                registeredServiceName = actual
                onRegistered(actual)
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }
        }
        registrationListener = listener

        runCatching {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            stop()
        }
    }

    fun stop() {
        val mgr = nsdManager
        val listener = registrationListener
        nsdManager = null
        registrationListener = null
        registeredServiceName = null
        if (mgr != null && listener != null) {
            runCatching { mgr.unregisterService(listener) }
        }
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    companion object {
        const val SERVICE_TYPE = "_squeeze-drop._tcp."
    }
}
