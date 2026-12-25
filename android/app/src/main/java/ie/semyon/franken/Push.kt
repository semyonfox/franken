package ie.semyon.franken

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebPushDelegate
import org.mozilla.geckoview.WebPushSubscription
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import java.io.File
import java.security.MessageDigest

// web push without google or mozilla: each site's subscription is a unifiedpush registration with whichever
// distributor app the user has installed (ntfy, which can point at their own server). the distributor holds the
// connection, wakes franken with the site's message already decrypted, and franken hands it to the site's service
// worker. with no distributor installed, subscribing fails and the page sees that, as in a browser without push
class WebPush(private val app: FrankenApp) : WebPushDelegate {
    private val main = Handler(Looper.getMainLooper())
    private val file = File(app.filesDir, "push.json")
    private class Pending(val scope: String, val key: ByteArray?, val result: GeckoResult<WebPushSubscription>)
    private val pending = HashMap<String, Pending>()

    class Sub(val scope: String, val endpoint: String, val appServerKey: ByteArray?, val pubKey: ByteArray, val auth: ByteArray) {
        fun gecko() = WebPushSubscription(scope, endpoint, appServerKey, pubKey, auth)
        fun json(): JSONObject = JSONObject().put("scope", scope).put("endpoint", endpoint)
            .put("key", appServerKey?.let(::b64) ?: "").put("pub", b64(pubKey)).put("auth", b64(auth))
    }

    // instance name -> subscription. the instance is derived from the scope, so it's stable and needs no lookup table
    private val subs: MutableMap<String, Sub> = load()

    val sites: List<String> get() = synchronized(subs) { subs.values.map { hostOf(it.scope) }.distinct().sorted() }
    val hasDistributor: Boolean get() = UnifiedPush.getDistributors(app).isNotEmpty()
    val distributor: String? get() = UnifiedPush.getAckDistributor(app) ?: UnifiedPush.getSavedDistributor(app)

    override fun onSubscribe(scope: String, appServerKey: ByteArray?): GeckoResult<WebPushSubscription> {
        val instance = instanceOf(scope)
        synchronized(subs) { subs[instance] }?.let { existing ->
            if (existing.appServerKey.contentEquals(appServerKey)) return GeckoResult.fromValue(existing.gecko())
        }
        val r = GeckoResult<WebPushSubscription>()
        if (!hasDistributor) {
            app.pushMessage("${hostOf(scope)} wants to notify you while Franken is closed. That needs a push app like ntfy, see Settings, Privacy")
            return GeckoResult.fromException(IllegalStateException("no unifiedpush distributor installed"))
        }
        UnifiedPush.tryUseCurrentOrDefaultDistributor(app) { ok ->
            if (!ok) {
                r.completeExceptionally(IllegalStateException("no unifiedpush distributor chosen"))
                return@tryUseCurrentOrDefaultDistributor
            }
            val ask = Pending(scope, appServerKey, r)
            // the distributor only answers once per instance, so an earlier ask for the same site is over
            pending.put(instance, ask)?.result?.completeExceptionally(IllegalStateException("replaced by a newer subscription"))
            val vapid = appServerKey?.let(::b64)
            runCatching { UnifiedPush.register(app, instance, "Franken: ${hostOf(scope)}", vapid) }
                .onFailure { e -> if (pending.remove(instance, ask)) r.completeExceptionally(e) }
            // a distributor that never answers would leave the page waiting forever
            main.postDelayed({
                if (pending.remove(instance, ask)) r.completeExceptionally(IllegalStateException("push distributor didn't answer"))
            }, 30_000)
        }
        return r
    }

    override fun onGetSubscription(scope: String): GeckoResult<WebPushSubscription> =
        GeckoResult.fromValue(synchronized(subs) { subs[instanceOf(scope)] }?.gecko())

    override fun onUnsubscribe(scope: String): GeckoResult<Void> {
        forget(instanceOf(scope))
        return GeckoResult.fromValue(null)
    }

    fun forgetSite(host: String) {
        synchronized(subs) { subs.filterValues { hostOf(it.scope) == host }.keys.toList() }.forEach(::forget)
    }

    private fun forget(instance: String) {
        runCatching { UnifiedPush.unregister(app, instance) }
        synchronized(subs) { subs.remove(instance) }
        save()
    }

    // ---- from the distributor, through PushReceiver -----------------------------------------

    // a new subscription, or the distributor moving an existing one to a new address
    fun onEndpoint(endpoint: PushEndpoint, instance: String) = main.post {
        val waiting = pending.remove(instance)
        val keys = endpoint.pubKeySet ?: run {
            waiting?.result?.completeExceptionally(IllegalStateException("distributor gave no encryption keys"))
            return@post
        }
        val old = synchronized(subs) { subs[instance] }
        val sub = Sub(waiting?.scope ?: old?.scope ?: return@post, endpoint.url, waiting?.key ?: old?.appServerKey, unb64(keys.pubKey), unb64(keys.auth))
        synchronized(subs) { subs[instance] = sub }
        save()
        if (waiting != null) waiting.result.complete(sub.gecko())
        else app.runtime?.webPushController?.onSubscriptionChanged(sub.scope)
    }

    fun onFailed(reason: FailedReason, instance: String) = main.post {
        Log.w(TAG, "registration failed for $instance: $reason")
        pending.remove(instance)?.result?.completeExceptionally(IllegalStateException("push registration failed: $reason"))
    }

    fun onUnregistered(instance: String) = main.post {
        val sub = synchronized(subs) { subs.remove(instance) } ?: return@post
        save()
        app.runtime?.webPushController?.onSubscriptionChanged(sub.scope)
    }

    fun onMessage(message: PushMessage, instance: String) = main.post {
        val sub = synchronized(subs) { subs[instance] } ?: return@post
        // only aes128gcm messages the connector could decrypt reach the page, the rest can't be read anyway
        if (!message.decrypted) { Log.w(TAG, "dropped an undecrypted push for ${sub.scope}"); return@post }
        app.ensureRuntime().webPushController.onPushEvent(sub.scope, message.content.takeIf { it.isNotEmpty() })
    }

    private fun load(): MutableMap<String, Sub> {
        val m = HashMap<String, Sub>()
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return m
        o.keys().forEach { k ->
            val s = o.getJSONObject(k)
            m[k] = Sub(s.getString("scope"), s.getString("endpoint"), s.optString("key").ifBlank { null }?.let(::unb64), unb64(s.getString("pub")), unb64(s.getString("auth")))
        }
        return m
    }

    private fun save() {
        val o = JSONObject()
        synchronized(subs) { subs.forEach { (k, v) -> o.put(k, v.json()) } }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }

    companion object {
        private const val TAG = "FrankenPush"
        fun instanceOf(scope: String): String =
            MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        fun unb64(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}

// the distributor's way in. it can start franken's process with no activity open, which is the point
class PushReceiver : PushService() {
    private val push: WebPush get() = (application as FrankenApp).also { it.ensureRuntime() }.push
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) { push.onEndpoint(endpoint, instance) }
    override fun onMessage(message: PushMessage, instance: String) { push.onMessage(message, instance) }
    override fun onRegistrationFailed(reason: FailedReason, instance: String) { push.onFailed(reason, instance) }
    override fun onUnregistered(instance: String) { push.onUnregistered(instance) }
}
