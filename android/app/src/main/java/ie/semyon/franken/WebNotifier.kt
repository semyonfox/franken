package ie.semyon.franken

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate

const val ACTION_WEB_NOTIFICATION = "ie.semyon.franken.WEB_NOTIFICATION"
const val EXTRA_NOTIFICATION_ID = "id"

// shows websites' notifications as android ones. they only arrive while franken is running: there's no push
// service behind them, so a site can't wake a closed app the way chrome's push does
class WebNotifier(private val ctx: Context) : WebNotificationDelegate {
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Website notifications", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onShowNotification(n: WebNotification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val id = idOf(n)
        live[id] = n
        val open = PendingIntent.getActivity(ctx, id,
            Intent(ctx, MainActivity::class.java).setAction(ACTION_WEB_NOTIFICATION).putExtra(EXTRA_NOTIFICATION_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val site = hostOf(n.origin ?: n.source ?: "")
        nm.notify(TAG, id, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_search)
            .setContentTitle(n.title?.ifBlank { null } ?: site)
            .setContentText(n.text)
            .setStyle(Notification.BigTextStyle().bigText(n.text))
            .setSubText(site)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(n.silent)
            .build())
    }

    override fun onCloseNotification(n: WebNotification) {
        val id = idOf(n)
        live.remove(id)
        nm.cancel(TAG, id)
    }

    companion object {
        private const val CHANNEL = "web"
        private const val TAG = "web"
        private val live = HashMap<Int, WebNotification>()

        private fun idOf(n: WebNotification) = "${n.origin}|${n.tag}".hashCode()

        // tells the page its notification was tapped, which is where sites focus or open the right view
        fun clicked(id: Int) = live.remove(id)?.click()
    }
}
