package ie.semyon.franken

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.util.Log
import android.os.Handler
import android.os.Looper
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.StorageController
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

// background tabs that keep a live gecko session, see trimSessions
const val KEEP_SESSIONS = 3

class ContextAsk(val tab: Tab, val element: ContentDelegate.ContextElement)

class Undo(val tab: Tab, val index: Int, val wasActive: Boolean)

class Browser(
    val activity: MainActivity,
    val runtime: GeckoRuntime,
    override val store: Store,
    val blocker: Blocker,
) : PermissionHost {
    val view: GeckoView = BrowserView(activity)

    // pull to refresh only engages when the active page sits at its very top. pages that scroll an inner
    // element keep scrollY at 0, so a pull there refreshes too. gecko's input results could tell them apart later
    val refresher: SwipeRefreshLayout = SwipeRefreshLayout(activity).apply {
        addView(view)
        setColorSchemeColors(0xFF1F8A5B.toInt())
        setOnChildScrollUpCallback { _, _ -> (active?.scrollY ?: 0) > 0 || fullscreen }
        setOnRefreshListener { active?.let { reload(it) } ?: run { isRefreshing = false } }
    }
    internal val main = Handler(Looper.getMainLooper())
    internal val io = Executors.newSingleThreadExecutor()
    private val uploadRoot = File(activity.cacheDir, "web-uploads")
    val uploads = Uploads(this, uploadRoot)
    private val settings get() = store.settings

    var active by mutableStateOf<Tab?>(null)
        private set
    var fullscreen by mutableStateOf(false)
        private set
    var videoFullscreen: MediaSession.ElementMetadata? = null
        private set
    override var permissionAsk by mutableStateOf<PermissionAsk?>(null)
    var contextAsk by mutableStateOf<ContextAsk?>(null)
    var undo by mutableStateOf<Undo?>(null)
    // goes up each time closing the last tab leaves a fresh one, so the switcher can step aside for the new tab page
    var lastTabClosed by mutableStateOf(0)
    var message by mutableStateOf<String?>(null)
    var scrollingDown by mutableStateOf(false)
    var siteTrusted by mutableStateOf(false)
    // overlay and editing state for the screen, here so it outlives recomposition and tools can reach it
    val ui = Ui()
    val extensions = Extensions(this)
    val translation = Translation(this)
    val prompts = PagePrompts(this)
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
    fun rewire() = store.tabs.forEach { t -> t.session?.let { TabDelegates(this, t, it).attach() } }

    // ---- questions from pages -------------------------------------------------

    // the page the user is looking at. any other one gets a no straight away, its dialog would sit over a page that
    // didn't ask. so does every page once the activity is gone, nobody could answer
    override fun onScreen(session: GeckoSession) = !activity.isDestroyed && active?.session === session

    override val front get() = active?.session

    override fun watchSite(session: GeckoSession): () -> Boolean {
        val before = navOf(session).shown
        return {
            store.tabs.any { it.session === session } && navOf(session).shown.let { now ->
                now == before || (now != null && before != null && sameOrigin(now, before))
            }
        }
    }

    // android's dialog can outlast the page that asked, so a yes that had to wait only counts if the page is still on
    // screen. a permission franken already has works for a background page too
    override fun requestAndroid(session: GeckoSession, perms: List<String>, here: () -> Boolean, done: (Boolean) -> Unit) {
        var waited = false
        activity.requestAndroidPermissions(perms, wanted = { here() && onScreen(session) }) { ok ->
            done(ok && here() && (!waited || onScreen(session)))
        }
        waited = true
    }

    // turns down whatever this session is waiting on, when its page leaves the screen or its session goes
    internal fun dismissFrom(session: GeckoSession) {
        prompts.dismissFrom(session)
        permissionAsk?.takeIf { it.session === session }?.onAnswer(false, false)
        contextAsk?.takeIf { it.tab.session === session }?.let { contextAsk = null }
        uploads.dismiss { it.session === session }
    }

    // back turns down the open question before it moves the page. true if there was one
    fun dismissDialog(): Boolean {
        when {
            contextAsk != null -> contextAsk = null
            extensions.ask != null -> extensions.ask?.onAnswer(false)
            permissionAsk != null -> permissionAsk?.onAnswer(false, false)
            prompts.open != null -> prompts.open?.let(prompts::dismiss)
            extensions.popup != null -> extensions.closePopup()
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

    // ---- fullscreen -------------------------------------------------------------

    internal fun pageFullscreen(on: Boolean) {
        if (!on) return clearFullscreen()
        fullscreen = true
        activity.setFullscreen(true)
        activity.refreshPip()
    }

    internal fun setVideoFullscreen(video: MediaSession.ElementMetadata?) {
        videoFullscreen = video
        activity.requestedOrientation = videoOrientation(video != null, video)
        activity.refreshPip()
    }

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

    // tabs offered in place of loading a page again. private tabs only see private ones, and a group only its own,
    // since the same site in another container is another login
    fun switchable(from: Tab) = tabsIn(from.private).filter { it !== from && !it.isBlank && it.group == from.group }

    // "open in franken" from a custom tab: it becomes an ordinary tab and back no longer returns to the app
    fun adopt(tab: Tab) {
        tab.custom = false
        tab.fromApp = false
        store.save()
    }

    fun closeAppTab(tab: Tab) {
        close(tab, leaving = tab.fromApp)
        // a popup goes back to its opener. only the original tab returns to the calling app
        if (tab.fromApp && !activity.moveTaskToBack(true)) openActive()
    }

    // for a tab that was selected while nobody could see it
    fun openActive() {
        if (!foreground || covered) return
        active?.takeIf { !it.isBlank }?.let { ensureSession(it).setActive(true) }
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

    // without open the page waits until somebody can see it, see openActive
    fun select(tab: Tab, open: Boolean = true) {
        val prev = active
        if (prev === tab) return
        prev?.session?.let(::dismissFrom)
        uploads.dismiss { it !== tab }
        leaveFullscreen()
        // an extension's popup is about the tab it was opened over
        extensions.closePopup()
        Perf.mark("tab_select", "${tab.id} ${if (tab.session != null) "live" else "cold"}")
        ui.closeFind(prev)
        prev?.session?.let { s ->
            if (prev.id !in playing) s.setActive(false)
            runtime.webExtensionController.setTabActive(s, false)
        }
        active = tab
        tab.lastUsed = System.currentTimeMillis()
        applyTextScale()
        if (open && !tab.isBlank) ensureSession(tab).setActive(true)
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
                t.session?.let { runtime.webExtensionController.setTabActive(it, false) }
                releaseSession(t)
            }
    }

    internal fun releaseSession(tab: Tab, killed: Boolean = false) {
        uploads.release(tab)
        tab.session?.let {
            dismissFrom(it)
            forgetNav(it)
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

    fun close(tab: Tab, remember: Boolean = !tab.custom, leaving: Boolean = false) {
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
            // behind the switcher the next card may be swiped away as well, and nobody sees it once franken is left
            select(next ?: newTab(private = false, select = false).also { lastTabClosed++ }, open = foreground && !covered && !leaving)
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

    internal val executor by lazy { GeckoWebExecutor(runtime) }

    // warms dns, tcp and tls for where the user is about to go. private tabs skip it, a preconnect is a network
    // request made before they've committed to anything
    fun preconnect(input: String) {
        if (active?.private == true) return
        val url = store.resolve(input)
        if (url.startsWith("https://") || url.startsWith("http://")) executor.speculativeConnect(url)
    }

    fun load(tab: Tab, input: String) {
        val url = store.resolve(input)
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
        navigate(tab, s, url)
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
            hold(tab, s, byApp = true) {
                if (it == GateDecision.CANCEL) return@hold
                s.restoreState(state)
                navOf(s).restoring = true
            }
        } else if (!tab.isBlank) navigate(tab, s, url)
    }

    // ---- waiting for the blocker ----------------------------------------------

    // the tab's page is waiting for the blocker's lists, for a note on screen
    fun waiting(tab: Tab) = tab.session?.let { navOf(it).held }?.refused == false

    // nothing to show yet, not even gecko's error page
    fun bare(tab: Tab) = tab.session?.let { navOf(it).bare } == true

    internal fun refused(tab: Tab) = tab.session?.let { navOf(it).held }?.takeIf { it.refused }

    // back dismisses the choice if there's still a page behind it
    fun dismissRefusal(tab: Tab): Boolean {
        val s = tab.session ?: return false
        val nav = navOf(s)
        if (nav.shown == null || nav.held?.refused != true) return false
        nav.gate.cancel()
        stay(tab, s)
        return true
    }

    internal fun hold(tab: Tab, session: GeckoSession, byApp: Boolean, done: (GateDecision) -> Unit) {
        val nav = navOf(session)
        nav.gate.hold(blocker, byApp, failed = {
            tab.loading = false
            if (active === tab) refresher.isRefreshing = false
        }) { done(if (tab.session === session) it else GateDecision.CANCEL) }
        if (nav.empty) nav.bare = true
    }

    // franken's own loads wait here so a newer load can't race them through onLoadRequest
    private fun navigate(tab: Tab, s: GeckoSession, url: String, reload: Boolean = false) {
        fun go() = if (reload) s.reload() else s.loadUri(url)
        if (!isHttp(url)) {
            navOf(s).run { gate.cancel(); bare = false }
            return go()
        }
        hold(tab, s, byApp = true) { decision ->
            // loadUri would ask a second time for the very same page. a reload skips that callback already
            when {
                decision == GateDecision.CANCEL -> return@hold
                decision == GateDecision.OPEN_ONCE && !reload ->
                    s.load(GeckoSession.Loader().uri(url).flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE))
                else -> go()
            }
        }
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
        hold(tab, s, byApp = true) { if (it != GateDecision.CANCEL) go(s) }
    }

    internal fun makeSession(tab: Tab): GeckoSession {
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
        TabDelegates(this, tab, s).attach()
        return s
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
    internal fun setDesktop(tab: Tab, on: Boolean) {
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

    // false if android wouldn't open the share sheet. a page can ask to share more text than one intent may carry
    fun shareText(text: String, subject: String = ""): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, if (settings.cleanLinks) cleanUrl(text) else text)
            .putExtra(Intent.EXTRA_SUBJECT, subject)
        val shared = runCatching { activity.startActivity(Intent.createChooser(send, null)) }.isSuccess
        if (!shared) message = "Couldn't share this"
        return shared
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

    internal var foreground = false
        private set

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
            refused(tab) != null -> navOf(s).held?.retry()
            else -> navigate(tab, s, tab.url, reload = true)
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
            if (!v) openActive() else active?.let { t -> if (t.id !in playing) t.session?.setActive(false) }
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

    // a download leaves the page where it was. if tab.url still named the file, a trimmed, killed or restarted
    // session would load it again and offer a finished download a second time. this only runs for the tab's own
    // session, and a link on the shown page that downloads finds tab.url already matching
    internal fun settleDownloadNavigation(tab: Tab, session: GeckoSession) {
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
        appliedScale = -1
        applyTextScale()
        runtime.settings.follow(settings)
    }}
