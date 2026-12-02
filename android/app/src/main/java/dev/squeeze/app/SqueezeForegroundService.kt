package dev.squeeze.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class SqueezeForegroundService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()

        when (intent?.action) {
            ACTION_STOP_TRANSFER -> {
                transferActive = false
                transferUrlLabel = ""
                releaseTransferLocks()
                onTransferStopRequested?.invoke()
            }
            ACTION_START_TRANSFER, ACTION_UPDATE_TRANSFER -> {
                transferActive = true
                transferUrlLabel = intent.getStringExtra(EXTRA_TRANSFER_URL).orEmpty()
                transferReceivedCount = intent.getIntExtra(EXTRA_TRANSFER_COUNT, 0)
                acquireTransferLocks()
            }
            ACTION_STOP_BATCH -> {
                batchActive = false
            }
            ACTION_START_BATCH -> {
                batchActive = true
                batchDone = intent.getIntExtra(EXTRA_DONE, 0)
                batchTotal = intent.getIntExtra(EXTRA_TOTAL, 0)
                batchLabel = intent.getStringExtra(EXTRA_LABEL) ?: "Compressing files..."
            }
            else -> {
                if (intent != null && intent.hasExtra(EXTRA_LABEL)) {
                    batchActive = true
                    batchDone = intent.getIntExtra(EXTRA_DONE, 0)
                    batchTotal = intent.getIntExtra(EXTRA_TOTAL, 0)
                    batchLabel = intent.getStringExtra(EXTRA_LABEL) ?: "Compressing files..."
                }
            }
        }

        val notif = buildNotification()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notif, type)

        if (!batchActive && !transferActive) {
            releaseTransferLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (transferActive) {
            transferActive = false
            onTransferStopRequested?.invoke()
        }
        releaseTransferLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseTransferLocks()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun acquireTransferLocks() {
        runCatching {
            if (wifiLock == null) {
                val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifi?.createWifiLock(mode, "squeeze:LanTransferWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "squeeze:LanTransferWakeLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.acquire(15L * 60L * 1000L)
        }
    }

    private fun releaseTransferLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)

        if (batchActive) {
            builder.setContentTitle(if (batchTotal > 0) "Squeezing $batchDone/$batchTotal" else "Squeezing files")
            builder.setContentText(batchLabel)
            if (batchTotal > 0) {
                builder.setProgress(batchTotal, batchDone.coerceIn(0, batchTotal), false)
            } else {
                builder.setProgress(0, 0, true)
            }
        } else {
            val stopTransferIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, SqueezeForegroundService::class.java).apply {
                    action = ACTION_STOP_TRANSFER
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentTitle(
                if (transferReceivedCount > 0) {
                    "File Transfer Live • $transferReceivedCount received"
                } else {
                    "File Transfer Live"
                },
            )
            builder.setContentText(
                transferUrlLabel.ifBlank { "Keeping Wi-Fi transfer awake with screen off" },
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop Transfer",
                stopTransferIntent,
            )
        }
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Background Squeeze & Transfer",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Keeps batch compression and high-speed file transfers active with screen off"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "squeeze_batch"
        private const val NOTIF_ID = 5042
        private const val ACTION_START_BATCH = "dev.squeeze.app.action.START_BATCH"
        private const val ACTION_STOP_BATCH = "dev.squeeze.app.action.STOP_FGS"
        private const val ACTION_START_TRANSFER = "dev.squeeze.app.action.START_TRANSFER"
        private const val ACTION_UPDATE_TRANSFER = "dev.squeeze.app.action.UPDATE_TRANSFER"
        private const val ACTION_STOP_TRANSFER = "dev.squeeze.app.action.STOP_TRANSFER"
        private const val EXTRA_DONE = "done"
        private const val EXTRA_TOTAL = "total"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_TRANSFER_URL = "transfer_url"
        private const val EXTRA_TRANSFER_COUNT = "transfer_count"

        @Volatile
        private var batchActive = false

        @Volatile
        private var batchDone = 0

        @Volatile
        private var batchTotal = 0

        @Volatile
        private var batchLabel = "Compressing files..."

        @Volatile
        private var transferActive = false

        @Volatile
        private var transferUrlLabel = ""

        @Volatile
        private var transferReceivedCount = 0

        @Volatile
        var onTransferStopRequested: (() -> Unit)? = null

        fun updateProgress(context: Context, done: Int, total: Int, label: String) {
            batchActive = true
            batchDone = done
            batchTotal = total
            batchLabel = label
            runCatching {
                val intent = Intent(context, SqueezeForegroundService::class.java).apply {
                    action = ACTION_START_BATCH
                    putExtra(EXTRA_DONE, done)
                    putExtra(EXTRA_TOTAL, total)
                    putExtra(EXTRA_LABEL, label)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            batchActive = false
            runCatching {
                if (transferActive) {
                    val intent = Intent(context, SqueezeForegroundService::class.java).apply {
                        action = ACTION_STOP_BATCH
                    }
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.stopService(Intent(context, SqueezeForegroundService::class.java))
                }
            }
        }

        fun startTransfer(context: Context, urlLabel: String, receivedCount: Int) {
            transferActive = true
            transferUrlLabel = urlLabel
            transferReceivedCount = receivedCount
            runCatching {
                val intent = Intent(context, SqueezeForegroundService::class.java).apply {
                    action = ACTION_START_TRANSFER
                    putExtra(EXTRA_TRANSFER_URL, urlLabel)
                    putExtra(EXTRA_TRANSFER_COUNT, receivedCount)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun updateTransferProgress(context: Context, urlLabel: String, receivedCount: Int) {
            if (!transferActive) return
            transferUrlLabel = urlLabel
            transferReceivedCount = receivedCount
            runCatching {
                val intent = Intent(context, SqueezeForegroundService::class.java).apply {
                    action = ACTION_UPDATE_TRANSFER
                    putExtra(EXTRA_TRANSFER_URL, urlLabel)
                    putExtra(EXTRA_TRANSFER_COUNT, receivedCount)
                }
                context.startService(intent)
            }
        }

        fun stopTransfer(context: Context) {
            transferActive = false
            transferUrlLabel = ""
            runCatching {
                if (batchActive) {
                    val intent = Intent(context, SqueezeForegroundService::class.java).apply {
                        action = ACTION_STOP_TRANSFER
                    }
                    context.startService(intent)
                } else {
                    context.stopService(Intent(context, SqueezeForegroundService::class.java))
                }
            }
        }
    }
}
