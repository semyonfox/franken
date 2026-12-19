package ie.semyon.franken

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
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
class PendingPrompt(val prompt: PromptDelegate.BasePrompt, val result: GeckoResult<PromptResponse>) {
    private var settled = false
    fun done(r: PromptResponse) { if (!settled) { settled = true; result.complete(r) } }
    fun dismiss() { if (!settled) { settled = true; result.complete(prompt.dismiss()) } }
}

// background tabs that keep a live gecko session, see trimSessions
const val KEEP_SESSIONS = 3

class PermissionAsk(val host: String, val key: String, val label: String, val onAnswer: (allow: Boolean, remember: Boolean) -> Unit)

class InstallAsk(val ext: WebExtension, val permissions: List<String>, val origins: List<String>, val onAnswer: (Boolean) -> Unit)

class ContextAsk(val tab: Tab, val element: ContentDelegate.ContextElement)

class Undo(val tab: Tab, val index: Int, val wasActive: Boolean)

class Browser(
    val activity: MainActivity,
    val runtime: GeckoRuntime,
    val store: Store,
    val blocker: Blocker,
) {
    val view: GeckoView = GeckoView(activity)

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
    private val settings get() = store.settings

    var active by mutableStateOf<Tab?>(null)
        private set
    var fullscreen by mutableStateOf(false)
    var videoFullscreen: MediaSession.ElementMetadata? = null
    var prompt by mutableStateOf<PendingPrompt?>(null)
    var permissionAsk by mutableStateOf<PermissionAsk?>(null)
    var installAsk by mutableStateOf<InstallAsk?>(null)
    var contextAsk by mutableStateOf<ContextAsk?>(null)
    var undo by mutableStateOf<Undo?>(null)
    var message by mutableStateOf<String?>(null)
    var scrollingDown by mutableStateOf(false)
    var siteTrusted by mutableStateOf(false)
    var popupSession by mutableStateOf<GeckoSession?>(null)
    // overlay and editing state for the screen, here so it outlives recomposition and tools can reach it
    val ui = Ui()
    val extensions = mutableStateListOf<WebExtension>()
    val extensionActions = HashMap<String, WebExtension.Action>()
    private val playing = HashSet<Long>()
    // made on first use, most people never start read aloud
    var speech by mutableStateOf<ReadAloud?>(null)
        private set

    fun readAloud(tab: Tab) {
        if (tab.isBlank) return
        if (settings.blockLevel == BlockLevel.OFF) { message = "Read aloud needs ad blocking on"; return }
        (speech ?: ReadAloud(this).also { speech = it }).start(tab)
    }

    // ---- tabs -------------------------------------------------------------

    fun tabsIn(private: Boolean) = store.tabs.filter { it.private == private }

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

    fun select(tab: Tab) {
        val prev = active
        if (prev === tab) return
        Perf.mark("tab_select", "${tab.id} ${if (tab.session != null) "live" else "cold"}")
        prev?.session?.let { s ->
            if (prev.id !in playing) s.setActive(false)
            s.finder.clear()
            runtime.webExtensionController.setTabActive(s, false)
        }
        active = tab
        tab.lastUsed = System.currentTimeMillis()
        applyTextScale()
        if (!tab.isBlank) ensureSession(tab).setActive(true)
        tab.session?.let { runtime.webExtensionController.setTabActive(it, true) }
        activity.onActiveTabChanged()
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
                t.session?.close()
                t.session = null
                MediaService.stop(activity.applicationContext, t.id)
            }
    }

    fun close(tab: Tab, remember: Boolean = true) {
        val index = store.tabs.indexOf(tab)
        if (index < 0) return
        val wasActive = active === tab
        if (remember && !tab.private && !tab.isBlank) {
            store.closed.add(0, ClosedTab(tab.url, tab.title, tab.stateJson))
            if (store.closed.size > 50) store.closed.removeAt(store.closed.lastIndex)
        }
        store.tabs.removeAt(index)
        tab.session?.close()
        tab.session = null
        playing.remove(tab.id)
        MediaService.stop(activity.applicationContext, tab.id)
        speech?.let { if (it.tab === tab) it.stop() }
        if (wasActive) {
            val same = tabsIn(tab.private)
            val next = same.minByOrNull { kotlin.math.abs(store.tabs.indexOf(it) - index) }
                ?: tabsIn(false).maxByOrNull { it.lastUsed }
            active = null
            select(next ?: newTab(private = false, select = false))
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
        store.closed.removeAll { it.url == u.tab.url && it.state == state }
        store.tabs.add(u.index.coerceAtMost(store.tabs.size), u.tab)
        if (u.wasActive) select(u.tab)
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
        val tab = Tab(store.newId(), false, c.url, c.title).apply { savedState = c.state }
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
        val existing = store.saved.find { it.url == tab.url }
        if (existing != null) store.saved.remove(existing) else store.saved.add(0, Link(tab.url, tab.title.ifBlank { tab.host }))
        store.save()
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
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(t) &&
            (t.startsWith("http") || t.startsWith("about:") || t.startsWith("file:") || t.startsWith("data:") || t.startsWith("view-source:"))
        if (hasScheme) return t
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
        val want = host in store.desktopSites
        if (want || (!tab.isBlank && host != tab.host)) setDesktop(tab, want)
        tab.url = url
        tab.savedState = null
        tab.liveState = null
        val s = ensureSession(tab, restore = false)
        s.loadUri(url)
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
        val live = tab.liveState
        val state = tab.savedState
        if (restore) {
            if (live != null) {
                s.restoreState(live)
            } else if (state != null) {
                // gecko snapshots session state a moment after a page loads, so a tab saved in that window has the
                // new url but the old history. the url wins then, losing that one back step beats reopening the old page
                val st = runCatching { GeckoSession.SessionState.fromString(state) }.getOrNull()
                val current = st?.takeIf { it.isNotEmpty() }?.let { it.getOrNull(it.currentIndex)?.uri }
                if (st != null && (current == tab.url || tab.isBlank)) s.restoreState(st)
                else if (!tab.isBlank) s.loadUri(tab.url)
            } else if (!tab.isBlank) {
                s.loadUri(tab.url)
            }
        }
        return s
    }

    private fun makeSession(tab: Tab): GeckoSession {
        val s = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(tab.private)
                .useTrackingProtection(true)
                .suspendMediaWhenInactive(false)
                .userAgentMode(if (tab.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (tab.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build(),
        )
        wire(tab, s)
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
        tab.session?.reload()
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

    fun translate(tab: Tab) {
        val t = tab.session?.sessionTranslation ?: run { message = "Translation isn't available on this page"; return }
        if (tab.translated) {
            t.restoreOriginalPage()
            return
        }
        val from = tab.docLang ?: run { message = "Couldn't detect the page language yet"; return }
        val to = Locale.getDefault().language
        if (from.startsWith(to)) { message = "This page is already in your language"; return }
        message = "Translating, the first time downloads a language model"
        t.translate(from, to, TranslationsController.SessionTranslation.TranslationOptions.Builder().downloadModel(true).build())
            .accept({}, { message = "Translation failed: ${it?.message}" })
    }

    fun toggleDark(tab: Tab) {
        val host = tab.host
        if (host.isBlank()) return
        val on = host !in store.darkSites
        if (on) store.darkSites += host else store.darkSites.remove(host)
        blocker.setDark(on)
        store.save()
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
            tab.session?.reload()
        }
    }

    fun clearSiteData(host: String) {
        runtime.storageController.clearDataFromBaseDomain(host, StorageController.ClearFlags.ALL)
        message = "Cleared cookies and data for $host"
    }

    fun burn() {
        speech?.stop()
        store.tabs.toList().forEach { it.session?.close() }
        store.tabs.clear()
        store.wipeHistory()
        runtime.storageController.clearData(StorageController.ClearFlags.ALL)
        active = null
        select(newTab(private = false, select = false))
        message = "Burned: tabs, history, cookies and site data are gone"
    }

    fun savePdf(tab: Tab) {
        val s = tab.session ?: return
        message = "Saving PDF"
        s.saveAsPdf().accept({ stream ->
            if (stream == null) return@accept
            val name = (tab.title.ifBlank { tab.host }).replace(Regex("[^A-Za-z0-9 ._-]"), "").take(60).ifBlank { "page" } + ".pdf"
            io.execute {
                val uri = writeDownload(name, "application/pdf") { out -> stream.use { it.copyTo(out) } }
                main.post { onDownloaded(name, uri, "application/pdf") }
            }
        }, { message = "Couldn't save PDF: ${it?.message}" })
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

    fun onBackground() {
        store.tabs.forEach { t -> if (t.id !in playing) t.session?.setActive(false) }
        store.flush()
    }

    fun reload(tab: Tab) {
        val s = tab.session
        if (s != null) s.reload() else if (!tab.isBlank) ensureSession(tab).setActive(active === tab)
    }

    fun onForeground() {
        if (!covered) active?.session?.setActive(true)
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

    private fun writeDownload(name: String, mime: String, write: (java.io.OutputStream) -> Unit): Uri {
        val ctx = activity.applicationContext
        return if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            ctx.contentResolver.openOutputStream(uri)!!.use(write)
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            ctx.contentResolver.update(uri, values, null, null)
            uri
        } else {
            val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
            val f = File(dir, name)
            f.outputStream().use(write)
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        }
    }

    private fun onDownloaded(name: String, uri: Uri, mime: String) {
        val size = runCatching {
            activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: 0L
        store.downloads.add(0, Download(name, uri.toString(), mime, size))
        store.save()
        message = "Downloaded $name"
    }

    fun download(response: WebResponse) {
        val cd = response.headers["Content-Disposition"] ?: response.headers["content-disposition"]
        val type = (response.headers["Content-Type"] ?: response.headers["content-type"])?.substringBefore(';')?.trim()
        val name = URLUtil.guessFileName(response.uri, cd, type)
        val mime = type ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "")) ?: "application/octet-stream"
        if (mime == "application/x-xpinstall" || name.endsWith(".xpi")) {
            response.body?.close()
            return installFromUrl(response.uri)
        }
        val body = response.body ?: return
        message = "Downloading $name"
        io.execute {
            runCatching {
                val uri = writeDownload(name, mime) { out -> body.use { it.copyTo(out) } }
                main.post { onDownloaded(name, uri, mime) }
            }.onFailure { main.post { message = "Download failed: ${it.message}" } }
        }
    }

    fun downloadUrl(url: String, private: Boolean) {
        if (url.startsWith("data:")) return saveDataUri(url)
        // a private tab's download goes out with the private cookie jar, never the normal one
        val flags = if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        executor.fetch(WebRequest(url), flags).accept({ r -> r?.let { download(it) } }, { message = "Download failed: ${it?.message}" })
    }

    // inline images, data:image/png;base64,... are decoded here since there's nothing to fetch
    private fun saveDataUri(url: String) {
        val head = url.substringAfter("data:").substringBefore(',')
        val mime = head.substringBefore(';').ifBlank { "application/octet-stream" }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        val name = "image-${System.currentTimeMillis() / 1000}.$ext"
        val payload = url.substringAfter(',')
        io.execute {
            runCatching {
                val bytes = if (head.endsWith(";base64")) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                    else Uri.decode(payload).toByteArray()
                val uri = writeDownload(name, mime) { it.write(bytes) }
                main.post { onDownloaded(name, uri, mime) }
            }.onFailure { main.post { message = "Download failed: ${it.message}" } }
        }
    }

    fun openDownload(d: Download) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(d.uri), d.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { activity.startActivity(i) } catch (e: ActivityNotFoundException) { message = "No app can open ${d.name}" }
    }

    fun deleteDownload(d: Download) {
        runCatching { activity.contentResolver.delete(Uri.parse(d.uri), null, null) }
        store.downloads.remove(d)
        store.save()
    }

    // ---- runtime settings ----------------------------------------------------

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
                val s = makeSession(tab)
                tab.session = s
                store.tabs += tab
                popupSession = null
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

    val extensionPrompt = object : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            val r = GeckoResult<WebExtension.PermissionPromptResponse>()
            installAsk?.onAnswer?.invoke(false)
            installAsk = InstallAsk(extension, permissions.toList(), origins.toList()) { ok ->
                installAsk = null
                r.complete(WebExtension.PermissionPromptResponse(ok, false, false))
                if (ok) main.postDelayed({ refreshExtensions() }, 800)
            }
            return r
        }
    }

    // ---- delegates ------------------------------------------------------------

    private fun wire(tab: Tab, s: GeckoSession) {
        s.contentDelegate = object : ContentDelegate {
            override fun onFirstComposite(session: GeckoSession) = Perf.mark("first_composite", tab.id)

            override fun onFirstContentfulPaint(session: GeckoSession) = Perf.mark("page_fcp", tab.id)

            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title.orEmpty()
            }

            override fun onCloseRequest(session: GeckoSession) = close(tab, remember = false)

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                fullscreen = fullScreen
                activity.setFullscreen(fullScreen)
                if (!fullScreen) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: ContentDelegate.ContextElement) {
                if (element.linkUri != null || element.srcUri != null) contextAsk = ContextAsk(tab, element)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) = download(response)

            override fun onCrash(session: GeckoSession) {
                tab.session?.close()
                tab.session = null
                playing -= tab.id
                MediaService.stop(activity.applicationContext, tab.id)
                message = "The page crashed. Tap reload."
            }

            override fun onKill(session: GeckoSession) {
                tab.session = null
                playing -= tab.id
                MediaService.stop(activity.applicationContext, tab.id)
                // the system killed the content process, bring the visible tab straight back
                if (active === tab) ensureSession(tab).setActive(true)
            }

            override fun onShowDynamicToolbar(session: GeckoSession) {
                scrollingDown = false
            }
        }

        s.progressDelegate = object : ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                Perf.mark("page_start", "${tab.id} $url")
                tab.loading = true
                tab.progress = 5
                tab.blocked = 0
                tab.translated = false
                tab.reader = false
                scrollingDown = false
                tab.scrollY = 0
                if (active === tab) refresher.isRefreshing = false
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                Perf.mark("page_stop", "${tab.id} $success")
                tab.loading = false
                tab.progress = 100
                if (active === tab) {
                    refreshBlocked()
                    if (tab.host in store.darkSites) blocker.setDark(true)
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
                if (!tab.private) {
                    tab.liveState = state
                    store.save()
                }
            }
        }

        s.navigationDelegate = object : NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                tab.url = url.orEmpty()
                if (active === tab) {
                    applyTextScale()
                    activity.onActiveTabChanged()
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canForward = canGoForward }

            override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val uri = request.uri
                val scheme = uri.substringBefore(':').lowercase()
                if (request.hasUserGesture) tab.lastGesture = System.currentTimeMillis()
                // a link into a site remembered as desktop (or out of one) has to load again with the other user agent,
                // gecko has already picked one for this request. a cross-site form post into such a site would arrive
                // as a plain get, which is rare enough to live with
                val host = hostOf(uri)
                if ((scheme == "http" || scheme == "https") && host.isNotBlank() && host != tab.host) {
                    val want = host in store.desktopSites
                    if (want != tab.desktop) {
                        setDesktop(tab, want)
                        main.post { session.loadUri(uri) }
                        return GeckoResult.deny()
                    }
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
                t.desktop = hostOf(uri) in store.desktopSites
                val ns = makeSession(t)
                t.session = ns
                store.tabs.add(store.tabs.indexOf(tab) + 1, t)
                main.post { select(t) }
                return GeckoResult.fromValue(ns)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                tab.loading = false
                return GeckoResult.fromValue(errorPage(uri.orEmpty(), error, tab.private))
            }
        }

        s.historyDelegate = object : HistoryDelegate {
            override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> {
                if (tab.private || flags and HistoryDelegate.VISIT_TOP_LEVEL == 0) return GeckoResult.fromValue(false)
                store.addHistory(url, tab.title)
                return GeckoResult.fromValue(true)
            }

            override fun onHistoryStateChange(session: GeckoSession, list: HistoryDelegate.HistoryList) {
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
                playing += tab.id
                // two voices at once is never what anyone wants
                speech?.let { if (it.playing) it.pause() }
                MediaService.play(ctx, tab.id, tab.private, GeckoControls(mediaSession), true)
            }
            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                playing -= tab.id
                if (MediaService.owner == tab.id) MediaService.play(ctx, tab.id, tab.private, GeckoControls(mediaSession), false)
            }
            override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) {
                MediaService.metadata(ctx, tab.id, meta)
            }
            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                playing -= tab.id
                MediaService.stop(ctx, tab.id)
            }
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                playing -= tab.id
                MediaService.stop(ctx, tab.id)
            }
            override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
                videoFullscreen = if (enabled) meta else null
                // a landscape video turns the screen sideways like other browsers, a portrait one is left alone
                activity.requestedOrientation = if (enabled && meta != null && meta.width > meta.height)
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }

        s.translationsSessionDelegate = object : TranslationsController.SessionTranslation.Delegate {
            override fun onTranslationStateChange(session: GeckoSession, state: TranslationsController.SessionTranslation.TranslationState?) {
                state ?: return
                state.detectedLanguages?.docLangTag?.let { tab.docLang = it }
                tab.translated = state.requestedTranslationPair != null
                state.error?.let { message = "Translation error: $it" }
            }
        }

        // window.print() and print buttons on pages open android's print dialog, which can also save a pdf
        s.printDelegate = object : GeckoSession.PrintDelegate {
            override fun onPrintWithStatus(pdf: java.io.InputStream): GeckoResult<Boolean> {
                val done = GeckoResult<Boolean>()
                val pm = activity.getSystemService(android.print.PrintManager::class.java)
                pm.print(tab.title.ifBlank { tab.host }, org.mozilla.geckoview.GeckoViewPrintDocumentAdapter(pdf, activity, done), null)
                return done
            }
        }
        s.permissionDelegate = permissions(tab)
        s.promptDelegate = prompts
        s.contentBlockingDelegate = object : ContentBlocking.Delegate {}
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
            activity.requestAndroidPermissions(list) { ok -> if (ok) callback.grant() else callback.reject() }
        }

        override fun onContentPermissionRequest(session: GeckoSession, perm: PermissionDelegate.ContentPermission): GeckoResult<Int> {
            val host = hostOf(perm.uri)
            val (key, label) = when (perm.permission) {
                PermissionDelegate.PERMISSION_GEOLOCATION -> "location" to "know your location"
                PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> {
                    // private tabs never get to notify, like firefox: a notification would outlive the tab
                    if (tab.private) return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
                    return ask(host, "notify", "send you notifications", false).then { v ->
                        val r = GeckoResult<Int>()
                        if (v == PermissionDelegate.ContentPermission.VALUE_ALLOW && android.os.Build.VERSION.SDK_INT >= 33) {
                            activity.requestAndroidPermissions(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) { ok ->
                                r.complete(if (ok) v else PermissionDelegate.ContentPermission.VALUE_DENY)
                            }
                        } else r.complete(v)
                        r
                    }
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
            return ask(host, key, label, tab.private)
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out PermissionDelegate.MediaSource>?,
            audio: Array<out PermissionDelegate.MediaSource>?,
            callback: PermissionDelegate.MediaCallback,
        ) {
            val host = hostOf(uri)
            val what = listOfNotNull(if (video != null) "camera" else null, if (audio != null) "microphone" else null).joinToString(" and ")
            ask(host, if (video != null) "camera" else "microphone", "use your $what", tab.private).accept { v ->
                if (v == PermissionDelegate.ContentPermission.VALUE_ALLOW) callback.grant(video?.firstOrNull(), audio?.firstOrNull())
                else callback.reject()
            }
        }
    }

    private fun ask(host: String, key: String, label: String, private: Boolean): GeckoResult<Int> {
        when (store.sitePerms[host]?.get(key)) {
            ALLOW -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
            BLOCK -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
        }
        val r = GeckoResult<Int>()
        permissionAsk?.onAnswer?.invoke(false, false)
        permissionAsk = PermissionAsk(host, key, label) { allow, remember ->
            permissionAsk = null
            if (remember && !private) setSitePerm(host, key, if (allow) ALLOW else BLOCK)
            r.complete(if (allow) PermissionDelegate.ContentPermission.VALUE_ALLOW else PermissionDelegate.ContentPermission.VALUE_DENY)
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
        private fun <T : PromptDelegate.BasePrompt> show(p: T): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            prompt?.dismiss()
            prompt = PendingPrompt(p, r)
            return r
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = show(prompt)
        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = show(prompt)
        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = show(prompt)
        override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = show(prompt)
        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = show(prompt)
        override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = show(prompt)
        override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = show(prompt)
        override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = show(prompt)
        override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = show(prompt)

        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            val multiple = prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE
            activity.pickFiles(prompt.mimeTypes?.toList().orEmpty(), multiple) { uris ->
                r.complete(
                    when {
                        uris.isEmpty() -> prompt.dismiss()
                        multiple -> prompt.confirm(activity, uris.toTypedArray())
                        else -> prompt.confirm(activity, uris.first())
                    },
                )
            }
            return r
        }

        override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> {
            // gecko already lets popups with a user gesture through, this only sees the rest
            message = "Blocked a pop-up"
            return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
        }

        override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
            shareText(prompt.uri ?: prompt.text ?: "", prompt.title ?: "")
            return GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.SUCCESS))
        }
    }
}

private class GeckoControls(private val m: MediaSession) : MediaControls {
    override fun play() = m.play()
    override fun pause() = m.pause()
    override fun stop() = m.stop()
}
