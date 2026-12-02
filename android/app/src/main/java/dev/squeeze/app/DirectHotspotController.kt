package dev.squeeze.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat

data class HotspotStatus(
    val active: Boolean = false,
    val ssid: String? = null,
    val passphrase: String? = null,
    val error: String? = null,
)

/**
 * Manages an Android LocalOnlyHotspot (direct Wi-Fi AP between phone and PC without a router)
 * and provides direct shortcuts to Android's Tethering / Hotspot settings for USB tethering or AP setup.
 */
class DirectHotspotController(private val context: Context) {
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasHotspotPermission(): Boolean = requiredPermissions().all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("MissingPermission", "DEPRECATION")
    fun startLocalHotspot(onUpdate: (HotspotStatus) -> Unit) {
        stop()
        if (!hasHotspotPermission()) {
            onUpdate(HotspotStatus(error = "Permission required to start direct hotspot"))
            return
        }
        val wifi = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()
        if (wifi == null) {
            onUpdate(HotspotStatus(error = "Wi-Fi service unavailable"))
            return
        }

        val handler = Handler(Looper.getMainLooper())
        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                reservation = res
                val (ssid, pass) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val softAp = res.softApConfiguration
                    val rawSsid = softAp.wifiSsid?.toString()?.trim('"')
                        ?: softAp.ssid
                    rawSsid to softAp.passphrase
                } else {
                    val cfg = res.wifiConfiguration
                    cfg?.SSID?.trim('"') to cfg?.preSharedKey?.trim('"')
                }
                onUpdate(HotspotStatus(active = true, ssid = ssid, passphrase = pass))
            }

            override fun onStopped() {
                reservation = null
                onUpdate(HotspotStatus(active = false))
            }

            override fun onFailed(reason: Int) {
                reservation = null
                val msg = when (reason) {
                    ERROR_TETHERING_DISALLOWED -> "Hotspot disabled by device policy or SIM"
                    ERROR_INCOMPATIBLE_MODE -> "Turn off existing AP/hotspot first"
                    ERROR_NO_CHANNEL -> "No free Wi-Fi channel available"
                    else -> "Could not start direct hotspot (code $reason)"
                }
                onUpdate(HotspotStatus(error = msg))
            }
        }

        runCatching {
            wifi.startLocalOnlyHotspot(callback, handler)
        }.onFailure { err ->
            onUpdate(HotspotStatus(error = err.message ?: "Unable to start local hotspot"))
        }
    }

    fun stop() {
        runCatching { reservation?.close() }
        reservation = null
    }

    companion object {
        fun buildTetherOrHotspotSettingsIntent(): Intent {
            return Intent("android.settings.TETHER_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun openTetherSettings(context: Context): Boolean {
            val candidates = listOf(
                Intent("android.settings.TETHER_SETTINGS"),
                Intent("android.settings.WIFI_AP_SETTINGS"),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
            )
            for (intent in candidates) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            return false
        }
    }
}
