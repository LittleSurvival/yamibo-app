package me.thenano.yamibo.yamibo_app.download

import android.content.Context
import androidx.core.content.ContextCompat
import me.thenano.yamibo.yamibo_app.repository.download.DownloadBackgroundController
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueEntry

class AndroidDownloadBackgroundController(
    context: Context,
) : DownloadBackgroundController {
    private val appContext = context.applicationContext

    override fun onQueueChanged(entries: List<DownloadQueueEntry>) {
        setActive(appContext, entries.any { it.isActiveDownload })
    }

    // Android may deliver onStartCommand after the last download finishes. Stopping a
    // requested service before startForeground has acknowledged it can crash the process.
    private enum class Phase { Idle, Starting, StopAfterStart, Running }

    internal companion object {
        private val lock = Any()
        private var phase = Phase.Idle

        private fun setActive(context: Context, active: Boolean) = synchronized(lock) {
            when (phase) {
                Phase.Idle -> if (active) {
                    ContextCompat.startForegroundService(context, DownloadForegroundService.startIntent(context))
                    phase = Phase.Starting
                }
                Phase.Starting, Phase.StopAfterStart -> phase = if (active) Phase.Starting else Phase.StopAfterStart
                Phase.Running -> if (!active) {
                    context.stopService(DownloadForegroundService.startIntent(context))
                    phase = Phase.Idle
                }
            }
            Unit
        }

        /** No Service or Activity is retained between callbacks. */
        fun foregroundStarted(service: DownloadForegroundService, startId: Int): Boolean = synchronized(lock) {
            if (phase == Phase.StopAfterStart || phase == Phase.Idle) {
                service.stopSelf(startId)
                phase = Phase.Idle
                false
            } else {
                phase = Phase.Running
                true
            }
        }
    }
}
