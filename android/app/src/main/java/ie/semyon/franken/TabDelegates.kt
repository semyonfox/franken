package ie.semyon.franken

import android.print.PrintManager
import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.HistoryDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.ProgressDelegate
import org.mozilla.geckoview.GeckoViewPrintDocumentAdapter
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.InputStream

private val IN_TAB = setOf("http", "https", "about", "data", "blob", "file", "javascript", "resource", "moz-extension", "view-source")

// a redirect this soon after a tap still counts as yours
private const val GESTURE_MS = 60_000

// what gecko tells franken about one tab's page. a closed session's last events can arrive after its tab has a new one,
// maybe in another container, so nothing is written to the tab before checking stale(), or the old page's address and
// history would come back
internal class TabDelegates(private val b: Browser, private val tab: Tab, private val own: GeckoSession) :
    ContentDelegate, ProgressDelegate, NavigationDelegate, HistoryDelegate, GeckoSession.ScrollDelegate,
    MediaSession.Delegate, GeckoSession.PrintDelegate {
    private val store get() = b.store
    private val nav get() = navOf(own)

    // empty until the page being loaded has named itself, tab.title still has the previous page's when a visit comes in
    private var pageTitle = if (stale()) "" else tab.title

    // between a page starting to load and taking over from the one on screen
    private var pageStarting = false
    private var lastY = 0

    fun attach() {
        own.contentDelegate = this
        own.progressDelegate = this
        own.navigationDelegate = this
        own.historyDelegate = this
        own.scrollDelegate = this
        own.mediaSessionDelegate = this
        own.printDelegate = this
        own.translationsSessionDelegate = b.translation.delegate(tab)
        own.permissionDelegate = PagePermissions(b, tab.private)
        own.selectionActionDelegate = Selection(b, tab)
        own.promptDelegate = b.prompts
        own.contentBlockingDelegate = object : ContentBlocking.Delegate {}
    }

    private fun stale() = tab.session !== own

    // ---- content ----------------------------------------------------------------

    override fun onFirstComposite(session: GeckoSession) = Perf.mark("first_composite", tab.id)

    override fun onFirstContentfulPaint(session: GeckoSession) = Perf.mark("page_fcp", tab.id)

    override fun onTitleChange(session: GeckoSession, title: String?) {
        if (stale() || nav.empty) return
        tab.title = title.orEmpty()
        pageTitle = tab.title
        if (!tab.private) store.titleHistory(tab.url, tab.title)
    }

    override fun onCloseRequest(session: GeckoSession) {
        if (!stale()) b.close(tab, remember = false)
    }

    // a site's service worker asks for this when its notification is tapped. nothing else brings a page forward.
    // an open file stays on top of the page, except a private one: that only shows over a private tab, and leaving
    // it would throw away its edits
    override fun onFocusRequest(session: GeckoSession) {
        if (tab.private) return
        val here = !b.activity.isDestroyed && !stale() && session.isOpen && store.tabs.any { it === tab }
        val editingPrivate = b.fileSession?.private == true && b.active?.private == true
        // the committed address, tab.url can already be one that's still loading
        val accepted = here && !editingPrivate && WebNotifier.takeFocus(session, nav.shown ?: tab.url)
        Perf.mark("web_focus_request", "accepted=$accepted")
        if (!accepted) return
        b.ui.overlay = Overlay.NONE
        b.ui.editing = false
        b.select(tab)
    }

    override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
        when {
            b.onScreen(session) -> b.pageFullscreen(fullScreen)
            // its tab was left while it was still going fullscreen
            fullScreen -> session.exitFullScreen()
        }
    }

    override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: ContentDelegate.ContextElement) {
        if (b.onScreen(session) && (element.linkUri != null || element.srcUri != null)) b.contextAsk = ContextAsk(tab, element)
    }

    // gecko sends this once a page has settled, so it can still be the last page's. a private page's is dropped,
    // installing it would leave the site on the home screen
    override fun onWebAppManifest(session: GeckoSession, manifest: JSONObject) {
        if (tab.private || stale() || pageStarting) return
        val shown = nav.shown ?: return
        val start = manifest.optString("start_url")
        if (isHttp(start) && sameOrigin(start, shown)) tab.webAppManifest = manifest
    }

    // a file that arrives just after its tab got a new session was still asked for, so it's kept
    override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
        if (!stale()) b.settleDownloadNavigation(tab, session)
        b.download(tab, response)
    }

    override fun onCrash(session: GeckoSession) {
        if (stale()) return
        b.releaseSession(tab)
        b.message = "The page crashed. Tap reload."
    }

    override fun onKill(session: GeckoSession) {
        if (stale()) return
        b.releaseSession(tab, killed = true)
        // the system killed the content process, bring the visible tab straight back. in the background that
        // would take back the memory android just freed, so onForeground does it instead
        if (b.active === tab && b.foreground) b.ensureSession(tab).setActive(true)
    }

    override fun onShowDynamicToolbar(session: GeckoSession) {
        if (b.onScreen(session)) b.scrollingDown = false
    }

    // ---- progress ---------------------------------------------------------------

    override fun onPageStart(session: GeckoSession, url: String) {
        if (stale()) return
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
        tab.scrollY = 0
        if (b.active === tab) {
            b.scrollingDown = false
            b.refresher.isRefreshing = false
        }
    }

    override fun onPageStop(session: GeckoSession, success: Boolean) {
        if (stale()) return
        pageStarting = false
        // a load that ends without a page, like a download
        nav.run { if (held == null) bare = false }
        Perf.mark("page_stop", "${tab.id} $success")
        tab.loading = false
        tab.progress = 100
        if (b.active === tab) {
            b.refreshBlocked()
            if (b.darkFor(tab)) b.blocker.setDark(true)
        }
    }

    override fun onProgressChange(session: GeckoSession, progress: Int) {
        if (stale()) return
        tab.progress = progress
        if (b.active === tab && progress in 40..99 && progress % 20 == 0) b.refreshBlocked()
    }

    override fun onSecurityChange(session: GeckoSession, info: ProgressDelegate.SecurityInformation) {
        if (stale()) return
        tab.secure = info.isSecure
        tab.certIssuer = info.certificate?.issuerX500Principal?.name
            ?.split(",")?.firstOrNull { it.trim().startsWith("O=") }?.substringAfter("O=")
    }

    override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
        if (stale() || nav.empty) return
        // trimmed private tabs need their back stack too. only normal tabs go to disk
        tab.liveState = state
        if (!tab.private) store.save()
    }

    // ---- navigation -------------------------------------------------------------

    override fun onLocationChange(
        session: GeckoSession,
        url: String?,
        perms: MutableList<PermissionDelegate.ContentPermission>,
        hasUserGesture: Boolean,
    ) {
        if (stale() || url == "about:blank" && nav.empty) return
        if (tab.private && tab.host != hostOf(url.orEmpty())) tab.privateDark = false
        val before = nav.shown
        tab.url = url.orEmpty()
        // gecko never takes back a permission question, so the last site's would stay up over this one
        if (before != null && hostOf(before) != tab.host) b.dismissFrom(session)
        pageStarting = false
        // going back can show a page without starting a load
        if (before != null && !sameOrigin(before, tab.url)) tab.webAppManifest = null
        nav.commit(tab.url)
        if (b.active === tab) {
            b.applyTextScale()
            b.activity.onActiveTabChanged()
        }
    }

    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
        if (!stale()) tab.canBack = canGoBack
    }

    override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
        if (!stale()) tab.canForward = canGoForward
    }

    override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        val uri = request.uri
        val newWindow = request.target == NavigationDelegate.TARGET_WINDOW_NEW
        // Gecko can create a window before it has a URL, including for the PDF viewer
        if (uri.isEmpty() && newWindow) return GeckoResult.allow()
        if (request.hasUserGesture) tab.lastGesture = System.currentTimeMillis()
        // a new window isn't held, gecko stops everything else until it's answered. its own session asks again
        if (isHttp(uri) && !newWindow) return holdRequest(session, request)
        if (uri.substringBefore(':').lowercase() in IN_TAB) return GeckoResult.allow()
        // a page can only open another app because of you: a tap, a redirect within a minute of one (signing in,
        // a bank's approve-in-app step), or a tab an app opened, whose sign-in hands straight back to it.
        // a page that redirects into an app on its own is ignored
        val recent = System.currentTimeMillis() - tab.lastGesture < GESTURE_MS
        if (request.hasUserGesture || recent || tab.fromApp) {
            val opened = b.activity.openExternal(uri) { fallback ->
                if (fallback == null) b.message = "No app can open this link" else if (!stale()) b.load(tab, fallback)
            }
            // a custom tab has done its job once it hands back to an app, like chrome's
            if (opened && tab.custom) b.main.post { b.close(tab, remember = false) }
        }
        return GeckoResult.deny()
    }

    // gecko keeps the request and carries on with it, since loading just the URL again loses POST bodies.
    // it may already have chosen the user agent
    private fun holdRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        // a page's own redirect or refresh doesn't replace what the user picked while that waits
        val picked = nav.held?.let { it.byApp && !it.refused } == true
        if (picked && !request.isDirectNavigation && !request.hasUserGesture) return GeckoResult.deny()
        val host = hostOf(request.uri)
        val elsewhere = host.isNotBlank() && host != tab.host
        val r = GeckoResult<AllowOrDeny>()
        b.hold(tab, session, request.isDirectNavigation) { ok ->
            if (ok && elsewhere) b.setDesktop(tab, host in store.desktopSites)
            r.complete(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
        }
        // a new window's blank page came first and took the address
        if (!stale() && nav.empty) tab.url = request.uri
        return r
    }

    override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
        val t = Tab(store.newId(), tab.private, uri)
        t.openerId = tab.id
        t.custom = tab.custom
        // the popup has to share its opener's container or window.opener and the payment or sign-in result break
        t.group = tab.group
        t.desktop = hostOf(uri) in store.desktopSites
        val opened = b.makeSession(t)
        t.session = opened
        store.tabs.add(store.tabs.indexOf(tab) + 1, t)
        b.main.post { b.select(t) }
        return GeckoResult.fromValue(opened)
    }

    override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
        if (stale()) return null
        tab.loading = false
        // gecko keeps the page's own address on whatever is shown here, so a reload goes for the real one again
        val page = errorPage(uri.orEmpty(), error, tab.private)
        val unreachable = error.category == WebRequestError.ERROR_CATEGORY_NETWORK || error.code == WebRequestError.ERROR_UNKNOWN_HOST
        if (uri == null || !unreachable || store.offline.size(uri) == null) return GeckoResult.fromValue(page)
        val result = GeckoResult<String>()
        b.io.execute {
            val copy = runCatching { store.offline.uri(uri) }
            b.main.post {
                copy.onSuccess { b.message = "Can’t reach ${hostOf(uri)}, so this is your offline copy" }
                    .onFailure { Log.w("Franken", "offline copy: $it") }
                result.complete(copy.getOrDefault(page))
            }
        }
        return result
    }

    // ---- history and scrolling --------------------------------------------------

    override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> {
        // a dead address or a redirect's first hop isn't somewhere anyone wants suggested later
        val skipped = HistoryDelegate.VISIT_UNRECOVERABLE_ERROR or HistoryDelegate.VISIT_REDIRECT_SOURCE
        if (tab.private || flags and HistoryDelegate.VISIT_TOP_LEVEL == 0 || flags and skipped != 0) return GeckoResult.fromValue(false)
        store.addHistory(url, pageTitle)
        return GeckoResult.fromValue(true)
    }

    override fun onHistoryStateChange(session: GeckoSession, list: HistoryDelegate.HistoryList) {
        if (stale() || nav.empty) return
        // gecko hands back entries with a null title or uri while a page is still starting, despite the annotations
        tab.history = list.map { h ->
            val uri: String? = h.uri
            val title: String? = h.title
            (title?.takeIf { it.isNotBlank() } ?: uri.orEmpty()) to uri.orEmpty()
        }
        tab.historyIndex = list.currentIndex
    }

    override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
        if (stale()) return
        val dy = scrollY - lastY
        lastY = scrollY
        tab.scrollY = scrollY
        // the bar belongs to the page on screen, one scrolling itself in the background can't move it
        if (b.active !== tab) return
        if (scrollY < 40 || dy < -24) b.scrollingDown = false
        else if (dy > 12) b.scrollingDown = true
    }

    // ---- media ------------------------------------------------------------------

    private val app get() = b.activity.applicationContext

    override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
        if (stale()) return
        store.playing += tab.id
        // two voices at once is never what anyone wants
        b.speech?.let { if (it.playing) it.pause() }
        showMedia(mediaSession, playing = true)
        b.activity.refreshPip()
    }

    override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
        if (stale()) return
        store.playing -= tab.id
        if (MediaService.owner == tab.id) showMedia(mediaSession, playing = false)
        b.activity.refreshPip()
    }

    private fun showMedia(media: MediaSession, playing: Boolean) =
        MediaService.play(app, tab.id, tab.private, GeckoControls(media), playing, page = tab.title, site = tab.host)

    override fun onPositionState(session: GeckoSession, mediaSession: MediaSession, state: MediaSession.PositionState) {
        if (!stale()) MediaService.position(app, tab.id, state.duration, state.position, state.playbackRate)
    }

    override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) {
        if (!stale()) MediaService.metadata(app, tab.id, meta)
    }

    override fun onStop(session: GeckoSession, mediaSession: MediaSession) = mediaOver()

    override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) = mediaOver()

    private fun mediaOver() {
        if (stale()) return
        store.playing -= tab.id
        MediaService.stop(app, tab.id)
        b.activity.refreshPip()
    }

    override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
        if (b.onScreen(session)) b.setVideoFullscreen(if (enabled) meta else null)
    }

    // ---- printing ---------------------------------------------------------------

    // window.print() and print buttons on pages open android's print dialog, which can also save a pdf
    override fun onPrintWithStatus(pdf: InputStream): GeckoResult<Boolean> {
        if (!b.onScreen(own)) {
            pdf.close()
            return GeckoResult.fromValue(false)
        }
        val done = GeckoResult<Boolean>()
        b.activity.getSystemService(PrintManager::class.java)
            .print(tab.title.ifBlank { tab.host }, GeckoViewPrintDocumentAdapter(pdf, b.activity, done), null)
        return done
    }
}
