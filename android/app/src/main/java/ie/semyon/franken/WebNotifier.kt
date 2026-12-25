package ie.semyon.franken

import android.annotation.SuppressLint
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate
import java.math.BigInteger
import java.security.MessageDigest
import java.util.UUID

const val ACTION_WEB_NOTIFICATION = "ie.semyon.franken.WEB_NOTIFICATION"

// shows websites' notifications as android ones, from an open page or from a push that woke a site's service worker.
// geckoview calls this on the main thread, where live is kept and show, click and dismiss have to run
class WebNotifier(private val ctx: Context) : WebNotificationDelegate {
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Website notifications", NotificationManager.IMPORTANCE_DEFAULT))
        // swiped away or cleared. not in the manifest, so a swipe never starts franken just to tell a page that's gone
        ContextCompat.registerReceiver(ctx.applicationContext, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.getStringExtra(KEY_TOKEN)?.let { live.remove(it)?.dismiss() }
            }
        }, IntentFilter(ACTION_DISMISSED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // lint only sees that gecko's interface promises no thread
    @SuppressLint("ThreadConstraint")
    override fun onShowNotification(n: WebNotification) {
        // android keeps notifications outside the app, where private browsing would leave a trace
        if (n.privateBrowsing) return n.dismiss()
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return n.dismiss()
        // a site can replace its own notification. a late tap or swipe on the old one no longer finds anything
        forget(n)
        val token = "$run:${++posted}"
        live[token] = n
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(ctx, token.hashCode(),
            Intent(ctx, MainActivity::class.java).setAction(ACTION_WEB_NOTIFICATION).putExtra(KEY_TOKEN, token)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val dismissed = PendingIntent.getBroadcast(ctx, token.hashCode(),
            Intent(ACTION_DISMISSED).setPackage(ctx.packageName).putExtra(KEY_TOKEN, token), flags)
        val address = n.origin.substringBefore('^')
        val site = hostOf(address)
        // for a tap after the process has died. other apps can send the intent but can't post as franken, so it's kept
        // here. notification listeners can read this, so the container and the page's address are only hashes
        val saved = Bundle().apply {
            putString(KEY_TOKEN, token)
            putString(KEY_PRINCIPAL, hash(n.origin))
            putString(KEY_SOURCE, n.source?.let { hash(it) })
            if (n.origin == address && isHttp(address)) putString(KEY_ADDRESS, address)
        }
        nm.notify(tagOf(n), ID, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_search)
            .setContentTitle(n.title?.ifBlank { null } ?: site)
            .setContentText(n.text)
            .setStyle(Notification.BigTextStyle().bigText(n.text))
            .setSubText(site)
            .setContentIntent(open)
            .setDeleteIntent(dismissed)
            // not setAutoCancel, android would take it away before a cold start could read it. clicked cancels it
            .addExtras(saved)
            .setOnlyAlertOnce(n.silent)
            .build())
        // a page waiting on showNotification() hangs until it's told
        n.show()
    }

    override fun onCloseNotification(n: WebNotification) {
        forget(n)
        nm.cancel(tagOf(n), ID)
    }

    companion object {
        private const val CHANNEL = "web"
        private const val ID = 1
        private const val ACTION_DISMISSED = "ie.semyon.franken.WEB_NOTIFICATION_DISMISSED"
        private const val KEY_TOKEN = "ie.semyon.franken.token"
        private const val KEY_PRINCIPAL = "ie.semyon.franken.principal"
        private const val KEY_SOURCE = "ie.semyon.franken.source"
        private const val KEY_ADDRESS = "ie.semyon.franken.address"

        // every notification posted gets its own token, and one from an earlier process never looks like one from this
        private val run = UUID.randomUUID().toString()
        private var posted = 0
        private val live = HashMap<String, WebNotification>()

        // not hashCode, a site could pick a tag that lands on another site's notification
        private fun tagOf(n: WebNotification) = hash("${n.origin}|${n.tag}")

        private fun forget(n: WebNotification) {
            live.values.removeAll { it.origin == n.origin && it.tag == n.tag }
        }

        // a tapped notification lets one page come forward. armed by the tap, used once and gone after a few seconds
        private const val FOCUS_MS = 5_000L
        private var focusFor: String? = null
        private var focusUntil = 0L
        private var reopened: String? = null

        // any app can send this intent, so only the token is read from it, and its notification has to be showing
        fun clicked(intent: Intent, browser: Browser) {
            val token = intent.getStringExtra(KEY_TOKEN) ?: return
            val nm = browser.activity.getSystemService(NotificationManager::class.java)
            val shown = nm.activeNotifications.find { it.notification.extras.getString(KEY_TOKEN) == token } ?: return
            live.remove(token)?.let { n ->
                nm.cancel(shown.tag, shown.id)
                focusFor = n.origin.takeIf(::isHttp)
                focusUntil = SystemClock.elapsedRealtime() + FOCUS_MS
                // tells the page, which is where sites focus or open the right view
                return n.click()
            }
            // android can list one for a moment after it's cancelled, so a second tap on it stops here
            if (token.startsWith(run) || token == reopened) return
            // the process has restarted since and gecko no longer knows it, so find the tab it came from.
            // leaving a private file would throw away its edits. the notification stays for another tap
            if (browser.fileSession?.private == true && browser.active?.private == true) return
            reopened = token
            nm.cancel(shown.tag, shown.id)
            val saved = shown.notification.extras
            val principal = saved.getString(KEY_PRINCIPAL) ?: return
            val source = saved.getString(KEY_SOURCE)
            val tabs = browser.store.tabs.filter { !it.private && !it.custom && browser.principalOf(it)?.let { p -> hash(p) } == principal }
            val tab = tabs.filter { hash(it.url) == source }.ifEmpty { tabs }.maxByOrNull { it.lastUsed }
            // only saved for a site outside any container. a group's site never opens with the ordinary cookies
            val address = saved.getString(KEY_ADDRESS)
            if (tab == null && address == null) return
            browser.ui.overlay = Overlay.NONE
            browser.ui.editing = false
            if (tab != null) browser.select(tab) else browser.newTab(address, private = false)
        }

        // for onFocusRequest: true once after a tap, when the page asking is the notification's own site in the same
        // container. another page asking leaves it for the right one. main thread only
        fun takeFocus(session: GeckoSession, url: String): Boolean {
            val wanted = focusFor ?: return false
            val late = SystemClock.elapsedRealtime() > focusUntil
            val match = !late && !session.settings.usePrivateMode && principalOf(url, session.settings.contextId) == wanted
            if (late || match) focusFor = null
            return match
        }

        // null when the tab's group is missing, which must not pass for no group
        private fun Browser.principalOf(tab: Tab): String? {
            val name = tab.group ?: return principalOf(tab.url, null)
            return store.groups.find { it.name == name }?.let { principalOf(tab.url, it.contextId) }
        }

        // what gecko calls the origin: the site's address without a slash, then ^ and the container unless it's the
        // normal one. compared whole, so a partitioned origin never passes for a normal tab
        private fun principalOf(url: String, contextId: String?): String? {
            val address = ADDRESS.find(url)?.value ?: return null
            return if (contextId == null) address else "$address^geckoViewUserContextId=" + safeContextId(contextId)
        }

        private val ADDRESS = Regex("^https?://[^/?#\\\\@\\s]+(?=/)")

        // the same as geckoview's StorageController.createSafeSessionContextId, which is package private
        private fun safeContextId(id: String) = if (id.isEmpty()) "gvctxempty" else "gvctx" + BigInteger(id.toByteArray()).toString(16)

        private fun hash(s: String) =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
