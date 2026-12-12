package me.thenano.yamibo.yamibo_app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.notification.AndroidNotificationMetadata
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueEntry
import me.thenano.yamibo.yamibo_app.repository.download.DownloadRuntime
import me.thenano.yamibo.yamibo_app.repository.download.DownloadStatus
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey

class DownloadForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repository = DownloadRuntime.repository
        val initial = notificationState(repository?.queue?.value.orEmpty())
        // A deferred initial notification can replace a later notify(). Always promote
        // every start request with the current task before acknowledging a pending stop.
        startAsForeground(buildNotification(initial))
        if (!AndroidDownloadBackgroundController.foregroundStarted(this, startId)) return START_NOT_STICKY
        if (repository == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (observer?.isActive != true) {
            observer = scope.launch {
                var displayed = initial
                repository.queue
                    .map(::notificationState)
                    .distinctUntilChanged()
                    .collect { state ->
                        if (state != null && state != displayed) {
                            notificationManager().notify(NOTIFICATION_ID, buildNotification(state))
                            displayed = state
                        }
                    }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // A posted update can race the system's removal of the foreground notification.
        if (DownloadRuntime.repository?.queue?.value.orEmpty().none { it.isActiveDownload }) {
            notificationManager().cancel(NOTIFICATION_ID)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private data class NotificationState(val total: Int, val text: String)

    private fun notificationState(entries: List<DownloadQueueEntry>): NotificationState? {
        val current = entries.firstOrNull { it.status == DownloadStatus.Downloading }
            ?: entries.firstOrNull { it.isActiveDownload } ?: return null
        return NotificationState(entries.count { it.isActiveDownload }, current.notificationText())
    }

    private fun buildNotification(state: NotificationState?): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(AndroidNotificationMetadata.SMALL_ICON_RES_ID)
            .setContentTitle("Yamibo 下載")
            .setContentText(state?.text ?: "準備下載")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(state?.total ?: 1, 0, false)
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        notificationManager().createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "下載",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun notificationManager(): NotificationManager =
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        private const val CHANNEL_ID = "yamibo_downloads"
        private const val NOTIFICATION_ID = 42030

        fun startIntent(context: Context): Intent =
            Intent(context, DownloadForegroundService::class.java)
    }
}

private fun DownloadQueueEntry.notificationText(): String {
    val page = (key as? ThreadPageDownloadKey)?.page
    return if (page != null) "$title · 第 $page 頁" else title
}
