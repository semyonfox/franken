package ie.semyon.franken

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Native ad block. uBlock Origin runs inside Gecko as a hidden built-in extension,
 * and this class drives it through the franken bridge (blocker/franken-bridge.js).
 */
class Blocker(private val runtime: GeckoRuntime) {
    var ready by mutableStateOf(false)
        private set
    private var ext: WebExtension? = null
    private var port: WebExtension.Port? = null
    private var nextId = 1
    private val pending = HashMap<Int, (JSONObject) -> Unit>()
    private val queued = ArrayList<JSONObject>()
    private var level: BlockLevel = BlockLevel.STANDARD

    fun install(initial: BlockLevel) {
        level = initial
        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/ublock/", "uBlock0@raymondhill.net")
            .accept({ e ->
                if (e == null) return@accept
                ext = e
                e.setMessageDelegate(delegate, "franken")
                applyEnabled()
            }, { err -> Log.e(TAG, "ublock install failed", err) })
    }

    private val delegate = object : WebExtension.MessageDelegate {
        override fun onConnect(p: WebExtension.Port) {
            Perf.mark("blocker_connect")
            port = p
            p.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val m = message as? JSONObject ?: return
                    if (m.optString("type") == "selfie") { Perf.mark("blocker_selfie", m.optInt("ms")); return }
                    if (m.optString("type") == "ready") {
                        Perf.mark("blocker_ready", m.optString("after").replace(" ", "_"))
                        ready = true
                        call(JSONObject().put("type", "setLevel").put("level", levelName())) {
                            Perf.mark("blocker_level", if (it.optBoolean("changed")) "changed" else "same")
                        }
                        queued.forEach { port.postMessage(it) }
                        queued.clear()
                        return
                    }
                    val id = m.optInt("id", -1)
                    pending.remove(id)?.invoke(m.optJSONObject("result") ?: JSONObject())
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    Perf.mark("blocker_disconnect")
                    if (this@Blocker.port === port) {
                        this@Blocker.port = null
                        ready = false
                    }
                }
            })
        }
    }

    private fun levelName() = if (level == BlockLevel.STRICT) "strict" else "standard"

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
        if (l != BlockLevel.OFF) call(JSONObject().put("type", "setLevel").put("level", levelName()))
    }

    // off means the extension is disabled outright, so it costs nothing
    private fun applyEnabled() {
        val e = ext ?: return
        val ctl = runtime.webExtensionController
        val wantOn = level != BlockLevel.OFF
        val isOn = e.metaData.enabled
        if (wantOn && !isOn) ctl.enable(e, WebExtensionController.EnableSource.APP).accept { it?.let { n -> ext = n } }
        if (!wantOn && isOn) ctl.disable(e, WebExtensionController.EnableSource.APP).accept { it?.let { n -> ext = n } }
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
            val a = r.optJSONArray("parts")
            done(r.optString("title"), (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotBlank() })
        }

    val version: String get() = ext?.metaData?.version ?: "not loaded"

    companion object {
        private const val TAG = "FrankenBlocker"
    }
}
