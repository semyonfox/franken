package ie.semyon.franken

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

const val ACTION_DOWNLOADS = "ie.semyon.franken.DOWNLOADS"
internal const val DOWNLOAD_CHANNEL = "downloads"
private const val TRANSFER_ID = 8704
private const val INACTIVE_ID = 8705
private const val COMPLETE_ID = 8706

fun Transfer.statusLabel(): String {
    val progress = when {
        received <= 0 -> if (total > 0) "0 B of ${size(total)}" else "0 B"
        total > 0 -> "${size(received)} of ${size(total)}"
        else -> size(received)
    }
    return when (state) {
        TransferState.QUEUED -> "Queued"
        TransferState.WAITING -> reason
        TransferState.RETRY -> "Reconnecting"
        TransferState.STOPPING -> "Pausing"
        TransferState.PAUSED -> "Paused · $progress"
        TransferState.LINK -> "New link needed"
        TransferState.RESTART -> "Restart needed"
        TransferState.FAILED -> reason.ifEmpty { "Download interrupted" }
        TransferState.SAVING -> "Saving file"
        TransferState.ACTIVE -> {
            val left = if (speed > 0 && total > 0) (total - received) / speed else 0
            val eta = when {
                left >= 3600 -> " · ${left / 3600} h ${left / 60 % 60} min left"
                left >= 60 -> " · ${left / 60} min left"
                left > 0 -> " · $left s left"
                else -> ""
            }
            if (speed > 0) "$progress · ${size(speed)}/s$eta" else progress
        }
    }
}

// every download notification opens Files, never the file itself
private fun Context.downloadBuilder(): Notification.Builder {
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(DOWNLOAD_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
    )
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val intent = Intent(this, MainActivity::class.java).setAction(ACTION_DOWNLOADS)
    return Notification.Builder(this, DOWNLOAD_CHANNEL)
        .setContentIntent(PendingIntent.getActivity(this, 0, intent, flags))
        .setVisibility(Notification.VISIBILITY_SECRET)
}

private fun Context.notification(item: Transfer?, active: Boolean): Notification {
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val builder = downloadBuilder()
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setOngoing(active)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setContentTitle(when {
            item == null -> "Downloads"
            item.private -> "Private download"
            else -> item.name
        })
    if (item != null) {
        builder.setContentText(item.statusLabel())
        if (active) builder.setProgress(100, (100.0 * item.received / item.total.coerceAtLeast(1)).toInt(), item.total <= 0)
        fun action(label: String) {
            val command = Intent(this, DownloadAction::class.java).setAction(label).putExtra("id", item.id)
            builder.addAction(Notification.Action.Builder(null, label,
                PendingIntent.getBroadcast(this, item.id.hashCode(), command, flags)).build())
        }
        if (item.state == TransferState.PAUSED) action("Resume")
        if (item.state == TransferState.ACTIVE && item.canResume) action("Pause")
        if (item.state != TransferState.SAVING) action("Cancel")
    }
    return builder.build()
}

internal fun FrankenApp.downloadNotice(item: Transfer?) {
    val manager = getSystemService(NotificationManager::class.java)
    if (item == null || item.private || item.state == TransferState.STOPPING) manager.cancel(INACTIVE_ID)
    else runCatching { manager.notify(INACTIVE_ID, notification(item, false)) }
}

// for normal downloads only. a Download doesn't say whether it came from a private tab, so the caller has to check.
// the uri tag gives each file its own notification, apart from the ones the service and job remove when they stop
internal fun FrankenApp.downloadComplete(file: Download) {
    runCatching {
        val notice = downloadBuilder()
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(file.name)
            .setContentText(if (file.size > 0) "Download complete · ${size(file.size)}" else "Download complete")
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(file.uri, COMPLETE_ID, notice)
    }
}

class DownloadAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val transfers = (context.applicationContext as FrankenApp).transfers
        val item = transfers.items.find { it.id == intent.getStringExtra("id") } ?: return
        when (intent.action) {
            "Pause" -> transfers.pause(item)
            "Resume" -> transfers.resume(item)
            "Cancel" -> transfers.cancel(item)
        }
    }
}

private fun Transfers.current() = items.firstOrNull { it.state == TransferState.ACTIVE } ?: items.firstOrNull()

class DownloadService : Service() {
    private val transfers get() = (application as FrankenApp).transfers

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).cancel(INACTIVE_ID)
        startForeground(TRANSFER_ID, notification(transfers.current(), true))
        transfers.service = this
        transfers.reconcile()
        return START_NOT_STICKY
    }

    fun refresh() {
        getSystemService(NotificationManager::class.java).notify(TRANSFER_ID, notification(transfers.current(), true))
    }

    fun finish() {
        transfers.service = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        transfers.pauseAll(force = true)
        finish()
    }

    override fun onDestroy() {
        if (transfers.service === this) transfers.service = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

// the persisted job lets Android restart interrupted work after a reboot without
// starting a data-sync foreground service from a boot receiver
class DownloadJob : JobService() {
    private val transfers get() = (application as FrankenApp).transfers
    private var params: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!transfers.hasWork) return false
        this.params = params
        transfers.job = this
        transfers.reconcile()
        refresh()
        return this.params != null
    }

    fun refresh() {
        val p = params ?: return
        if (Build.VERSION.SDK_INT >= 34 && transfers.service == null) {
            setNotification(p, TRANSFER_ID, notification(transfers.current(), true), JOB_END_NOTIFICATION_POLICY_REMOVE)
        }
    }

    fun finish(reschedule: Boolean = false) {
        val p = params ?: return
        transfers.job = null
        params = null
        jobFinished(p, reschedule)
    }

    override fun onStopJob(params: JobParameters): Boolean {
        transfers.job = null
        this.params = null
        transfers.checkpoint()
        return transfers.hasWork
    }
}
