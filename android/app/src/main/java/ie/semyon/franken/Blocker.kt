package ie.semyon.franken

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

// the bridge's name for a level
private val BlockLevel.id get() = name.lowercase()

internal enum class GateDecision { READY, OPEN_ONCE, CANCEL }

/**
 * Native ad block. uBlock Origin runs inside Gecko as a hidden built-in extension,
 * and this class drives it through the franken bridge (blocker/franken-bridge.js).
 */
class Blocker(private val app: Context, private val runtime: GeckoRuntime) {
    var ready by mutableStateOf(false)
        private set
    private var ext: WebExtension? = null
    private var port: WebExtension.Port? = null
    private var nextId = 1
    private val pending = HashMap<Int, (JSONObject) -> Unit>()
    private val queued = ArrayList<JSONObject>()
    private var level: BlockLevel = BlockLevel.STANDARD

    // a failed request leaves the queue. only a tap can let it through or put it back in
    internal inner class Waiter(val byApp: Boolean, private val failed: () -> Unit) {
        val result = GeckoResult<GateDecision>()
        var refused by mutableStateOf(false)
            private set
        // how far ublock got while this page waited, 1 is connected and 2 is ready
        var stage = 0

        fun refuse() {
            refused = true
            failed()
        }

        fun retry() {
            if (!refused) return
            refused = false
            if (filtered) result.complete(GateDecision.READY) else enqueue(this)
        }

        fun openOnce() {
            if (!refused) return
            refused = false
            result.complete(GateDecision.OPEN_ONCE)
        }

        fun cancel() {
            if (!refused && !waiting.remove(this)) return
            refused = false
            main.removeCallbacksAndMessages(this)
            // never an exception, gecko loads the page anyway when a page's own navigation gets one
            result.complete(GateDecision.CANCEL)
        }
    }
    private val waiting = ArrayList<Waiter>()
    // the level ublock has confirmed over the current port, null while it's still loading lists
    private var active: BlockLevel? = null
    // the level ublock was asked for and hasn't answered yet
    private var asked: BlockLevel? = null
    private var installing = false
    private var switching = false
    // a late answer can still come in while ublock is being turned off
    private val filtered get() = level == BlockLevel.OFF || !switching && active == level
    private val main = Handler(Looper.getMainLooper())

    fun install(initial: BlockLevel) {
        level = initial
        load()
    }

    /**
     * Null means ublock already filters with the chosen lists or blocking is off. Otherwise keep the original
     * request, including a form's POST body, until filtering starts or the user decides. Cancel it when replaced.
     * Connecting and getting ready each restart the timer once. Main thread only, after the session is open.
     */
    internal fun gate(byApp: Boolean, failed: () -> Unit): Waiter? {
        if (filtered) return null
        return Waiter(byApp, failed).also(::enqueue)
    }

    private fun enqueue(w: Waiter) {
        Perf.mark("blocker_gate", "hold")
        w.stage = 0
        waiting += w
        startTimer(w)
        // these do nothing while they're already under way, so it only matters after a failure
        if (ext == null) load() else { applyEnabled(); sync() }
    }

    // gecko starts extensions when the first session opens, so this opens one nobody sees until ublock is up
    private var starter: GeckoSession? = null

    fun warmUp() {
        if (ready || starter != null || level == BlockLevel.OFF) return
        starter = GeckoSession().also { it.open(runtime); it.setActive(false) }
    }

    private fun closeStarter() {
        starter?.close()
        starter = null
    }

    private fun startTimer(w: Waiter) {
        main.removeCallbacksAndMessages(w)
        main.postAtTime({ settle(listOf(w), false) }, w, SystemClock.uptimeMillis() + GATE_MS)
    }

    // a stage only counts the first time, or a port that keeps dropping could hold a page forever
    private fun reached(stage: Int) = waiting.filter { it.stage < stage }.forEach {
        it.stage = stage
        startTimer(it)
    }

    private fun settle(waiters: List<Waiter>, ok: Boolean) {
        // these callbacks hold on to pages. the messages stay queued, one can be a site's saved choice
        if (!ok && !ready) pending.clear()
        if (waiters.isEmpty()) return
        Perf.mark("blocker_gate", if (ok) "open" else "denied")
        waiting -= waiters.toSet()
        waiters.forEach {
            main.removeCallbacksAndMessages(it)
            if (ok) it.result.complete(GateDecision.READY) else it.refuse()
        }
    }

    private fun fail(why: String, err: Throwable? = null) {
        Log.e(TAG, why, err)
        active = null
        closeStarter()
        settle(waiting.toList(), false)
    }

    private fun load() {
        if (installing) return
        installing = true
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/ublock/", "uBlock0@raymondhill.net")
            .accept({ e ->
                installing = false
                if (e == null) return@accept fail("ublock install returned nothing")
                ext = e
                Perf.mark("blocker_installed")
                e.setMessageDelegate(delegate, "franken")
                applyEnabled()
            }, { err -> installing = false; fail("ublock install failed", err) })
    }

    // nothing sent over the old port gets an answer any more. what's still queued goes to the next one
    private fun drop() {
        port = null
        ready = false
        active = null
        asked = null
        pending.keys.retainAll(queued.map { it.optInt("id") }.toSet())
    }

    private val delegate = object : WebExtension.MessageDelegate {
        override fun onConnect(p: WebExtension.Port) {
            Perf.mark("blocker_connect")
            drop()
            port = p
            reached(1)
            p.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    if (this@Blocker.port !== port) return
                    val m = message as? JSONObject ?: return
                    if (m.optString("type") == "selfie") { Perf.mark("blocker_selfie", m.optInt("ms")); return }
                    if (m.optString("type") == "phone") { port.postMessage(phone()); return }
                    if (m.optString("type") == "ready") {
                        Perf.mark("blocker_ready", m.optString("after").replace(" ", "_"))
                        ready = true
                        closeStarter()
                        reached(2)
                        // nearly always the level from last time, which saves a round trip before the page can open
                        if (!switching && asked == null && m.optString("level") == level.id) {
                            active = level
                            settle(waiting.toList(), true)
                        }
                        sync()
                        queued.forEach { port.postMessage(it) }
                        queued.clear()
                        return
                    }
                    val id = m.optInt("id", -1)
                    pending.remove(id)?.invoke(m.optJSONObject("result") ?: JSONObject())
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    Perf.mark("blocker_disconnect")
                    if (this@Blocker.port === port) drop()
                }
            })
        }
    }

    // what the bridge needs to know before it fetches new lists
    private fun phone(): JSONObject {
        val me = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return JSONObject().put("type", "phone")
            .put("front", me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
            .put("metered", app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
    }

    // the answer comes once the lists are loaded. one at a time: ublock would call a level unchanged as soon as it's
    // picked, even with its lists still loading for an earlier request
    private fun sync() {
        if (!ready || switching || asked != null || filtered) return
        val want = level
        asked = want
        active = null
        call(JSONObject().put("type", "setLevel").put("level", want.id)) {
            asked = null
            if (!it.has("changed")) return@call fail("ublock couldn't set its lists: ${it.optString("error")}")
            Perf.mark("blocker_level", if (it.optBoolean("changed")) "changed" else "same")
            active = want
            if (filtered) settle(waiting.toList(), true) else sync()
        }
    }

    private fun call(msg: JSONObject, onResult: (JSONObject) -> Unit = {}) {
        val id = nextId++
        msg.put("id", id)
        pending[id] = onResult
        val p = port
        if (p != null && ready) p.postMessage(msg) else queued += msg
    }

    fun setLevel(l: BlockLevel) {
        level = l
        applyEnabled()
        sync()
        if (filtered) settle(waiting.toList(), true)
    }

    // off means the extension is disabled outright, so it costs nothing
    private fun applyEnabled() {
        val e = ext ?: return
        val ctl = runtime.webExtensionController
        val on = level != BlockLevel.OFF
        if (switching || e.metaData.enabled == on) return
        switching = true
        active = null
        val source = WebExtensionController.EnableSource.APP
        val change = if (on) ctl.enable(e, source) else ctl.disable(e, source)
        change.accept({ n ->
            switching = false
            if (n != null) ext = n
            if (!on) {
                pending.clear()
                closeStarter()
                drop()
            }
            // the level can change again before gecko is done
            if (on != (level != BlockLevel.OFF)) applyEnabled()
            sync()
        }, { err -> switching = false; fail("ublock couldn't be turned ${if (on) "on" else "off"}", err) })
    }

    fun stats(url: String, onResult: (blocked: Int, trusted: Boolean) -> Unit) {
        if (level == BlockLevel.OFF || url.isBlank()) return onResult(0, true)
        call(JSONObject().put("type", "stats").put("url", url)) {
            onResult(it.optInt("blocked"), it.optBoolean("trusted"))
        }
    }

    fun setSiteEnabled(url: String, enabled: Boolean, done: (Boolean) -> Unit = {}) =
        call(JSONObject().put("type", "setTrusted").put("url", url).put("trusted", !enabled)) {
            done(!it.optBoolean("trusted"))
        }

    fun pickElement() = call(JSONObject().put("type", "pick"))

    fun resetHidden(host: String, done: (Int) -> Unit) =
        call(JSONObject().put("type", "resetHidden").put("hostname", host)) { done(it.optInt("removed")) }

    fun setDark(on: Boolean) = call(JSONObject().put("type", "dark").put("on", on))

    fun setReader(on: Boolean, done: (ok: Boolean, error: String?) -> Unit) =
        call(JSONObject().put("type", "reader").put("on", on)) { done(it.optBoolean("ok"), it.optString("error").ifBlank { null }) }

    // the page's article as paragraphs, empty when readability finds none
    fun articleText(done: (title: String, parts: List<String>) -> Unit) =
        call(JSONObject().put("type", "text")) { r ->
            val parts = r.optJSONArray("parts") ?: JSONArray()
            done(r.optString("title"), (0 until parts.length()).map(parts::optString).filter { it.isNotBlank() })
        }

    // the page as one html file, and the address it was made from
    fun offlineCopy(done: (html: String?, url: String, error: String?) -> Unit) =
        call(JSONObject().put("type", "offline")) {
            done(it.optString("html").ifEmpty { null }, it.optString("url"), it.optString("error").ifBlank { null })
        }

    val version: String get() = ext?.metaData?.version ?: "not loaded"

    companion object {
        private const val TAG = "FrankenBlocker"
        private const val GATE_MS = 30_000L
    }
}
