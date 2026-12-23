package ie.semyon.franken

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.os.Handler
import android.os.Looper
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.HistoryDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.ProgressDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.TranslationsController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

// a geckoresult can only complete once, and a late picker or a double tap would otherwise try again and crash
class PendingPrompt(val prompt: PromptDelegate.BasePrompt, val result: GeckoResult<PromptResponse>, val session: GeckoSession) {
    private var settled = false
    fun done(r: PromptResponse) { if (!settled) { settled = true; result.complete(r) } }
    // gecko reads a dismissal as cancel, stay or don't send for every kind of prompt that's shown
    fun dismiss() { if (!settled && !prompt.isComplete) { settled = true; result.complete(prompt.dismiss()) } }
}

// background tabs that keep a live gecko session, see trimSessions
const val KEEP_SESSIONS = 3

// a navigation held back until the blocker filters. compared by identity, so a newer one makes the last one void
private class Held(val byApp: Boolean) {
    var refused by mutableStateOf(false)
}

// per session, kept in memory only and dropped with the session, so a private tab's history goes with it
private class SessionNav {
    // waiting for the blocker, or refused by it with nothing on screen to go back to
    var held by mutableStateOf<Held?>(null)
    // from there until its first page arrives. gecko's own empty page is white, even in dark mode
    var bare by mutableStateOf(false)
    // the last address gecko committed. null until a real one, every new session first reports about:blank
    var shown: String? = null
    // handed history to restore that hasn't committed a page yet
    var restoring = false
    // the shown page's state from before load(), in case that load turns into a download
    var live: GeckoSession.SessionState? = null
    var saved: String? = null

    // gecko opens every session on about:blank. until the held page gets to load, that mustn't replace the tab's own
    // address, title or history
    val empty get() = shown == null && held != null

    fun keep(tab: Tab) {
        // a second load before anything commits keeps the first, which is still what's on screen
        if (live != null || saved != null) return
        live = tab.liveState
        saved = tab.savedState
    }

    fun commit(url: String) {
        if (url == "about:blank" && shown == null) return
        shown = url
        bare = false
        if (held?.refused == true) held = null
        restoring = false
        live = null
        saved = null
    }
}

// what each live session has actually shown. load() and new windows set tab.url before gecko commits anything,
// and a navigation that turns into a download never commits, see settleDownloadNavigation. outside Browser because
// sessions outlast it when android recreates the activity, and a held page can still be waiting then
private val navs = java.util.WeakHashMap<GeckoSession, SessionNav>()

// only the first answer counts, for the same reason as PendingPrompt
class PermissionAsk(
    val host: String,
    val label: String,
    val private: Boolean,
    val session: GeckoSession,
    private val answer: PermissionAsk.(allow: Boolean, remember: Boolean) -> Unit,
) {
    private var answered = false
    fun onAnswer(allow: Boolean, remember: Boolean) { if (!answered) { answered = true; answer(this, allow, remember) } }
}

// UPDATE and OPTIONAL list only what the extension doesn't have yet. data is what it says it collects, in mozilla's
// names such as "locationInfo", and has to be on screen next to the permissions
class InstallAsk(
    val ext: WebExtension,
    val kind: Kind,
    val permissions: List<String>,
    val origins: List<String>,
    val data: List<String>,
    private val answer: InstallAsk.(Boolean) -> Unit,
) {
    enum class Kind { INSTALL, UPDATE, OPTIONAL }

    private var answered = false
    fun onAnswer(allow: Boolean) { if (!answered) { answered = true; answer(this, allow) } }
}

class ContextAsk(val tab: Tab, val element: ContentDelegate.ContextElement)

class Undo(val tab: Tab, val index: Int, val wasActive: Boolean)

class Browser(
    val activity: MainActivity,
    val runtime: GeckoRuntime,
    val store: Store,
    val blocker: Blocker,
) {
    val view: GeckoView = BrowserView(activity)

    // pull to refresh only engages when the active page sits at its very top. pages that scroll an inner
    // element keep scrollY at 0, so a pull there refreshes too. gecko's input results could tell them apart later
    val refresher: SwipeRefreshLayout = SwipeRefreshLayout(activity).apply {
        addView(view)
        setColorSchemeColors(0xFF1F8A5B.toInt())
        setOnChildScrollUpCallback { _, _ -> (active?.scrollY ?: 0) > 0 || fullscreen }
        setOnRefreshListener { active?.let { reload(it) } ?: run { isRefreshing = false } }
    }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val uploadRoot = File(activity.cacheDir, "web-uploads")
    val uploads = Uploads(this, uploadRoot)
    private val settings get() = store.settings

    var active by mutableStateOf<Tab?>(null)
        private set
    var fullscreen by mutableStateOf(false)
        private set
    var videoFullscreen: MediaSession.ElementMetadata? = null
        private set
    var prompt by mutableStateOf<PendingPrompt?>(null)
    var permissionAsk by mutableStateOf<PermissionAsk?>(null)
    var installAsk by mutableStateOf<InstallAsk?>(null)
    var contextAsk by mutableStateOf<ContextAsk?>(null)
    var undo by mutableStateOf<Undo?>(null)
    // goes up each time closing the last tab leaves a fresh one, so the switcher can step aside for the new tab page
    var lastTabClosed by mutableStateOf(0)
    var message by mutableStateOf<String?>(null)
    var scrollingDown by mutableStateOf(false)
    var siteTrusted by mutableStateOf(false)
    var popupSession by mutableStateOf<GeckoSession?>(null)
    // overlay and editing state for the screen, here so it outlives recomposition and tools can reach it
    val ui = Ui()
    val extensions = mutableStateListOf<WebExtension>()
    val extensionActions = HashMap<String, WebExtension.Action>()
    // in the store because a tab keeps playing while android recreates the activity
    private val playing get() = store.playing
    // made on first use, most people never start read aloud
    var speech by mutableStateOf<ReadAloud?>(null)
        private set

    init {
        // remove leftovers from an interrupted process, keeping sessions that survived activity recreation
        val inUse = store.tabs.mapNotNull { it.uploadDir }.toSet()
        io.execute { uploadRoot.listFiles()?.forEach { if (it !in inUse) it.deleteRecursively() } }
        // a service worker's clients.openWindow, usually from a tapped notification
        runtime.setServiceWorkerDelegate { url ->
            val t = Tab(store.newId(), false, url)
            t.desktop = hostOf(url) in store.desktopSites
            val s = makeSession(t)
            t.session = s
            store.tabs += t
            main.post { ui.overlay = Overlay.NONE; select(t) }
            GeckoResult.fromValue(s)
        }
    }

    // live tabs outlast the activity, which android recreates on a font size or language change and after a swipe
    // from recents. without this their prompts, permissions and fullscreen still went to the destroyed one
    fun rewire() = store.tabs.forEach { t -> t.session?.let { wire(t, it) } }

    // ---- questions from pages -------------------------------------------------

    // the page the user is looking at. any other one gets a no straight away, its dialog would sit over a page that
    // didn't ask. so does every page once the activity is gone, nobody could answer
    private fun onScreen(session: GeckoSession) = !activity.isDestroyed && active?.session === session

    // the file prompt Uploads is answering, kept because a picker never reports back to a recreated activity
    private var filePrompt: PendingPrompt? = null

    private fun dismissPrompt(p: PendingPrompt) {
        if (prompt === p) prompt = null
        p.dismiss()
    }

    // turns down whatever this session is waiting on, when its page leaves the screen or its session goes
    private fun dismissFrom(session: GeckoSession) {
        prompt?.takeIf { it.session === session }?.let(::dismissPrompt)
        permissionAsk?.takeIf { it.session === session }?.onAnswer(false, false)
        contextAsk?.takeIf { it.tab.session === session }?.let { contextAsk = null }
        uploads.dismiss { it.session === session }
        filePrompt?.takeIf { it.session === session }?.let {
            filePrompt = null
            it.dismiss()
        }
    }

    // back turns down the open question before it moves the page. true if there was one
    fun dismissDialog(): Boolean {
        when {
            contextAsk != null -> contextAsk = null
            installAsk != null -> installAsk?.onAnswer(false)
            permissionAsk != null -> permissionAsk?.onAnswer(false, false)
            prompt != null -> prompt?.let(::dismissPrompt)
            popupSession != null -> closePopup()
            else -> return false
        }
        return true
    }

    // for the activity's onDestroy. the pages live on, and one left waiting for an answer stays frozen
    fun dismissPendingRequests() {
        active?.session?.let(::dismissFrom)
        uploads.dismiss { true }
        while (dismissDialog()) Unit
        leaveFullscreen()
    }

    private fun closePopup() {
        popupSession?.close()
        popupSession = null
    }

    // ---- fullscreen -------------------------------------------------------------

    private fun clearFullscreen() {
        if (!fullscreen && videoFullscreen == null) return
        fullscreen = false
        videoFullscreen = null
        if (activity.isDestroyed) return
        activity.setFullscreen(false)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity.refreshPip()
    }

    // the page has to be told too, or it still thinks it's fullscreen when it's next opened
    private fun leaveFullscreen() {
        if (fullscreen || videoFullscreen != null) active?.session?.exitFullScreen()
        clearFullscreen()
    }

    fun readAloud(tab: Tab) {
        if (tab.isBlank) return
        if (settings.blockLevel == BlockLevel.OFF) { message = "Read aloud needs ad blocking on"; return }
        (speech ?: ReadAloud(this).also { speech = it }).start(tab)
    }

    // ---- tabs -------------------------------------------------------------

    // an app's custom tab belongs to that app, so it stays out of the switcher and the tab count
    fun tabsIn(private: Boolean) = store.tabs.filter { it.private == private && !it.custom }

    // "open in franken" from a custom tab: it becomes an ordinary tab and back no longer returns to the app
    fun adopt(tab: Tab) {
        tab.custom = false
        tab.fromApp = false
        store.save()
    }

    fun closeAppTab(tab: Tab) {
        close(tab)
        // a popup goes back to its opener. only the original tab returns to the calling app
        if (tab.fromApp) activity.moveTaskToBack(true)
    }

    private fun webIntent(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)

    // activities outside franken and other browsers that a page may open this address with
    private fun appHandlers(url: String): List<ActivityInfo> {
        if (!isHttp(url) || Uri.parse(url).host.isNullOrBlank()) return emptyList()
        // startActivity only considers default handlers, so one it would refuse isn't offered
        fun handlers(u: String) = activity.packageManager
            .queryIntentActivities(webIntent(u), PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }
        // anything that opens every web address is a browser, and a few only say so for one of the two schemes
        val browsers = listOf("https://example.invalid/", "http://example.invalid/").flatMap(::handlers).map { it.packageName } + activity.packageName
        return handlers(url).filter { it.exported && it.isEnabled && it.packageName !in browsers }
    }

    // package and name of the installed app for this address, for "open in <app>"
    fun appFor(url: String): Pair<String, String>? {
        val app = appHandlers(url).firstOrNull() ?: return null
        return app.packageName to app.loadLabel(activity.packageManager).toString()
    }

    // the page can move on after appFor, so the address it has now is checked against the app again
    fun openInApp(tab: Tab, pkg: String) {
        if (active !== tab) return
        val url = tab.url
        if (appHandlers(url).none { it.packageName == pkg }) {
            message = "That app can't open this page"
            return
        }
        val ok = runCatching { activity.startActivity(webIntent(url).setPackage(pkg)) }.isSuccess
        if (!ok) message = "Couldn't open the app"
        else if (tab.custom) close(tab, remember = false)
    }

    fun newTab(url: String? = null, private: Boolean = active?.private ?: false, select: Boolean = true, desktop: Boolean = false): Tab {
        // no duplicate blank tabs: reuse an empty one in the same context
        if (url == null) {
            store.tabs.firstOrNull { it.private == private && it.isBlank && it.session == null }?.let {
                if (select) select(it)
                return it
            }
        }
        val tab = Tab(store.newId(), private)
        tab.desktop = desktop
        store.tabs += tab
        if (url != null) load(tab, url)
        if (select) select(tab)
        store.save()
        return tab
    }

    // a child needs its container before load creates the session and sends the first request
    fun openFrom(from: Tab, url: String, foreground: Boolean = true) {
        val t = Tab(store.newId(), from.private)
        t.group = from.group
        val at = store.tabs.indexOf(from)
        store.tabs.add(if (at < 0) store.tabs.size else at + 1, t)
        load(t, url)
        if (foreground) select(t)
        store.save()
    }

    fun select(tab: Tab) {
        val prev = active
        if (prev === tab) return
        prev?.session?.let(::dismissFrom)
        uploads.dismiss { it !== tab }
        leaveFullscreen()
        // an extension's popup is about the tab it was opened over
        closePopup()
        Perf.mark("tab_select", "${tab.id} ${if (tab.session != null) "live" else "cold"}")
        ui.closeFind(prev)
        prev?.session?.let { s ->
            if (prev.id !in playing) s.setActive(false)
            runtime.webExtensionController.setTabActive(s, false)
        }
        active = tab
        tab.lastUsed = System.currentTimeMillis()
        applyTextScale()
        if (!tab.isBlank) {
            val s = ensureSession(tab)
            if (refused(tab)) resume(tab, s)
            s.setActive(true)
        }
        tab.session?.let { runtime.webExtensionController.setTabActive(it, true) }
        activity.onActiveTabChanged()
        activity.refreshPip()
        refreshBlocked()
        trimSessions(KEEP_SESSIONS)
    }

    // every live session holds a content process's worth of memory. keep the active tab, anything playing and the
    // most recent few, close the rest. their state restores lazily when they're opened again
    fun trimSessions(keep: Int) {
        store.tabs.filter { it.session != null && it !== active && it.id !in playing }
            .sortedByDescending { it.lastUsed }
            .drop(keep)
            .forEach { t ->
                runtime.webExtensionController.setTabActive(t.session!!, false)
                releaseSession(t)
            }
    }

    private fun releaseSession(tab: Tab, killed: Boolean = false) {
        uploads.release(tab)
        tab.session?.let {
            dismissFrom(it)
            navs.remove(it)
        }
        tab.webAppManifest = null
        // the old session's own stop arrives too late to count, its callbacks are ignored once it's replaced
        playing.remove(tab.id)
        MediaService.stop(activity.applicationContext, tab.id)
        // gecko sends no fullscreen exit for a session that closed or crashed
        if (tab === active) clearFullscreen()
        if (!killed) tab.session?.close()
        tab.session = null
        tab.uploadDir?.let { dir -> io.execute { dir.deleteRecursively() } }
        tab.uploadDir = null
    }

    fun close(tab: Tab, remember: Boolean = !tab.custom) {
        val index = store.tabs.indexOf(tab)
        if (index < 0) return
        val wasActive = active === tab
        if (remember && !tab.private && !tab.isBlank) {
            store.closed.add(0, ClosedTab(tab.url, tab.title, tab.stateJson, tab.group))
            if (store.closed.size > 50) store.closed.removeAt(store.closed.lastIndex)
        }
        store.tabs.removeAt(index)
        if (tab.private && store.tabs.none { it.private }) clearPrivatePrompts()
        releaseSession(tab)
        speech?.let { if (it.tab === tab) it.stop() }
        if (wasActive) {
            // a custom tab can own a popup even though the switcher hides it
            val next = store.tabs.firstOrNull { it.id == tab.openerId && it.private == tab.private }
                ?: tabsIn(tab.private).minByOrNull { kotlin.math.abs(store.tabs.indexOf(it) - index) }
                ?: tabsIn(false).maxByOrNull { it.lastUsed }
            active = null
            select(next ?: newTab(private = false, select = false).also { lastTabClosed++ })
        }
        undo = if (remember) Undo(tab, index, wasActive) else null
        store.save()
    }

    // the tabs setting "close tabs automatically". runs whenever the app comes forward, so a phone left alone for a
    // week tidies up on the next open. closed tabs land in recently closed like any other
    fun autoClose() {
        val span = settings.autoClose
        if (span == AutoClose.NEVER) return
        val cutoff = System.currentTimeMillis() - span.days * 86_400_000L
        val old = store.tabs.filter { !it.private && !it.pinned && it !== active && it.id !in playing && it.lastUsed < cutoff }
        if (old.isEmpty()) return
        old.forEach { close(it) }
        undo = null
        message = "Closed ${old.size} tab${if (old.size == 1) "" else "s"} not opened in ${span.span}"
    }

    fun undoClose() {
        val u = undo ?: return
        undo = null
        val state = u.tab.stateJson
        if (!u.tab.private) store.closed.removeAll { it.url == u.tab.url && it.state == state && it.group == u.tab.group }
        // the blank tab that stood in after closing the last one goes again, so undo puts things back as they were
        val stray = store.tabs.singleOrNull()?.takeIf { it.isBlank }
        store.tabs.add(u.index.coerceAtMost(store.tabs.size), u.tab)
        if (u.wasActive) select(u.tab)
        if (stray != null && u.wasActive) close(stray, remember = false)
        store.save()
    }

    fun closeMany(tabs: List<Tab>) {
        val list = tabs.toList()
        val current = active
        // close the active tab last, so its neighbours aren't loaded only to be closed straight after
        list.filter { it !== current }.forEach { close(it) }
        if (current != null && current in list) close(current)
        undo = null
        message = "Closed ${list.size} tabs"
    }

    fun restoreClosed(c: ClosedTab) {
        store.closed.remove(c)
        val tab = Tab(store.newId(), false, c.url, c.title).apply { savedState = c.state; group = c.group }
        store.tabs += tab
        select(tab)
        store.save()
    }

    fun moveToSaved(tab: Tab) {
        if (!tab.isBlank && store.saved.none { it.url == tab.url }) store.saved.add(0, Link(tab.url, tab.title))
        close(tab, remember = false)
        message = "Moved to saved"
    }

    fun toggleSaved(tab: Tab) {
        if (store.saved.any { it.url == tab.url }) return store.removeSaved(tab.url)
        store.saved.add(0, Link(tab.url, tab.title.ifBlank { tab.host }))
        store.save()
    }

    private var savingOffline = false

    // the copy is made in the page by the blocker extension, like reader mode
    fun saveOffline(tab: Tab) {
        if (settings.blockLevel == BlockLevel.OFF) { message = "Offline copies need ad blocking on"; return }
        if (savingOffline) { message = "Still saving the last one"; return }
        savingOffline = true
        val url = tab.url
        val title = tab.title
        message = "Saving for offline"
        fun failed(why: Any?) {
            Log.w("Franken", "offline copy: $why")
            savingOffline = false
            message = "Couldn’t save this page for offline"
        }
        blocker.offlineCopy { html, from, error ->
            // the tab can move on while its images are still coming in
            if (html == null || from.substringBefore('#') != url.substringBefore('#')) return@offlineCopy failed(error ?: "the page changed")
            io.execute {
                val r = runCatching { store.offline.write(url, html) }
                main.post {
                    val bytes = r.getOrElse { return@post failed(it) }
                    store.offline.added(url, bytes)
                    if (store.saved.none { it.url == url }) store.saved.add(0, Link(url, title.ifBlank { hostOf(url) }))
                    store.save()
                    savingOffline = false
                    Perf.mark("offline_done", bytes)
                    message = "Saved for offline, ${size(bytes)}"
                }
            }
        }
    }

    fun switchTab(delta: Int) {
        val cur = active ?: return
        val list = tabsIn(cur.private)
        val i = list.indexOf(cur)
        list.getOrNull(i + delta)?.let { select(it) }
    }

    // ---- loading ------------------------------------------------------------

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".test")

    fun resolve(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return ""
        val scheme = t.substringBefore(':', "").lowercase()
        if (scheme in setOf("http", "https", "about", "file", "data", "view-source")) {
            return scheme + t.substring(scheme.length)
        }
        if (t.contains(' ')) return store.keywordSearch(t)?.url ?: store.searchUrl(t)
        val host = t.substringBefore('/').substringBefore(':').lowercase()
        val ip = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)
        // a single name with a port, like nas:5000, is a machine on the network rather than a search
        val named = Regex("^[^/\\s]+\\.[a-zA-Z]{2,}(:\\d+)?([/?#].*)?$").matches(t) ||
            Regex("^[a-zA-Z0-9-]+:\\d+([/?#].*)?$").matches(t) || host == "localhost"
        if (ip || named) {
            // home servers mostly speak plain http, so typed local addresses go there like in other browsers.
            // anything else goes as http when https-only is on, so gecko upgrades it itself and, if the site has
            // no https, shows the page that can continue on http. with it off, https is the safer first try
            val local = ip || host == "localhost" || !host.contains('.') ||
                LOCAL_SUFFIXES.any { host.endsWith(it) }
            return if (local || settings.httpsOnly) "http://$t" else "https://$t"
        }
        store.keywordSearch(t)?.let { return it.url }
        return store.searchUrl(t)
    }

    private val executor by lazy { GeckoWebExecutor(runtime) }

    // warms dns, tcp and tls for where the user is about to go. private tabs skip it, a preconnect is a network
    // request made before they've committed to anything
    fun preconnect(input: String) {
        if (active?.private == true) return
        val url = resolve(input)
        if (url.startsWith("https://") || url.startsWith("http://")) executor.speculativeConnect(url)
    }

    fun load(tab: Tab, input: String) {
        val url = resolve(input)
        if (url.isEmpty()) return
        // a blank tab opened as desktop on purpose (the extension stores) keeps it, any other load follows the site
        val host = hostOf(url)
        if (tab.private && host != tab.host) tab.privateDark = false
        val want = host in store.desktopSites
        if (want || (!tab.isBlank && host != tab.host)) setDesktop(tab, want)
        // the page on screen stays until this commits, keep its history in case it never does
        tab.session?.let { navOf(it).keep(tab) }
        tab.url = url
        tab.savedState = null
        tab.liveState = null
        val s = ensureSession(tab, restore = false)
        navigate(tab, s, url) { s.loadUri(url) }
        if (active === tab) s.setActive(true)
        store.save()
    }

    fun ensureSession(tab: Tab, restore: Boolean = true): GeckoSession {
        tab.session?.let { return it }
        // a tab's desktop flag isn't saved, a restored one picks it up from the site
        if (tab.host in store.desktopSites) tab.desktop = true
        val s = makeSession(tab)
        s.open(runtime)
        tab.session = s
        // extensions (the blocker's picker, dark mode, reader) find the page through tabs.query({active: true})
        if (tab === active) runtime.webExtensionController.setTabActive(s, true) else s.setActive(false)
        if (restore) resume(tab, s)
        return s
    }

    // brings back a tab's page in a session that hasn't shown anything yet
    private fun resume(tab: Tab, s: GeckoSession) {
        val url = tab.url
        // gecko snapshots session state a moment after a page loads, so a tab saved in that window has the
        // new url but the old history. the url wins then, losing that one back step beats reopening the old page
        // the index and entries are only read when asked for, and throw if the saved text is damaged
        val state = tab.liveState ?: tab.savedState?.let { saved ->
            runCatching {
                GeckoSession.SessionState.fromString(saved)?.takeIf { st ->
                    val current = st.getOrNull(st.currentIndex)?.uri
                    current != null && (current == url || tab.isBlank)
                }
            }.getOrNull()
        }
        if (state != null) {
            // gecko never asks onLoadRequest about history
            hold(tab, s, byApp = true) { ok ->
                if (!ok) return@hold
                s.restoreState(state)
                navOf(s).restoring = true
            }
        } else if (!tab.isBlank) navigate(tab, s, url) { s.loadUri(url) }
    }

    // ---- waiting for the blocker ----------------------------------------------

    // the tab's page is waiting for the blocker's lists, for a note on screen
    fun waiting(tab: Tab) = tab.session?.let { navOf(it).held }?.refused == false

    // nothing to show yet, not even gecko's error page
    fun bare(tab: Tab) = tab.session?.let { navOf(it).bare } == true

    // the blocker didn't start and the tab has nothing to show. reload, or opening the tab again, tries once more
    fun refused(tab: Tab) = tab.session?.let { navOf(it).held }?.refused == true

    // answers true once the blocker filters, straight away when it already does. false if it failed, or if the tab went
    // somewhere else or lost this session while it waited
    private fun hold(tab: Tab, session: GeckoSession, byApp: Boolean, done: (Boolean) -> Unit) {
        val nav = navOf(session)
        val h = Held(byApp)
        fun current() = tab.session === session && nav.held === h
        val open = blocker.gate {
            h.refused = true
            if (current()) refuse(tab, session)
        }
        if (!blocker.holding && !h.refused) {
            nav.held = null
            return done(true)
        }
        nav.held = h
        if (nav.shown == null) nav.bare = true
        open.accept { v ->
            val ok = v == AllowOrDeny.ALLOW && current()
            if (ok) nav.held = null
            done(ok)
        }
    }

    // for franken's own loads. these wait here and not in onLoadRequest, where a yes takes another turn of the main
    // thread to reach gecko and a newer load could get there first
    private fun navigate(tab: Tab, s: GeckoSession, url: String, go: () -> Unit) {
        if (isHttp(url)) return hold(tab, s, byApp = true) { if (it) go() }
        navOf(s).run { held = null; bare = false }
        go()
    }

    private fun refuse(tab: Tab, session: GeckoSession) {
        val nav = navOf(session)
        tab.loading = false
        if (nav.shown != null) {
            nav.held = null
            stay(tab, session)
        }
        if (active !== tab) return
        refresher.isRefreshing = false
        // an empty page has its own try again screen
        if (nav.shown == null) return
        // the activity can have been recreated since, so not this browser's own message
        (activity.application as FrankenApp).pushMessage("Ad blocking didn't start, so the page wasn't opened. Try again.")
    }

    // a load that never left the phone leaves the page on screen, so the address and history are that page's again
    private fun stay(tab: Tab, session: GeckoSession) {
        val host = hostOf(navOf(session).shown ?: return)
        if (host != tab.host) setDesktop(tab, host in store.desktopSites)
        settleDownloadNavigation(tab, session)
    }

    // the screen has to use these and not the session's own. gecko goes through history without asking onLoadRequest, and
    // a load still waiting would open on top of the page they went to
    fun goBack(tab: Tab) = travel(tab) { it.goBack() }
    fun goForward(tab: Tab) = travel(tab) { it.goForward() }
    fun goTo(tab: Tab, index: Int) = travel(tab) { it.gotoHistoryIndex(index) }

    private fun travel(tab: Tab, go: (GeckoSession) -> Unit) {
        val s = tab.session ?: return
        val nav = navOf(s)
        // the history is still waiting too
        if (nav.empty) return
        if (nav.held != null) stay(tab, s)
        hold(tab, s, byApp = true) { if (it) go(s) }
    }

    private fun makeSession(tab: Tab): GeckoSession {
        val s = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(tab.private)
                // each group is its own container, with its own cookies, logins and storage. private tabs already are one
                .contextId(contextFor(tab))
                .useTrackingProtection(true)
                .suspendMediaWhenInactive(false)
                .userAgentMode(if (tab.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (tab.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build(),
        )
        wire(tab, s)
        return s
    }

    // a tab whose group has gone missing gets a container of its own rather than the normal cookies. not "group:<name>",
    // which can belong to a group that was renamed since
    private fun contextFor(tab: Tab): String? {
        val name = tab.group
        if (tab.private || name == null) return null
        return store.groups.find { it.name == name }?.contextId ?: "missing:$name"
    }

    // a session can't change container, so moving a tab swaps it for a new one that loads the address again with the
    // group's cookies. the back list stays behind, gecko keeps typed form text and post data in it
    fun setGroup(tab: Tab, group: String?) {
        if (tab.group == group) return
        val before = contextFor(tab)
        tab.group = group
        store.save()
        if (contextFor(tab) == before) return
        val s = tab.session
        if (s != null) {
            runtime.webExtensionController.setTabActive(s, false)
            releaseSession(tab)
        }
        tab.liveState = null
        tab.savedState = null
        tab.history = emptyList()
        tab.historyIndex = 0
        tab.canBack = false
        tab.canForward = false
        if (s != null && tab === active) ensureSession(tab).setActive(true)
    }

    // open tabs plus the one undo would bring back
    private fun tabsInGroup(name: String) = (store.tabs + listOfNotNull(undo?.tab)).filter { it.group == name }

    // the container stays the same, so open pages and their logins carry on. false if the name is blank or taken
    fun editGroup(group: Group, name: String, color: Long): Boolean {
        val new = name.trim()
        val at = store.groups.indexOfFirst { it.contextId == group.contextId }
        if (at < 0 || new.isEmpty()) return false
        val old = store.groups[at].name
        // tabs can carry the name of a group that's gone missing, and taking it would move them into this one
        val taken = tabsInGroup(new).isNotEmpty() ||
            store.groups.any { it.contextId != group.contextId && it.name.equals(new, ignoreCase = true) }
        if (new != old && taken) return false
        Snapshot.withMutableSnapshot {
            store.groups[at] = store.groups[at].copy(name = new, color = color)
            if (new != old) {
                tabsInGroup(old).forEach { it.group = new }
                store.closed.indices.filter { store.closed[it].group == old }.forEach { store.closed[it] = store.closed[it].copy(group = new) }
            }
        }
        store.save()
        return true
    }

    // its tabs stay open as ordinary tabs, signed out. the group's cookies and site data go for good, so ask first
    fun deleteGroup(group: Group) {
        val gone = store.groups.find { it.contextId == group.contextId } ?: return
        // moving a tab out closes its session, and an open one could write data back after the clear
        tabsInGroup(gone.name).forEach { setGroup(it, null) }
        store.closed.indices.filter { store.closed[it].group == gone.name }
            .forEach { store.closed[it] = store.closed[it].copy(group = null, state = null) }
        store.groups.remove(gone)
        runtime.storageController.clearDataForSessionContext(gone.contextId)
        store.save()
    }

    // ---- page actions -------------------------------------------------------

    // remembered for the site, except from private tabs, which would write the host to disk
    fun toggleDesktop(tab: Tab) {
        val on = !tab.desktop
        setDesktop(tab, on)
        if (!tab.private && tab.host.isNotBlank()) {
            if (on) { if (tab.host !in store.desktopSites) store.desktopSites += tab.host } else store.desktopSites.remove(tab.host)
            store.save()
        }
        if (tab.session != null) reload(tab)
    }

    // takes effect from the session's next load
    private fun setDesktop(tab: Tab, on: Boolean) {
        if (tab.desktop == on) return
        tab.desktop = on
        tab.session?.settings?.apply {
            userAgentMode = if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            viewportMode = if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
    }

    fun textScaleFor(tab: Tab?): Int =
        tab?.textScale ?: tab?.host?.let { store.siteText[it] } ?: settings.textScale

    // gecko only has one text size for the whole runtime, so it follows whichever tab is on screen
    private var appliedScale = -1
    fun applyTextScale() {
        val v = textScaleFor(active)
        if (v == appliedScale) return
        appliedScale = v
        runtime.settings.setFontSizeFactor(v / 100f)
    }

    // the menu's text size is for the site on screen. the default lives in settings, accessibility
    fun setSiteTextScale(tab: Tab, percent: Int) {
        val v = percent.coerceIn(50, 300)
        when {
            tab.host.isBlank() -> return setTextScale(v)
            tab.private -> tab.textScale = v
            v == settings.textScale -> store.siteText.remove(tab.host)
            else -> store.siteText[tab.host] = v
        }
        applyTextScale()
        store.save()
    }

    // open tabs on the site drop back to the defaults too, from their next load
    fun forgetSite(host: String) {
        store.forgetSite(host)
        (activity.application as FrankenApp).push.forgetSite(host)
        store.tabs.filter { it.host == host }.forEach { setDesktop(it, false); it.textScale = null }
        blocker.setSiteEnabled("https://$host/", true)
        applyTextScale()
    }

    // reader mode runs through the blocker extension, so it needs the blocker on
    fun reader(tab: Tab) {
        if (tab.isBlank) return
        if (settings.blockLevel == BlockLevel.OFF) { message = "Reader needs ad blocking on"; return }
        val on = !tab.reader
        blocker.setReader(on) { ok, error ->
            if (error != null) Log.w("Franken", "reader: $error")
            if (on && !ok) message = "Couldn't find an article on this page"
            tab.reader = on && ok
        }
    }

    fun translate(tab: Tab, to: String = Locale.getDefault().language) {
        tab.offerTranslate = false
        val t = tab.session?.sessionTranslation ?: run { message = "Translation isn't available on this page"; return }
        if (tab.translated) {
            t.restoreOriginalPage()
            return
        }
        val from = tab.docLang ?: run { message = "Couldn't detect the page language yet"; return }
        if (sameLanguage(from, to)) { message = "This page is already in ${languageName(to)}"; return }
        // the size the chip checked is only for the phone's language
        val known = sameLanguage(to, Locale.getDefault().language) && tab.translateSize == 0L
        message = if (known) "Translating" else "Translating, the first time downloads a language model"
        t.translate(from, to, TranslationsController.SessionTranslation.TranslationOptions.Builder().downloadModel(true).build())
            .accept({}, { message = "Translation failed: ${it?.message}" })
    }

    // what gecko can translate into, asked once when the language list first opens
    var translateTargets by mutableStateOf<List<String>?>(null)

    fun loadTranslateTargets() {
        if (translateTargets != null) return
        TranslationsController.RuntimeTranslation.listSupportedLanguages().accept(
            { support -> main.post { translateTargets = support?.toLanguages.orEmpty().map { it.code } } },
            { main.post { translateTargets = emptyList() } },
        )
    }

    // a page can still show its original. the saved rule can be reset in settings
    fun alwaysTranslate(tab: Tab) {
        val lang = tab.docLang ?: return
        TranslationsController.RuntimeTranslation.setLanguageSettings(lang, TranslationsController.RuntimeTranslation.ALWAYS)
            .accept({}, { message = "Couldn't save this language choice" })
        translate(tab)
    }

    // en-US and en-GB are the same language to the translator, which only takes the base code
    private fun sameLanguage(a: String, b: String) = baseLanguage(a) == baseLanguage(b)
    private fun baseLanguage(tag: String) = Locale.forLanguageTag(tag.replace('_', '-')).language.ifEmpty { tag.lowercase() }

    // sites gecko offered to translate this run. memory only
    private val translateHosts = HashSet<String>()

    fun dismissTranslate(tab: Tab) {
        tab.offerTranslate = false
        translateHosts -= tab.host
    }

    // kept by gecko as a site permission, so not offered in private tabs, which would write the site to disk
    fun neverTranslateSite(tab: Tab) {
        dismissTranslate(tab)
        tab.session?.sessionTranslation?.setNeverTranslateSiteSetting(true)
            ?.accept({}, { message = "Couldn't save this site choice" })
    }

    // the offer and the detected language arrive in either order
    private fun checkTranslateSize(tab: Tab) {
        val from = tab.docLang ?: return
        TranslationsController.RuntimeTranslation.checkPairDownloadSize(from, Locale.getDefault().language)
            .accept({ size -> main.post { if (tab.docLang == from) tab.translateSize = size } }, { })
    }

    fun languageName(tag: String?): String =
        tag?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it } } ?: "this language"

    fun darkFor(tab: Tab) = if (tab.private) tab.privateDark else tab.host in store.darkSites

    fun toggleDark(tab: Tab) {
        val host = tab.host
        if (host.isBlank()) return
        val on = !darkFor(tab)
        if (tab.private) {
            tab.privateDark = on
        } else {
            if (on) store.darkSites += host else store.darkSites.remove(host)
            store.save()
        }
        blocker.setDark(on)
    }

    fun setTextScale(percent: Int) {
        settings.textScale = percent.coerceIn(50, 300)
        applyTextScale()
        store.save()
    }

    fun share(tab: Tab) = shareText(tab.url, tab.title)

    fun shareText(text: String, subject: String = "") {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, if (settings.cleanLinks) cleanUrl(text) else text).putExtra(Intent.EXTRA_SUBJECT, subject)
        activity.startActivity(Intent.createChooser(i, null))
    }

    fun refreshBlocked() {
        val tab = active ?: return
        if (tab.isBlank) return
        blocker.stats(tab.url) { blocked, trusted ->
            tab.blocked = blocked
            if (active === tab) siteTrusted = trusted
        }
    }

    fun setSiteBlocking(tab: Tab, enabled: Boolean) {
        blocker.setSiteEnabled(tab.url, enabled) {
            siteTrusted = !it
            if (tab.session != null) reload(tab)
        }
    }

    fun clearSiteData(host: String) {
        runtime.storageController.clearDataFromBaseDomain(host, StorageController.ClearFlags.ALL)
        message = "Cleared cookies and data for $host"
    }

    private fun clearPrivatePrompts() {
        uploads.dismiss { it.private }
        transfers.prompts.filter { it.item.private }.forEach(transfers::decline)
        if (fileSession?.private == true) {
            val input = fileSession?.temporary
            fileSession = null
            if (input != null) io.execute { input.deleteRecursively() }
        }
    }

    fun clearSessions() {
        uploads.forget()
        clearPrivatePrompts()
        speech?.stop()
        undo = null
        store.tabs.toList().forEach { releaseSession(it) }
        store.tabs.clear()
        active = null
    }

    fun burn() {
        clearSessions()
        store.wipeHistory()
        runtime.storageController.clearData(StorageController.ClearFlags.ALL)
        select(newTab(private = false, select = false))
        message = "Burned: tabs, history, cookies and site data are gone"
    }

    fun savePdf(tab: Tab) {
        val s = tab.session ?: return
        message = "Saving PDF"
        s.saveAsPdf().accept({ stream ->
            if (stream == null) return@accept
            val title = tab.title.ifBlank { tab.host }.replace(Regex("(?i)\\.pdf$"), "")
            val name = fileName(title.take(60).ifBlank { "page" } + ".pdf")
            saveStream(name, "application/pdf", stream, tab.private)
        }, { message = "Couldn't save PDF: ${it?.message}" })
    }

    fun editPdf(tab: Tab) {
        val session = tab.session ?: return
        // use the open document, including forms and PDFs behind a one-time request
        session.pdfFileSaver.save().accept({ response ->
            if (response == null) message = "Couldn’t open this PDF"
            else if (active !== tab || tab.session !== session) response.body?.close()
            else download(tab, response, edit = true)
        }, { message = "Couldn’t open this PDF" })
    }

    fun captureThumb() {
        val tab = active ?: return
        if (tab.isBlank || view.session == null) return
        view.capturePixels().accept({ bmp ->
            if (bmp == null) return@accept
            // a full screen bitmap takes tens of ms to filter down, so not on the frame that opens the switcher
            io.execute {
                val w = 360
                val h = (bmp.height * w / bmp.width.toFloat()).roundToInt().coerceAtLeast(1)
                val thumb = Bitmap.createScaledBitmap(bmp, w, h, true).asImageBitmap()
                bmp.recycle()
                main.post { tab.thumb = thumb }
            }
        }, {})
    }

    private var foreground = false

    fun onBackground() {
        foreground = false
        store.tabs.forEach { t -> if (t.id !in playing) t.session?.setActive(false) }
        store.flush()
    }

    fun reload(tab: Tab) {
        val s = tab.session
        when {
            s == null -> if (!tab.isBlank) ensureSession(tab).setActive(active === tab)
            // it opens by itself, and the page behind it isn't what was asked for
            waiting(tab) -> if (active === tab) refresher.isRefreshing = false
            refused(tab) -> resume(tab, s)
            else -> navigate(tab, s, tab.url) { s.reload() }
        }
    }

    fun onForeground() {
        foreground = true
        active?.takeIf { !it.isBlank }?.let { t ->
            val s = ensureSession(t)
            if (!covered) s.setActive(true)
        }
        autoClose()
    }

    // a full screen overlay hides the page, so it pauses like a background tab until the overlay closes.
    // anything playing keeps going
    var covered = false
        set(v) {
            if (field == v) return
            field = v
            active?.let { t -> if (t.id !in playing) t.session?.setActive(!v) }
        }

    // ---- downloads ----------------------------------------------------------

    val transfers get() = (activity.application as FrankenApp).transfers
    private var openFiles by mutableStateOf<FileSession?>(null)
    // a lone app goes straight to android's installer, which shows the real app and asks before installing. a page of
    // franken's own in between only repeated that. a temporary copy is left to its caller, since closing deletes it
    var fileSession: FileSession?
        get() = openFiles
        set(value) {
            val apk = value?.takeIf { it.temporary == null }?.files?.singleOrNull()?.takeIf { it.isApk }
            if (apk != null) installApk(apk) else openFiles = value
        }

    private fun saveStream(name: String, mime: String, stream: java.io.InputStream, private: Boolean) {
        transfers.offer(Transfer(fileName(name), mime, "", false, private, transfers.folder).apply { incoming = stream })
    }

    private fun navOf(session: GeckoSession) = navs.getOrPut(session) { SessionNav() }

    // a download leaves the page where it was. if tab.url still named the file, a trimmed, killed or restarted
    // session would load it again and offer a finished download a second time. this only runs for the tab's own
    // session, and a link on the shown page that downloads finds tab.url already matching
    private fun settleDownloadNavigation(tab: Tab, session: GeckoSession) {
        val nav = navOf(session)
        val shown = nav.shown
        when {
            // a load that never committed: back to the page on screen, with the history load() set aside.
            // gecko never puts a download in session history, so that state can't name the file either
            shown != null -> {
                if (tab.liveState == null && tab.savedState == null) {
                    tab.liveState = nav.live
                    tab.savedState = nav.saved
                }
                tab.url = shown
            }
            // restored history whose page hasn't committed yet. the tab's url and history are still the real ones
            nav.restoring -> return
            // nothing ever showed here: a new tab, popup or app link opened straight onto the file
            else -> {
                tab.url = ""
                tab.liveState = null
                tab.savedState = null
            }
        }
        nav.live = null
        nav.saved = null
        // debounced, and private tabs never reach disk
        if (!tab.private) store.save()
    }

    private fun download(tab: Tab, response: WebResponse, edit: Boolean = false) {
        val type = response.header("Content-Type")?.substringBefore(';')?.trim()
        // URLUtil swaps a suffix that disagrees with the type, so application/octet-stream turns Unknown.mp4 into
        // Unknown.bin. only a type mimeOf takes as meaningful may correct the name, otherwise the name from
        // Content-Disposition or the address keeps its suffix
        val known = type?.takeIf { mimeOf("", it) != mimeOf("") }
        val name = fileName(URLUtil.guessFileName(response.uri, response.header("Content-Disposition"), known))
        val mime = mimeOf(name, type)
        if (response.statusCode !in 200..299 && response.statusCode != 0 || response.statusCode == 206) {
            response.body?.close()
            message = "Couldn’t download the file (${response.statusCode})"
            return
        }
        // a vague type used to save a .xpi as .bin, so a kept suffix alone doesn't open the add-on installer
        if (!edit && (type == null || known != null) && (mime == "application/x-xpinstall" || name.endsWith(".xpi", true))) {
            response.body?.close()
            return installFromUrl(response.uri)
        }
        val body = response.body ?: return
        if (edit) return editStream(name, mime, body, tab.private)
        val item = Transfer(name, mime, downloadLink(response.uri), tab.group != null, tab.private, transfers.folder)
        item.attach(response)
        transfers.offer(item)
    }

    fun downloadUrl(url: String, tab: Tab, edit: Boolean = false) {
        if (url.startsWith("data:")) return saveDataUri(url, tab.private, edit)
        val link = downloadLink(url)
        if (link.isBlank() && !url.startsWith("blob:")) {
            message = "This link can’t be downloaded"
            return
        }
        if (!edit && link.isNotBlank() && transfers.waitingFor() != null) {
            val name = fileName(URLUtil.guessFileName(link, null, null))
            val item = Transfer(name, mimeOf(name), link, tab.group != null, tab.private, transfers.folder)
            item.restarting = true
            return transfers.offer(item)
        }
        val flags = when {
            tab.private -> GeckoWebExecutor.FETCH_FLAGS_PRIVATE
            tab.group != null -> GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS
            else -> GeckoWebExecutor.FETCH_FLAGS_NONE
        }
        executor.fetch(WebRequest.Builder(url).cacheMode(WebRequest.CACHE_MODE_NO_STORE).build(), flags)
            .accept({ r -> r?.let { download(tab, it, edit) } }, { message = "Couldn’t reach the file" })
    }

    private fun saveDataUri(url: String, private: Boolean, edit: Boolean) {
        val head = url.substringAfter("data:").substringBefore(',')
        val mime = head.substringBefore(';').ifBlank { "application/octet-stream" }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        val name = "image-${System.currentTimeMillis() / 1000}.$ext"
        io.execute {
            runCatching {
                require(url.length < 32 * 1024 * 1024)
                val payload = url.substringAfter(',')
                val bytes = if (head.endsWith(";base64", true)) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                    else Uri.decode(payload).toByteArray()
                main.post {
                    if (edit) editStream(name, mime, bytes.inputStream(), private)
                    else saveStream(name, mime, bytes.inputStream(), private)
                }
            }.onFailure { main.post { message = "Couldn’t read this image" } }
        }
    }

    private fun editStream(name: String, mime: String, input: java.io.InputStream, private: Boolean) {
        val dir = File(activity.cacheDir, "tool-input/${java.util.UUID.randomUUID()}")
        io.execute {
            runCatching {
                val file = File(dir, fileName(name))
                input.use { stream ->
                    check(dir.mkdirs())
                    file.outputStream().use { stream.copyBounded(it, 128L * 1024 * 1024) }
                }
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
                val source = Download(file.name, uri.toString(), mime, file.length())
                main.post {
                    if (activity.isDestroyed || fileSession != null || private && active?.private != true) dir.deleteRecursively()
                    // the copy stays for the installer to read, startup clears tool-input
                    else if (source.isApk) installApk(source)
                    else fileSession = FileSession(listOf(source), private, dir)
                }
            }.onFailure {
                dir.deleteRecursively()
                main.post { message = "Couldn’t open this file" }
            }
        }
    }

    // ---- runtime settings ----------------------------------------------------

    fun restore(backup: Backup) {
        val wasDark = active?.let(::darkFor) == true
        store.restore(backup)
        store.tabs.filter { !it.private }.forEach { setDesktop(it, it.host in store.desktopSites) }
        applyRuntimeSettings()
        blocker.setLevel(settings.blockLevel)
        active?.let { if (darkFor(it) != wasDark) blocker.setDark(!wasDark) }
        activity.setFullscreen(fullscreen)
        message = "Backup restored"
    }

    fun applyRuntimeSettings() {
        val r = runtime.settings
        appliedScale = -1
        applyTextScale()
        r.setForceUserScalableEnabled(settings.forceZoom)
        r.setPreferredColorScheme(
            when (settings.theme) {
                ThemeMode.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
                ThemeMode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
                ThemeMode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            },
        )
        r.setAllowInsecureConnections(if (settings.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
        val dns = settings.dns
        if (dns.uri != null) {
            r.setTrustedRecursiveResolverUri(dns.uri)
            r.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
        } else {
            r.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
        }
    }

    // ---- extensions ----------------------------------------------------------

    fun refreshExtensions() {
        runtime.webExtensionController.list().accept { list ->
            extensions.clear()
            list.orEmpty().filter { !it.isBuiltIn }.forEach { e ->
                extensions += e
                wireExtension(e)
            }
        }
    }

    private fun wireExtension(e: WebExtension) {
        e.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                if (session == null) extensionActions[extension.id] = action
            }

            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession> {
                val s = GeckoSession()
                s.open(runtime)
                popupSession = s
                return GeckoResult.fromValue(s)
            }

            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = onOpenPopup(extension, action)
        })
        e.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession> {
                val tab = Tab(store.newId(), active?.private ?: false, details.url ?: "")
                tab.group = active?.group
                val s = makeSession(tab)
                tab.session = s
                store.tabs += tab
                main.post { select(tab) }
                return GeckoResult.fromValue(s)
            }

            override fun onOpenOptionsPage(source: WebExtension) {
                source.metaData.optionsPageUrl?.let { newTab(it) }
            }
        })
    }

    fun setExtensionEnabled(e: WebExtension, on: Boolean) {
        val ctl = runtime.webExtensionController
        val r = if (on) ctl.enable(e, WebExtensionController.EnableSource.USER) else ctl.disable(e, WebExtensionController.EnableSource.USER)
        r.accept { refreshExtensions() }
    }

    fun uninstall(e: WebExtension) {
        runtime.webExtensionController.uninstall(e).accept { refreshExtensions() }
    }

    fun installFromUrl(url: String) {
        runtime.webExtensionController.install(url).accept({ refreshExtensions(); message = "Installed ${it?.metaData?.name}" }, {
            message = "Install failed: ${it?.message}"
        })
    }

    /** a store page link, or a direct .xpi link */
    fun installAny(url: String) = storeItem(url)?.let { installFromStore(it) } ?: installFromUrl(url)

    fun installFromStore(item: StoreItem) {
        message = "Getting the extension from ${item.store.label}"
        val failed = { e: Throwable? -> main.post { message = "Couldn't get the extension: ${e?.message ?: "unknown error"}" }; Unit }
        executor.fetch(WebRequest(item.downloadUrl)).accept({ r ->
            val body = r?.body ?: return@accept failed(null)
            io.execute {
                runCatching {
                    val bytes = body.use { it.readBytes() }
                    when (item.store) {
                        ExtStore.FIREFOX -> {
                            val xpi = amoXpiUrl(bytes.toString(Charsets.UTF_8)) ?: error("Mozilla didn't return a download")
                            main.post { installFromUrl(xpi) }
                        }
                        ExtStore.CHROME, ExtStore.EDGE -> {
                            val store = item.store.name.lowercase()
                            val xpi = crxToXpi(bytes, "${item.id}@$store.franken")
                            val f = File(activity.cacheDir, "ext/$store-${item.id}.xpi")
                            f.parentFile?.mkdirs()
                            f.writeBytes(xpi)
                            main.post { installFromUrl(Uri.fromFile(f).toString()) }
                        }
                    }
                }.onFailure(failed)
            }
        }, failed)
    }

    // wires a new extension straight away, so a welcome tab it opens on install has somewhere to go
    val addonEvents = object : WebExtensionController.AddonManagerDelegate {
        override fun onInstalled(extension: WebExtension) {
            if (!extension.isBuiltIn) wireExtension(extension)
            refreshExtensions()
        }

        override fun onUninstalled(extension: WebExtension) = refreshExtensions()
    }

    private fun askExtension(
        extension: WebExtension,
        kind: InstallAsk.Kind,
        permissions: Array<String>,
        origins: Array<String>,
        data: List<String>,
        done: (Boolean) -> Unit,
    ) {
        val ask = InstallAsk(extension, kind, permissions.toList(), origins.toList(), data) { ok ->
            if (installAsk === this) installAsk = null
            done(ok)
        }
        // an install is something the user just started, so it takes over. an extension asking by itself can't swap the
        // question someone is about to tap, it's turned down and can ask again
        if (activity.isDestroyed || installAsk != null && kind != InstallAsk.Kind.INSTALL) return ask.onAnswer(false)
        installAsk?.onAnswer(false)
        installAsk = ask
    }

    val extensionPrompt = object : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            val r = GeckoResult<WebExtension.PermissionPromptResponse>()
            // technical data is optional here and the answer below always refuses it, so it isn't listed
            val data = dataCollectionPermissions.filter { it != "technicalAndInteraction" }
            askExtension(extension, InstallAsk.Kind.INSTALL, permissions, origins, data) { ok ->
                r.complete(WebExtension.PermissionPromptResponse(ok, false, false))
                if (ok) main.postDelayed({ refreshExtensions() }, 800)
            }
            return r
        }

        // gecko does nothing with a null result, so the extension or its update would wait forever without these two
        override fun onUpdatePrompt(
            extension: WebExtension,
            newPermissions: Array<String>,
            newOrigins: Array<String>,
            newDataCollectionPermissions: Array<String>,
        ) = allowOrDeny(extension, InstallAsk.Kind.UPDATE, newPermissions, newOrigins, newDataCollectionPermissions)

        override fun onOptionalPrompt(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ) = allowOrDeny(extension, InstallAsk.Kind.OPTIONAL, permissions, origins, dataCollectionPermissions)

        private fun allowOrDeny(
            extension: WebExtension,
            kind: InstallAsk.Kind,
            permissions: Array<String>,
            origins: Array<String>,
            data: Array<String>,
        ): GeckoResult<AllowOrDeny> {
            val r = GeckoResult<AllowOrDeny>()
            askExtension(extension, kind, permissions, origins, data.toList()) { ok ->
                r.complete(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            return r
        }
    }

    // ---- delegates ------------------------------------------------------------

    // a closed session's last events can arrive after its tab has a new one, maybe in another container. the callbacks
    // that write to the tab check tab.session first, or the old page's address and history would come back
    private fun wire(tab: Tab, s: GeckoSession) {
        // empty until the page being loaded has named itself, tab.title still has the previous page's when a visit comes in
        var pageTitle = if (tab.session === s) tab.title else ""
        // between a page starting to load and taking over from the one on screen
        var pageStarting = false
        s.contentDelegate = object : ContentDelegate {
            override fun onFirstComposite(session: GeckoSession) = Perf.mark("first_composite", tab.id)

            override fun onFirstContentfulPaint(session: GeckoSession) = Perf.mark("page_fcp", tab.id)

            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (tab.session !== session || navOf(session).empty) return
                tab.title = title.orEmpty()
                pageTitle = tab.title
                if (!tab.private) store.titleHistory(tab.url, tab.title)
            }

            override fun onCloseRequest(session: GeckoSession) {
                if (tab.session === session) close(tab, remember = false)
            }

            // a site's service worker asks for this when its notification is tapped. nothing else brings a page forward.
            // an open file stays on top of the page, except a private one: that only shows over a private tab, and leaving
            // it would throw away its edits
            override fun onFocusRequest(session: GeckoSession) {
                if (tab.private) return
                val here = !activity.isDestroyed && tab.session === session && session.isOpen && store.tabs.any { it === tab }
                val editingPrivate = fileSession?.private == true && active?.private == true
                // the committed address, tab.url can already be one that's still loading
                val accepted = here && !editingPrivate && WebNotifier.takeFocus(session, navOf(session).shown ?: tab.url)
                Perf.mark("web_focus_request", "accepted=$accepted")
                if (!accepted) return
                ui.overlay = Overlay.NONE
                ui.editing = false
                select(tab)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (!onScreen(session)) {
                    // its tab was left while it was still going fullscreen
                    if (fullScreen) session.exitFullScreen()
                    return
                }
                if (!fullScreen) return clearFullscreen()
                fullscreen = true
                activity.setFullscreen(true)
                activity.refreshPip()
            }

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: ContentDelegate.ContextElement) {
                if (onScreen(session) && (element.linkUri != null || element.srcUri != null)) contextAsk = ContextAsk(tab, element)
            }

            // gecko sends this once a page has settled, so it can still be the last page's. a private page's is dropped,
            // installing it would leave the site on the home screen
            override fun onWebAppManifest(session: GeckoSession, manifest: JSONObject) {
                if (tab.private || tab.session !== session || pageStarting) return
                val shown = navOf(session).shown ?: return
                val start = manifest.optString("start_url")
                if (isHttp(start) && sameOrigin(start, shown)) tab.webAppManifest = manifest
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                if (tab.session === session) settleDownloadNavigation(tab, session)
                download(tab, response)
            }

            override fun onCrash(session: GeckoSession) {
                if (tab.session !== session) return
                releaseSession(tab)
                message = "The page crashed. Tap reload."
            }

            override fun onKill(session: GeckoSession) {
                if (tab.session !== session) return
                releaseSession(tab, killed = true)
                // the system killed the content process, bring the visible tab straight back. in the background that
                // would take back the memory android just freed, so onForeground does it instead
                if (active === tab && foreground) ensureSession(tab).setActive(true)
            }

            override fun onShowDynamicToolbar(session: GeckoSession) {
                scrollingDown = false
            }
        }

        s.progressDelegate = object : ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (tab.session !== session) return
                pageTitle = ""
                pageStarting = true
                tab.webAppManifest = null
                Perf.mark("page_start", "${tab.id} $url")
                tab.loading = true
                tab.progress = 5
                tab.blocked = 0
                tab.docLang = null
                tab.translateSize = null
                tab.translated = false
                tab.offerTranslate = false
                tab.reader = false
                scrollingDown = false
                tab.scrollY = 0
                if (active === tab) refresher.isRefreshing = false
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (tab.session !== session) return
                pageStarting = false
                // a load that ends without a page, like a download
                navOf(session).run { if (held == null) bare = false }
                Perf.mark("page_stop", "${tab.id} $success")
                tab.loading = false
                tab.progress = 100
                if (active === tab) {
                    refreshBlocked()
                    if (darkFor(tab)) blocker.setDark(true)
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
                if (active === tab && progress in 40..99 && progress % 20 == 0) refreshBlocked()
            }

            override fun onSecurityChange(session: GeckoSession, info: ProgressDelegate.SecurityInformation) {
                tab.secure = info.isSecure
                tab.certIssuer = info.certificate?.issuerX500Principal?.name
                    ?.split(",")?.firstOrNull { it.trim().startsWith("O=") }?.substringAfter("O=")
            }

            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                if (tab.session !== session || navOf(session).empty) return
                // trimmed private tabs need their back stack too. only normal tabs go to disk
                tab.liveState = state
                if (!tab.private) store.save()
            }
        }

        s.navigationDelegate = object : NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (tab.session !== session || url == "about:blank" && navOf(session).empty) return
                if (tab.private && tab.host != hostOf(url.orEmpty())) tab.privateDark = false
                val before = navOf(session).shown
                tab.url = url.orEmpty()
                // gecko never takes back a permission question, so the last site's would stay up over this one
                if (before != null && hostOf(before) != tab.host) dismissFrom(session)
                pageStarting = false
                // going back can show a page without starting a load
                if (before != null && !sameOrigin(before, tab.url)) tab.webAppManifest = null
                navOf(session).commit(tab.url)
                if (active === tab) {
                    applyTextScale()
                    activity.onActiveTabChanged()
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { if (tab.session === session) tab.canBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { if (tab.session === session) tab.canForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val uri = request.uri
                // Gecko can create a window before it has a URL, including for the PDF viewer
                if (uri.isEmpty() && request.target == NavigationDelegate.TARGET_WINDOW_NEW) return GeckoResult.allow()
                val scheme = uri.substringBefore(':').lowercase()
                if (request.hasUserGesture) tab.lastGesture = System.currentTimeMillis()
                // a new window isn't held here, gecko stops everything else until it's answered. its own session asks again
                if ((scheme == "http" || scheme == "https") && request.target != NavigationDelegate.TARGET_WINDOW_NEW) {
                    val nav = navOf(session)
                    // a page's own redirect or refresh doesn't replace what the user picked while that waits
                    if (nav.held?.let { it.byApp && !it.refused } == true && !request.isDirectNavigation && !request.hasUserGesture) return GeckoResult.deny()
                    val host = hostOf(uri)
                    val elsewhere = host.isNotBlank() && host != tab.host
                    val r = GeckoResult<AllowOrDeny>()
                    // gecko keeps the request and carries on with it, since loading just the URL again loses POST bodies.
                    // it may already have chosen the user agent
                    hold(tab, session, request.isDirectNavigation) { ok ->
                        if (ok && elsewhere) setDesktop(tab, host in store.desktopSites)
                        r.complete(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                    }
                    // a new window's blank page came first and took the address
                    if (tab.session === session && nav.empty) tab.url = uri
                    return r
                }
                if (scheme in setOf("http", "https", "about", "data", "blob", "file", "javascript", "resource", "moz-extension", "view-source")) {
                    return GeckoResult.allow()
                }
                // a page can only open another app because of you: a tap, a redirect within a minute of one (signing in,
                // a bank's approve-in-app step), or a tab an app opened, whose sign-in hands straight back to it.
                // a page that redirects into an app on its own is ignored
                val recent = System.currentTimeMillis() - tab.lastGesture < 60_000
                if (request.hasUserGesture || recent || tab.fromApp) {
                    // a custom tab has done its job once it hands back to an app, like chrome's
                    if (openExternal(uri) && tab.custom) main.post { close(tab, remember = false) }
                }
                return GeckoResult.deny()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val t = Tab(store.newId(), tab.private, uri)
                t.openerId = tab.id
                t.custom = tab.custom
                // the popup has to share its opener's container or window.opener and the payment or sign-in result break
                t.group = tab.group
                t.desktop = hostOf(uri) in store.desktopSites
                val ns = makeSession(t)
                t.session = ns
                store.tabs.add(store.tabs.indexOf(tab) + 1, t)
                main.post { select(t) }
                return GeckoResult.fromValue(ns)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                tab.loading = false
                // gecko keeps the page's own address on whatever is shown here, so a reload goes for the real one again
                val page = errorPage(uri.orEmpty(), error, tab.private)
                val unreachable = error.category == WebRequestError.ERROR_CATEGORY_NETWORK || error.code == WebRequestError.ERROR_UNKNOWN_HOST
                if (uri == null || !unreachable || store.offline.size(uri) == null) return GeckoResult.fromValue(page)
                val result = GeckoResult<String>()
                io.execute {
                    val copy = runCatching { store.offline.uri(uri) }
                    main.post {
                        copy.onSuccess { message = "Can’t reach ${hostOf(uri)}, so this is your offline copy" }
                            .onFailure { Log.w("Franken", "offline copy: $it") }
                        result.complete(copy.getOrDefault(page))
                    }
                }
                return result
            }
        }

        s.historyDelegate = object : HistoryDelegate {
            override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> {
                if (tab.private || flags and HistoryDelegate.VISIT_TOP_LEVEL == 0) return GeckoResult.fromValue(false)
                // a dead address or a redirect's first hop isn't somewhere anyone wants suggested later
                if (flags and (HistoryDelegate.VISIT_UNRECOVERABLE_ERROR or HistoryDelegate.VISIT_REDIRECT_SOURCE) != 0) return GeckoResult.fromValue(false)
                store.addHistory(url, pageTitle)
                return GeckoResult.fromValue(true)
            }

            override fun onHistoryStateChange(session: GeckoSession, list: HistoryDelegate.HistoryList) {
                if (tab.session !== session || navOf(session).empty) return
                // gecko hands back entries with a null title or uri while a page is still starting, despite the annotations
                tab.history = list.map { h ->
                    val uri: String? = h.uri
                    val title: String? = h.title
                    (title?.takeIf { it.isNotBlank() } ?: uri.orEmpty()) to uri.orEmpty()
                }
                tab.historyIndex = list.currentIndex
            }
        }

        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            private var lastY = 0
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                val dy = scrollY - lastY
                lastY = scrollY
                tab.scrollY = scrollY
                if (scrollY < 40) scrollingDown = false
                else if (dy > 12) scrollingDown = true
                else if (dy < -24) scrollingDown = false
            }
        }

        s.mediaSessionDelegate = object : MediaSession.Delegate {
            private val ctx get() = activity.applicationContext
            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                if (tab.session !== session) return
                playing += tab.id
                // two voices at once is never what anyone wants
                speech?.let { if (it.playing) it.pause() }
                MediaService.play(ctx, tab.id, tab.private, GeckoControls(mediaSession), true, page = tab.title, site = tab.host)
                activity.refreshPip()
            }
            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (tab.session !== session) return
                playing -= tab.id
                if (MediaService.owner == tab.id) MediaService.play(ctx, tab.id, tab.private, GeckoControls(mediaSession), false, page = tab.title, site = tab.host)
                activity.refreshPip()
            }
            override fun onPositionState(session: GeckoSession, mediaSession: MediaSession, state: MediaSession.PositionState) {
                if (tab.session !== session) return
                MediaService.position(ctx, tab.id, state.duration, state.position, state.playbackRate)
            }
            override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) {
                if (tab.session !== session) return
                MediaService.metadata(ctx, tab.id, meta)
            }
            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                if (tab.session !== session) return
                playing -= tab.id
                MediaService.stop(ctx, tab.id)
                activity.refreshPip()
            }
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                if (tab.session !== session) return
                playing -= tab.id
                MediaService.stop(ctx, tab.id)
                activity.refreshPip()
            }
            override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
                if (!onScreen(session)) return
                videoFullscreen = if (enabled) meta else null
                // a landscape video turns the screen sideways like other browsers, a portrait one is left alone
                activity.requestedOrientation = if (enabled && meta != null && meta.width > meta.height)
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                activity.refreshPip()
            }
        }

        s.translationsSessionDelegate = object : TranslationsController.SessionTranslation.Delegate {
            override fun onTranslationStateChange(session: GeckoSession, state: TranslationsController.SessionTranslation.TranslationState?) {
                state ?: return
                val d = state.detectedLanguages
                val documentLanguage = d?.docLangTag
                val userLanguage = d?.userLangTag
                if (documentLanguage != null) {
                    tab.docLang = documentLanguage
                    // the offer can arrive before the language, so drop it once the page turns out to be in ours
                    if (sameLanguage(documentLanguage, Locale.getDefault().language)) tab.offerTranslate = false
                    else if (tab.offerTranslate) checkTranslateSize(tab)
                }
                // gecko offers once per site, the chip stays for the site's other pages until it's dismissed
                if (!tab.private && tab.host in translateHosts && state.requestedTranslationPair == null && d?.isDocLangTagSupported == true &&
                    documentLanguage != null && userLanguage != null && !sameLanguage(documentLanguage, userLanguage) &&
                    !sameLanguage(documentLanguage, Locale.getDefault().language) && !tab.offerTranslate
                ) {
                    tab.offerTranslate = true
                    checkTranslateSize(tab)
                }
                tab.translated = state.requestedTranslationPair != null
                state.error?.let { message = "Translation error: $it" }
            }

            override fun onOfferTranslate(session: GeckoSession) {
                if (tab.docLang?.let { sameLanguage(it, Locale.getDefault().language) } == true) return
                if (!tab.private) translateHosts += tab.host
                tab.offerTranslate = true
                checkTranslateSize(tab)
            }
        }

        // window.print() and print buttons on pages open android's print dialog, which can also save a pdf
        s.printDelegate = object : GeckoSession.PrintDelegate {
            override fun onPrintWithStatus(pdf: java.io.InputStream): GeckoResult<Boolean> {
                if (!onScreen(s)) {
                    pdf.close()
                    return GeckoResult.fromValue(false)
                }
                val done = GeckoResult<Boolean>()
                val pm = activity.getSystemService(android.print.PrintManager::class.java)
                pm.print(tab.title.ifBlank { tab.host }, org.mozilla.geckoview.GeckoViewPrintDocumentAdapter(pdf, activity, done), null)
                return done
            }
        }
        s.permissionDelegate = permissions(tab)
        s.selectionActionDelegate = Selection(this, tab)
        s.promptDelegate = prompts
        s.contentBlockingDelegate = object : ContentBlocking.Delegate {}
    }

    private fun sameOrigin(a: String, b: String): Boolean {
        val x = Uri.parse(a)
        val y = Uri.parse(b)
        return x.scheme == y.scheme && x.host == y.host && x.port == y.port
    }

    private fun openExternal(uri: String): Boolean {
        val intent = runCatching {
            if (uri.startsWith("intent:")) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        }.getOrNull() ?: return false
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        try {
            activity.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (fallback != null && fallback.startsWith("http")) active?.let { load(it, fallback) }
            else message = "No app can open this link"
        }
        return false
    }

    // the error page is a data: uri gecko loads in error-page mode, which is what lets its buttons call
    // document.addCertException and document.reloadWithHttpsOnlyException, the same calls firefox's own pages make
    private fun errorPage(uri: String, error: WebRequestError, private: Boolean): String {
        val host = android.text.TextUtils.htmlEncode(hostOf(uri).ifBlank { uri })
        var detail = ""
        var action = ""
        val (title, body) = when (error.code) {
            WebRequestError.ERROR_UNKNOWN_HOST -> "Can't find $host" to "Check the address for typos, or your connection."
            WebRequestError.ERROR_CONNECTION_REFUSED -> "$host refused to connect" to "The server is up but nothing answered on that address. If it's your own service, check it's running and the port is right."
            WebRequestError.ERROR_NET_TIMEOUT -> "$host took too long" to "The server didn't answer in time. Try again in a moment."
            WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT -> "The connection dropped" to "The connection to $host was cut off while loading."
            WebRequestError.ERROR_OFFLINE -> "You're offline" to "Reconnect and try again."
            WebRequestError.ERROR_SECURITY_BAD_CERT -> {
                detail = certDetail(error.certificate)
                // a permanent exception in a normal tab, like firefox. a private tab's lasts until it closes
                action = """<button class=warn onclick="document.addCertException(${private}).then(()=>location.reload(),e=>alert(e))">Continue anyway</button>"""
                "Certificate not trusted" to "$host sent a certificate this phone doesn't trust. It may be self-signed, expired or for another name. Your own servers often look like this. Elsewhere it can mean someone is intercepting the connection."
            }
            WebRequestError.ERROR_BAD_HSTS_CERT -> "Certificate not trusted" to "$host requires a secure connection, and its certificate isn't valid, so it can't be skipped."
            WebRequestError.ERROR_SECURITY_SSL -> "Couldn't connect securely" to "$host didn't complete a secure connection. It may not support HTTPS on this address. For a local service, try http:// instead."
            WebRequestError.ERROR_HTTPS_ONLY -> {
                action = """<button class=warn onclick="document.reloadWithHttpsOnlyException()">Continue to HTTP site</button>"""
                "No secure version of $host" to "This site doesn't offer HTTPS. Pages and anything you type on it can be seen and changed by others on the network. Fine for your own devices at home and for Wi-Fi sign-in pages."
            }
            WebRequestError.ERROR_REDIRECT_LOOP -> "Too many redirects" to "$host keeps redirecting in a loop. Clearing its cookies from website settings sometimes fixes this."
            WebRequestError.ERROR_PORT_BLOCKED -> "Port not allowed" to "Browsers block this port to protect other services."
            WebRequestError.ERROR_LOCAL_NETWORK_ACCESS_DENIED -> "Local network blocked" to "This page tried to reach a device on your network and wasn't allowed."
            WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI -> "Deceptive site" to "$host is reported for tricking people into giving away passwords or card details."
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI, WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI -> "Dangerous site" to "$host is reported for installing harmful software."
            WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI -> "Unwanted software" to "$host is reported for pushing software that changes your device in ways you didn't ask for."
            WebRequestError.ERROR_UNKNOWN_PROTOCOL, WebRequestError.ERROR_MALFORMED_URI -> "Can't open this address" to "Franken doesn't understand this kind of link."
            WebRequestError.ERROR_PROXY_CONNECTION_REFUSED, WebRequestError.ERROR_UNKNOWN_PROXY_HOST -> "Proxy problem" to "The proxy server isn't answering."
            WebRequestError.ERROR_CONTENT_CRASHED -> "This page crashed" to "Reload to try again."
            WebRequestError.ERROR_CORRUPTED_CONTENT, WebRequestError.ERROR_INVALID_CONTENT_ENCODING -> "The page arrived broken" to "$host sent data that couldn't be read."
            WebRequestError.ERROR_FILE_NOT_FOUND -> "File not found" to "It may have been moved or deleted."
            else -> "Page didn't load" to "Something went wrong reaching $host (error ${error.code})."
        }
        val safe = android.text.TextUtils.htmlEncode(uri)
        val warn = error.category == WebRequestError.ERROR_CATEGORY_SECURITY || error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING
        val icon = if (warn) """<svg viewBox="0 0 24 24"><path d="M12 2 3 5v6c0 5.5 3.8 10.3 9 11 5.2-.7 9-5.5 9-11V5z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M12 8v5M12 16.5v.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>"""
            else """<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9.5" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M8.5 15.5c1.8-1.6 5.2-1.6 7 0M9 10h.01M15 10h.01" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>"""
        val html = """<!doctype html><meta name=viewport content="width=device-width,initial-scale=1"><title>$title</title><style>
            :root{color-scheme:light dark;--fg:#1b1c1a;--mute:#5d5f5a;--bg:#f7f7f5;--card:#fff;--line:#e3e4df;--accent:#1f8a5b;--warn:#b3261e}
            @media (prefers-color-scheme:dark){:root{--fg:#e6e6e2;--mute:#a8aaa4;--bg:#121412;--card:#1c1e1b;--line:#2e302c;--accent:#5fc796;--warn:#f2b8b5}}
            *{box-sizing:border-box}body{font:16px/1.5 system-ui,sans-serif;margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px;color:var(--fg);background:var(--bg)}
            main{max-width:460px;width:100%}.icon{width:56px;height:56px;color:${if (warn) "var(--warn)" else "var(--mute)"};margin-bottom:12px}
            h1{font-size:22px;line-height:1.3;margin:0 0 8px;overflow-wrap:anywhere}p{margin:0 0 16px;color:var(--mute)}
            code{display:block;font-size:13px;color:var(--mute);overflow-wrap:anywhere;margin-bottom:20px}
            dl{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:12px 16px;margin:0 0 20px;font-size:14px}
            dt{color:var(--mute);font-size:12px}dd{margin:0 0 8px;overflow-wrap:anywhere}dd:last-child{margin:0}
            .row{display:flex;flex-wrap:wrap;gap:10px}button,a.btn{font:inherit;font-weight:600;border-radius:999px;padding:11px 20px;min-height:48px;border:0;cursor:pointer;text-decoration:none;display:inline-flex;align-items:center}
            .go{background:var(--accent);color:var(--bg)}.back{background:transparent;color:var(--fg);border:1px solid var(--line)}
            .warn{background:transparent;color:var(--warn);border:1px solid var(--warn)}
            </style><main><div class=icon>$icon</div><h1>$title</h1><p>$body</p>$detail<code>$safe</code>
            <div class=row><a class="btn go" href="$safe">Try again</a><button class=back onclick="history.length>1?history.back():location.replace('about:blank')">Go back</button>$action</div></main>"""
        return "data:text/html;base64," + android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
    }

    private fun certDetail(c: java.security.cert.X509Certificate?): String {
        c ?: return ""
        fun cn(p: javax.security.auth.x500.X500Principal) =
            Regex("CN=([^,]+)").find(p.name)?.groupValues?.get(1) ?: p.name
        val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        val expired = c.notAfter.before(java.util.Date())
        val self = c.subjectX500Principal == c.issuerX500Principal
        fun e(s: String) = android.text.TextUtils.htmlEncode(s)
        return "<dl><dt>Issued to</dt><dd>${e(cn(c.subjectX500Principal))}</dd>" +
            "<dt>Issued by</dt><dd>${e(if (self) "Itself (self-signed)" else cn(c.issuerX500Principal))}</dd>" +
            "<dt>${if (expired) "Expired" else "Valid until"}</dt><dd>${e(day.format(c.notAfter))}</dd></dl>"
    }

    // ---- permissions ----------------------------------------------------------

    private fun permissions(tab: Tab) = object : PermissionDelegate {
        override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
            val list = permissions?.toList().orEmpty()
            if (list.isEmpty()) return callback.grant()
            // gecko asks for the camera and microphone through whichever window it opened last, not the tab that wants
            // them, so those go by the page on screen now. the site itself is still asked about under its own session
            val device = list.any { it == Manifest.permission.CAMERA || it == Manifest.permission.RECORD_AUDIO }
            val page = (if (device) active?.session else session) ?: return callback.reject()
            requestAndroid(page, list, sameSite(page)) { ok -> if (ok) callback.grant() else callback.reject() }
        }

        override fun onContentPermissionRequest(session: GeckoSession, perm: PermissionDelegate.ContentPermission): GeckoResult<Int> {
            val host = hostOf(perm.uri)
            val (key, label) = when (perm.permission) {
                PermissionDelegate.PERMISSION_GEOLOCATION -> return withAndroid(
                    session, listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    ask(session, host, "location", "know your location", tab.private),
                )
                PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> {
                    // private tabs never get to notify, like firefox: a notification would outlive the tab
                    if (tab.private) return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
                    val perms = if (android.os.Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
                    return withAndroid(session, perms, ask(session, host, "notify", "send you notifications", false))
                }
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
                PermissionDelegate.PERMISSION_XR -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
                PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
                PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> {
                    val v = store.sitePerms[host]?.get("autoplay") ?: BLOCK
                    return GeckoResult.fromValue(if (v == ALLOW) PermissionDelegate.ContentPermission.VALUE_ALLOW else PermissionDelegate.ContentPermission.VALUE_DENY)
                }
                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> "drm" to "play protected (DRM) video"
                PermissionDelegate.PERMISSION_STORAGE_ACCESS -> "storage" to "use cookies while embedded on ${hostOf(perm.thirdPartyOrigin ?: "")}"
                PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS, PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS -> "localnet" to "connect to devices on your network"
                else -> return GeckoResult.fromValue(perm.value)
            }
            return ask(session, host, key, label, tab.private)
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out PermissionDelegate.MediaSource>?,
            audio: Array<out PermissionDelegate.MediaSource>?,
            callback: PermissionDelegate.MediaCallback,
        ) {
            val host = hostOf(uri)
            if (video?.isEmpty() == true || audio?.isEmpty() == true || (video == null && audio == null)) return callback.reject()
            val requested = listOfNotNull(video?.let { "camera" }, audio?.let { "microphone" })
            ask(session, host, requested, tab.private) { "use your " + it.joinToString(" and ") }.accept { v ->
                if (v == PermissionDelegate.ContentPermission.VALUE_ALLOW) callback.grant(video?.firstOrNull(), audio?.firstOrNull())
                else callback.reject()
            }
        }
    }

    // whether the session is still open on the site it shows now
    private fun sameSite(session: GeckoSession): () -> Boolean {
        val before = navOf(session).shown
        return {
            store.tabs.any { it.session === session } && navOf(session).shown.let { now ->
                now == before || (now != null && before != null && sameOrigin(now, before))
            }
        }
    }

    // android's dialog can outlast the page that asked, so a yes that had to wait only counts if the page is still on
    // screen. a permission franken already has works for a background page too
    private fun requestAndroid(session: GeckoSession, perms: List<String>, here: () -> Boolean, done: (Boolean) -> Unit) {
        var waited = false
        activity.requestAndroidPermissions(perms, wanted = { here() && onScreen(session) }) { ok ->
            done(ok && here() && (!waited || onScreen(session)))
        }
        waited = true
    }

    // a site that's allowed can still need android's own permission. without it gecko gets "ask again", because it would
    // keep a deny for good while franken's settings still say the site is allowed
    private fun withAndroid(session: GeckoSession, perms: List<String>, site: GeckoResult<Int>): GeckoResult<Int> {
        val here = sameSite(session)
        return site.then { v ->
            val r = GeckoResult<Int>()
            if (v == PermissionDelegate.ContentPermission.VALUE_ALLOW) requestAndroid(session, perms, here) { ok ->
                r.complete(if (ok) v else PermissionDelegate.ContentPermission.VALUE_PROMPT)
            } else r.complete(v)
            r
        }
    }

    private fun ask(session: GeckoSession, host: String, key: String, label: String, private: Boolean) =
        ask(session, host, listOf(key), private) { label }

    private fun ask(
        session: GeckoSession,
        host: String,
        keys: List<String>,
        private: Boolean,
        label: (List<String>) -> String,
    ): GeckoResult<Int> {
        val saved = store.sitePerms[host].orEmpty()
        if (keys.any { saved[it] == BLOCK }) return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
        val pending = keys.filter { saved[it] != ALLOW }
        if (pending.isEmpty()) return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
        if (!onScreen(session)) return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_PROMPT)
        val r = GeckoResult<Int>()
        permissionAsk?.onAnswer(false, false)
        permissionAsk = PermissionAsk(host, label(pending), private, session) { allow, remember ->
            if (permissionAsk === this) permissionAsk = null
            if (remember && !private) pending.forEach { setSitePerm(host, it, if (allow) ALLOW else BLOCK) }
            r.complete(
                when {
                    allow -> PermissionDelegate.ContentPermission.VALUE_ALLOW
                    remember -> PermissionDelegate.ContentPermission.VALUE_DENY
                    // gecko writes a deny down for good. this one is still a no to the page, which may ask again later
                    else -> PermissionDelegate.ContentPermission.VALUE_PROMPT
                },
            )
        }
        return r
    }

    fun setSitePerm(host: String, key: String, value: Int) {
        val m = store.sitePerms[host].orEmpty().toMutableMap()
        if (value == ASK) m.remove(key) else m[key] = value
        if (m.isEmpty()) store.sitePerms.remove(host) else store.sitePerms[host] = m
        store.save()
    }

    // ---- prompts --------------------------------------------------------------

    private val prompts = object : PromptDelegate {
        private fun show(session: GeckoSession, p: PromptDelegate.BasePrompt): GeckoResult<PromptResponse> {
            val pending = PendingPrompt(p, GeckoResult<PromptResponse>(), session)
            if (!onScreen(session)) {
                pending.dismiss()
                return pending.result
            }
            p.delegate = object : PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) = dismissPrompt(pending)
            }
            prompt?.let(::dismissPrompt)
            prompt = pending
            return pending.result
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = show(session, prompt)
        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = show(session, prompt)
        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = show(session, prompt)
        override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = show(session, prompt)
        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = show(session, prompt)
        override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = show(session, prompt)
        override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = show(session, prompt)
        override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = show(session, prompt)
        override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = show(session, prompt)

        // Android grants the browser folder access. Gecko separately asks to share its contents with the page.
        override fun onFolderUploadPrompt(session: GeckoSession, prompt: PromptDelegate.FolderUploadPrompt) = show(session, prompt)

        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            // before Uploads hears of it, since a new request there cancels the one the user has open
            val tab = active?.takeIf { onScreen(session) } ?: return GeckoResult.fromValue(prompt.dismiss())
            val before = filePrompt
            return uploads.ask(tab, session, prompt).also {
                // turned down on the spot when a picker is already open, and that picker still answers the earlier one
                if (prompt.isComplete) return@also
                filePrompt = PendingPrompt(prompt, it, session)
                before?.dismiss()
            }
        }

        override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> {
            // gecko already lets popups with a user gesture through, this only sees the rest
            message = "Blocked a pop-up"
            return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
        }

        override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
            if (!onScreen(session)) return GeckoResult.fromValue(prompt.dismiss())
            shareText(prompt.uri ?: prompt.text ?: "", prompt.title ?: "")
            return GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.SUCCESS))
        }
    }
}

private class GeckoControls(private val m: MediaSession) : MediaControls {
    override fun play() = m.play()
    override fun pause() = m.pause()
    override fun stop() = m.stop()
    override fun seekTo(seconds: Double) = m.seekTo(seconds, false)
}
