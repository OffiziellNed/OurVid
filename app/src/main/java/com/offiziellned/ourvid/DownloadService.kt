package com.offiziellned.ourvid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Menjalankan download sebagai foreground service supaya tetap jalan saat layar mati / aplikasi ditutup. */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false
    private var lastNotify = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            Engine.cancel()
            return START_NOT_STICKY
        }
        if (running || intent == null) return START_NOT_STICKY
        val req = DownloadRequest(
            url = intent.getStringExtra(EXTRA_URL).orEmpty(),
            mode = Mode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: Mode.VIDEO.name),
            quality = Quality(
                label = intent.getStringExtra(EXTRA_QLABEL) ?: "Terbaik",
                height = intent.getIntExtra(EXTRA_HEIGHT, 0).takeIf { it > 0 },
                kbps = intent.getIntExtra(EXTRA_KBPS, 0).takeIf { it > 0 }
            ),
            playlist = intent.getBooleanExtra(EXTRA_PLAYLIST, false),
            cookies = intent.getStringExtra(EXTRA_COOKIES)?.let { File(it) }
        )
        running = true
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildProgress(0f, "Menyiapkan…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OurVid:download").apply { acquire(3 * 60 * 60 * 1000L) }

        scope.launch {
            Engine.runDownload(applicationContext, req) { p, detail ->
                val now = System.currentTimeMillis()
                if (now - lastNotify > 700) {
                    lastNotify = now
                    notifySafe(NOTIF_ID, buildProgress(p, detail))
                }
            }
            val st = Engine.state.value
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            when (st.phase) {
                Phase.DONE -> notifySafe(NOTIF_DONE_ID, buildFinished("Selesai", "Tersimpan di Download/OurVid"))
                Phase.ERROR -> notifySafe(NOTIF_DONE_ID, buildFinished("Download gagal", st.errorMessage ?: ""))
                else -> {}
            }
            running = false
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildProgress(p: Float, detail: String): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = Engine.state.value.title ?: "Mengunduh…"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(if (detail.isBlank()) "${p.toInt()}%" else "${p.toInt()}% · $detail")
            .setProgress(100, p.toInt(), p <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Batal", cancel)
            .build()
    }

    private fun buildFinished(title: String, text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun notifySafe(id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(this).notify(id, n)
        } catch (_: SecurityException) {
            // izin notifikasi ditolak: download tetap jalan
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Download", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 1
        private const val NOTIF_DONE_ID = 2
        private const val ACTION_CANCEL = "com.offiziellned.ourvid.CANCEL"
        private const val EXTRA_URL = "url"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_QLABEL = "qlabel"
        private const val EXTRA_HEIGHT = "height"
        private const val EXTRA_KBPS = "kbps"
        private const val EXTRA_PLAYLIST = "playlist"
        private const val EXTRA_COOKIES = "cookies"

        fun start(ctx: Context, req: DownloadRequest) {
            val i = Intent(ctx, DownloadService::class.java)
                .putExtra(EXTRA_URL, req.url)
                .putExtra(EXTRA_MODE, req.mode.name)
                .putExtra(EXTRA_QLABEL, req.quality.label)
                .putExtra(EXTRA_HEIGHT, req.quality.height ?: 0)
                .putExtra(EXTRA_KBPS, req.quality.kbps ?: 0)
                .putExtra(EXTRA_PLAYLIST, req.playlist)
                .putExtra(EXTRA_COOKIES, req.cookies?.absolutePath)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun cancel(ctx: Context) {
            Engine.cancel()
        }
    }
}
