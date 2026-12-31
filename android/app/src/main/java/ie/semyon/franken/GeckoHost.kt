package ie.semyon.franken

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.webkit.URLUtil
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse

// what the browser and an installed site's window both need from gecko, so the two can't drift apart

// one per session. a late answer or tap must never open the page a newer request replaced
internal class PageGate {
    var held by mutableStateOf<Blocker.Waiter?>(null)
        private set

    // a refresh or redirect from the previous page mustn't replace the user's choice
    fun ignore(request: GeckoSession.NavigationDelegate.LoadRequest) =
        held?.let { it.byApp || it.refused } == true && !request.isDirectNavigation && !request.hasUserGesture

    fun hold(blocker: Blocker, byApp: Boolean, failed: () -> Unit = {}, done: (GateDecision) -> Unit) {
        cancel()
        val request = blocker.gate(byApp, failed) ?: return done(GateDecision.READY)
        held = request
        request.result.accept { answer ->
            if (held !== request) return@accept done(GateDecision.CANCEL)
            held = null
            done(answer ?: GateDecision.CANCEL)
        }
    }

    fun cancel() {
        held?.cancel()
        held = null
    }
}

// detach the page behind the choice from the keyboard and talkback without closing its session
internal fun GeckoView.showPage(next: GeckoSession?) {
    if (session === next) return
    if (session != null) releaseSession()
    if (next != null) setSession(next)
}

// everything here applies to the whole runtime, whichever of the two opened first
fun GeckoRuntimeSettings.follow(s: Settings) {
    setForceUserScalableEnabled(s.forceZoom)
    setPreferredColorScheme(
        when (s.theme) {
            ThemeMode.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
            ThemeMode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            ThemeMode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
        },
    )
    setAllowInsecureConnections(if (s.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
    val dns = s.dns.uri
    if (dns != null) {
        setTrustedRecursiveResolverUri(dns)
        setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
    } else {
        setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
    }
}

// addresses inside the phone or the browser, which no page gets to hand to another app
private val LOCAL_SCHEMES = setOf("file", "content", "resource", "chrome", "jar", "moz-extension", "view-source", "about", "data", "blob", "javascript")

// a page's link to another app. the page writes every part of an intent: address, so only what a browser link needs
// is kept. true if an app opened. otherwise fallback gets the web address the link carries for that case, if it has one
fun Activity.openExternal(uri: String, fallback: (String?) -> Unit): Boolean {
    val intent = runCatching {
        if (uri.startsWith("intent:", ignoreCase = true)) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
    }.getOrNull()
    if (intent != null && intent.scheme?.lowercase() !in LOCAL_SCHEMES) {
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        // replaces the page's own flags. the other app opens in its own task rather than inside franken's
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        // besides a missing app, android throws for one that isn't exported or an address it won't pass on
        if (runCatching { startActivity(intent) }.isSuccess) return true
    }
    fallback(runCatching { intent?.getStringExtra("browser_fallback_url") }.getOrNull()?.takeIf(::isHttp))
    return false
}

// a landscape video turns the screen sideways like other browsers, a portrait one is left alone
fun videoOrientation(fullscreen: Boolean, video: MediaSession.ElementMetadata?): Int =
    if (fullscreen && video != null && video.width > video.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

class GeckoControls(private val m: MediaSession) : MediaControls {
    override fun play() = m.play()
    override fun pause() = m.pause()
    override fun stop() = m.stop()
    override fun seekTo(seconds: Double) = m.seekTo(seconds, false)
}

// a request without cookies that nothing caches. redirects aren't followed, one could lead somewhere franken didn't
// choose. null for any failure, or when no answer came in time. gecko can't cancel a request, so settled runs once it's
// done with this one even if nobody waits any more, and an answer that comes too late is still closed or its connection
// would stay open. main thread only, where gecko delivers the answer
@SuppressLint("WrongConstant") // geckoview's own annotation leaves out that the fetch flags combine
suspend fun <T> GeckoWebExecutor.fetchAnonymous(
    request: WebRequest,
    timeoutMs: Long = Long.MAX_VALUE,
    private: Boolean = false,
    settled: () -> Unit = {},
    use: suspend (WebResponse) -> T,
): T? {
    val answered = CompletableDeferred<Unit>()
    var response: WebResponse? = null
    var gone = false
    fun settle(r: WebResponse?) {
        if (gone) r?.drop() else response = r
        if (answered.complete(Unit)) settled()
    }
    val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS or
        if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
    // gecko throws for an address it can't use
    runCatching { fetch(request, flags).accept({ settle(it) }, { settle(null) }) }.onFailure { settle(null) }
    try {
        withTimeoutOrNull(timeoutMs) { answered.await() }
        return response?.let { use(it) }
    } finally {
        gone = true
        response?.drop()
    }
}

// a stream that won't close is gecko's to clean up, and no reason to take the browser down
private fun WebResponse.drop() {
    runCatching { body?.close() }
}

// zero is what blob addresses answer with. a 206 is only part of the file
val WebResponse.isWholeFile get() = (statusCode in 200..299 || statusCode == 0) && statusCode != 206

val WebResponse.contentType: String? get() = header("Content-Type")?.substringBefore(';')?.trim()

// URLUtil swaps a suffix that disagrees with the type, so application/octet-stream turns Unknown.mp4 into Unknown.bin.
// only a type mimeOf takes as meaningful may correct the name, otherwise the one from Content-Disposition or the
// address keeps its suffix
val WebResponse.meaningfulType: String? get() = contentType?.takeIf { mimeOf("", it) != mimeOf("") }

fun WebResponse.downloadName(): String =
    fileName(URLUtil.guessFileName(uri, header("Content-Disposition"), meaningfulType))

fun sameOrigin(a: String, b: String): Boolean {
    val x = Uri.parse(a)
    val y = Uri.parse(b)
    return x.scheme == y.scheme && x.host == y.host && x.port == y.port
}

// android's side of a permission, and which page the user is looking at. PagePermissions does the rest
interface PermissionHost {
    val store: Store
    var permissionAsk: PermissionAsk?

    // the session of the page on screen
    val front: GeckoSession?
    fun onScreen(session: GeckoSession): Boolean

    // answers whether the session is still open on the site it shows now
    fun watchSite(session: GeckoSession): () -> Boolean

    // done gets false if the page went away while android was asking
    fun requestAndroid(session: GeckoSession, perms: List<String>, here: () -> Boolean, done: (Boolean) -> Unit)
}
