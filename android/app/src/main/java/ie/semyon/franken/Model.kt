package ie.semyon.franken

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import java.io.File
import java.util.concurrent.Executors

class Tab(
    val id: Long,
    val private: Boolean,
    url: String = "",
    title: String = "",
) {
    var session by mutableStateOf<GeckoSession?>(null)
    // serialised GeckoSession.SessionState, used to restore lazily
    var savedState: String? = null
    // latest state from gecko. it changes on every scroll, so it only becomes json when something needs the string
    var liveState: GeckoSession.SessionState? = null
    val stateJson: String? get() = liveState?.toString() ?: savedState

    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    var progress by mutableIntStateOf(100)
    var loading by mutableStateOf(false)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var secure by mutableStateOf<Boolean?>(null)
    var certIssuer by mutableStateOf<String?>(null)
    var pinned by mutableStateOf(false)
    var group by mutableStateOf<String?>(null)
    var desktop by mutableStateOf(false)
    var thumb by mutableStateOf<ImageBitmap?>(null)
    var blocked by mutableIntStateOf(0)
    var docLang by mutableStateOf<String?>(null)
    var translated by mutableStateOf(false)
    var reader by mutableStateOf(false)
    // text size chosen in a private tab. normal tabs keep theirs per site in Store.siteText instead
    var textScale by mutableStateOf<Int?>(null)
    // opened by a link from another app: back with no history closes it and returns there, like chrome. not saved
    var fromApp = false
    // opened by an app as a custom tab: slim close-and-share bar instead of the browser's. not saved
    var custom by mutableStateOf(false)
    // when a tap last started a navigation here, so a sign-in that ends by redirecting into an app can go through
    var lastGesture = 0L
    var history by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var historyIndex by mutableIntStateOf(0)
    var lastUsed = System.currentTimeMillis()
    var scrollY = 0

    val isBlank get() = url.isBlank() || url == "about:blank"
    val host get() = hostOf(url)
}

data class Link(val url: String, val title: String, val time: Long = System.currentTimeMillis())
data class ClosedTab(val url: String, val title: String, val state: String?, val time: Long = System.currentTimeMillis())
data class Download(val name: String, val uri: String, val mime: String, val size: Long, val time: Long = System.currentTimeMillis())
data class Group(val name: String, val color: Long)

enum class AutoClose(val label: String, val days: Int, val span: String) {
    NEVER("Never", 0, ""), DAY("After a day", 1, "a day"), WEEK("After a week", 7, "a week"), MONTH("After a month", 30, "a month"),
}

enum class BlockLevel { OFF, STANDARD, STRICT }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class Skin { SOLID, GLASS }
enum class TabView { GRID, LIST, STACK }
enum class Dns(val label: String, val uri: String?) {
    OFF("Off (system DNS)", null),
    QUAD9("Quad9", "https://dns.quad9.net/dns-query"),
    MULLVAD("Mullvad", "https://dns.mullvad.net/dns-query"),
    CLOUDFLARE("Cloudflare", "https://mozilla.cloudflare-dns.com/dns-query"),
}

// noAi is the address that leaves out the engine's ai answers, null where the engine has no such switch
enum class Engine(val label: String, val template: String, val noAi: String?) {
    DDG("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://noai.duckduckgo.com/?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/do/search?q=%s", null),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/search?summary=0&q=%s"),
    ECOSIA("Ecosia", "https://www.ecosia.org/search?q=%s", null),
    KAGI("Kagi", "https://kagi.com/search?q=%s", null),
    QWANT("Qwant", "https://www.qwant.com/?q=%s", null),
    GOOGLE("Google", "https://www.google.com/search?q=%s", "https://www.google.com/search?udm=14&q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s", null),
    ;

    fun url(ai: Boolean): String = if (ai) template else noAi ?: template
}

// search keywords, like firefox's keyword search: "yt lofi" searches youtube. kept short and fixed, a site
// search is only worth having if the keyword is already in your fingers
enum class SiteSearch(val keyword: String, val label: String, val template: String) {
    YOUTUBE("yt", "YouTube", "https://www.youtube.com/results?search_query=%s"),
    WIKIPEDIA("w", "Wikipedia", "https://en.wikipedia.org/w/index.php?search=%s"),
    GITHUB("gh", "GitHub", "https://github.com/search?q=%s"),
    REDDIT("r", "Reddit", "https://www.reddit.com/search/?q=%s"),
    MAPS("maps", "OpenStreetMap", "https://www.openstreetmap.org/search?query=%s"),
    MDN("mdn", "MDN", "https://developer.mozilla.org/search?q=%s"),
    ;

    companion object {
        // "yt lofi" gives (YOUTUBE, "lofi"). a keyword alone isn't a search yet
        fun match(input: String): Pair<SiteSearch, String>? {
            val t = input.trim()
            val space = t.indexOf(' ')
            if (space <= 0) return null
            val site = entries.firstOrNull { it.keyword.equals(t.substring(0, space), ignoreCase = true) } ?: return null
            val q = t.substring(space + 1).trim()
            return if (q.isEmpty()) null else site to q
        }
    }
}

// everything that can sit in a toolbar slot
enum class BarItem(val label: String) {
    CONTEXT("Context button"), TABS("Tabs"), MENU("Menu"), BACK("Back"), FORWARD("Forward"),
    RELOAD("Reload"), SHARE("Share"), HOME("New tab"), PRIVATE("Private tab"), BURN("Burn"),
}

enum class Preset(val label: String, val left: List<BarItem>, val right: List<BarItem>) {
    MINIMAL("Minimal", emptyList(), listOf(BarItem.TABS, BarItem.MENU)),
    FRANKEN("Franken", emptyList(), listOf(BarItem.CONTEXT, BarItem.TABS, BarItem.MENU)),
    SAFARI("Safari-like", listOf(BarItem.BACK), listOf(BarItem.CONTEXT, BarItem.TABS, BarItem.MENU)),
    POWER("Power", listOf(BarItem.BACK, BarItem.FORWARD), listOf(BarItem.CONTEXT, BarItem.TABS, BarItem.MENU)),
}

const val MAX_SLOTS = 5

enum class GestureAction(val label: String) {
    NONE("Nothing"), TABS("Open tabs"), NEW_TAB("New tab"), NEW_PRIVATE("New private tab"),
    RELOAD("Reload"), CLOSE_TAB("Close tab"), MENU("Open menu"), SAVED("Open saved"),
}

enum class Gesture(val label: String, val default: GestureAction) {
    BAR_UP("Swipe up on the bar", GestureAction.TABS),
    BAR_DOWN("Swipe down on the bar", GestureAction.NONE),
    BAR_DOUBLE_TAP("Double-tap the bar", GestureAction.NONE),
    TABS_LONG("Long-press tabs button", GestureAction.NEW_TAB),
    MENU_LONG("Long-press menu button", GestureAction.NEW_PRIVATE),
}

enum class MenuItem(val label: String, val extra: Boolean = false) {
    TOGGLES("Top row toggles"), TEXT_ROW("Text size, translate, reader"),
    ADD_TO("Add page to"), FIND("Find in page"), READ_ALOUD("Read aloud"), SHARE("Share"), SITE("Website settings"),
    DOWNLOADS("Downloads"), EXTENSIONS("Extensions"), SETTINGS("Settings"),
    EXTRA_ROW("Extra row: private, brightness, ad block", true),
    PDF("Save as PDF", true), PASSWORDS("Passwords", true), BURN("Burn", true),
}

class Settings {
    var engine by mutableStateOf<Engine?>(null)
    // off by default: plain results, no ai summaries, on the engines that let you choose
    var searchAi by mutableStateOf(false)
    var barTop by mutableStateOf(false)
    var hideStatusBar by mutableStateOf(false)
    var left by mutableStateOf(Preset.FRANKEN.left)
    var right by mutableStateOf(Preset.FRANKEN.right)
    var swipeTabs by mutableStateOf(true)
    var swipeThreshold by mutableIntStateOf(48)
    var gestures by mutableStateOf(Gesture.entries.associateWith { it.default })
    var blockLevel by mutableStateOf(BlockLevel.STANDARD)
    var theme by mutableStateOf(ThemeMode.SYSTEM)
    var skin by mutableStateOf(Skin.SOLID)
    var tabView by mutableStateOf(TabView.GRID)
    var groupBySite by mutableStateOf(false)
    var swapSwipe by mutableStateOf(false)
    var textScale by mutableIntStateOf(100)
    var forceZoom by mutableStateOf(true)
    var clearOnExit by mutableStateOf(false)
    var lockPrivate by mutableStateOf(true)
    var httpsOnly by mutableStateOf(true)
    var dns by mutableStateOf(Dns.OFF)
    var mostVisited by mutableStateOf(false)
    var cleanLinks by mutableStateOf(true)
    // keyword of a CustomSearch used as the default instead of engine, see CustomEngines.kt
    var customEngine by mutableStateOf<String?>(null)
    var menuOn by mutableStateOf(MenuItem.entries.filter { !it.extra }.toSet())
    var autoClose by mutableStateOf(AutoClose.NEVER)
    var readSpeed by mutableIntStateOf(100)

    fun toJson() = JSONObject().apply {
        put("engine", engine?.name)
        put("searchAi", searchAi)
        put("barTop", barTop)
        put("hideStatusBar", hideStatusBar)
        put("left", JSONArray(left.map { it.name }))
        put("right", JSONArray(right.map { it.name }))
        put("swipeTabs", swipeTabs)
        put("swipeThreshold", swipeThreshold)
        put("gestures", JSONObject(gestures.mapKeys { it.key.name }.mapValues { it.value.name }))
        put("blockLevel", blockLevel.name)
        put("theme", theme.name)
        put("skin", skin.name)
        put("tabView", tabView.name)
        put("groupBySite", groupBySite)
        put("swapSwipe", swapSwipe)
        put("textScale", textScale)
        put("forceZoom", forceZoom)
        put("clearOnExit", clearOnExit)
        put("lockPrivate", lockPrivate)
        put("httpsOnly", httpsOnly)
        put("dns", dns.name)
        put("mostVisited", mostVisited)
        put("cleanLinks", cleanLinks)
        put("customEngine", customEngine ?: "")
        put("menuOn", JSONArray(menuOn.map { it.name }))
        put("menuKnown", JSONArray(MenuItem.entries.map { it.name }))
        put("autoClose", autoClose.name)
        put("readSpeed", readSpeed)
    }

    fun fromJson(o: JSONObject) {
        engine = o.optString("engine").let { n -> Engine.entries.find { it.name == n } }
        searchAi = o.optBoolean("searchAi", searchAi)
        barTop = o.optBoolean("barTop", barTop)
        hideStatusBar = o.optBoolean("hideStatusBar", hideStatusBar)
        o.optJSONArray("left")?.let { a -> left = a.enums<BarItem>() }
        o.optJSONArray("right")?.let { a -> right = a.enums<BarItem>() }
        swipeTabs = o.optBoolean("swipeTabs", swipeTabs)
        swipeThreshold = o.optInt("swipeThreshold", swipeThreshold)
        o.optJSONObject("gestures")?.let { g ->
            gestures = Gesture.entries.associateWith { k ->
                GestureAction.entries.find { it.name == g.optString(k.name) } ?: k.default
            }
        }
        blockLevel = enumOr(o.optString("blockLevel"), blockLevel)
        theme = enumOr(o.optString("theme"), theme)
        skin = enumOr(o.optString("skin"), skin)
        tabView = enumOr(o.optString("tabView"), tabView)
        groupBySite = o.optBoolean("groupBySite", groupBySite)
        swapSwipe = o.optBoolean("swapSwipe", swapSwipe)
        textScale = o.optInt("textScale", textScale)
        forceZoom = o.optBoolean("forceZoom", forceZoom)
        clearOnExit = o.optBoolean("clearOnExit", clearOnExit)
        lockPrivate = o.optBoolean("lockPrivate", lockPrivate)
        httpsOnly = o.optBoolean("httpsOnly", httpsOnly)
        dns = enumOr(o.optString("dns"), dns)
        mostVisited = o.optBoolean("mostVisited", mostVisited)
        cleanLinks = o.optBoolean("cleanLinks", cleanLinks)
        customEngine = o.optString("customEngine").ifBlank { null }
        // a menu item added since the menu was saved starts on, as on a fresh install. 0.2.2 and older didn't
        // save the list they knew, and read aloud is the only item added since
        val known = o.optJSONArray("menuKnown")?.enums<MenuItem>()?.toSet() ?: (MenuItem.entries - MenuItem.READ_ALOUD).toSet()
        o.optJSONArray("menuOn")?.let { a -> menuOn = a.enums<MenuItem>().toSet() + MenuItem.entries.filter { !it.extra && it !in known } }
        autoClose = enumOr(o.optString("autoClose"), autoClose)
        readSpeed = o.optInt("readSpeed", readSpeed).coerceIn(50, 300)
    }
}

inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    enumValues<E>().find { it.name == name } ?: fallback

inline fun <reified E : Enum<E>> JSONArray.enums(): List<E> =
    (0 until length()).mapNotNull { i -> enumValues<E>().find { it.name == optString(i) } }

// site permission values
const val ASK = 0
const val ALLOW = 1
const val BLOCK = 2

class Store(context: Context) {
    private val file = File(context.filesDir, "state.json")
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1L

    val settings = Settings()
    val tabs = mutableStateListOf<Tab>()
    val closed = mutableStateListOf<ClosedTab>()
    val saved = mutableStateListOf<Link>()
    val shortcuts = mutableStateListOf<Link>()
    val searches = mutableStateListOf<CustomSearch>()
    val history = mutableStateListOf<Link>()
    val downloads = mutableStateListOf<Download>()
    val groups = mutableStateListOf<Group>()
    // host -> permission name -> ASK/ALLOW/BLOCK
    val sitePerms = mutableStateMapOf<String, Map<String, Int>>()
    val darkSites = mutableStateListOf<String>()
    // remembered per site from normal tabs: desktop mode, and text size where it differs from the default
    val desktopSites = mutableStateListOf<String>()
    val siteText = mutableStateMapOf<String, Int>()
    var firstRun by mutableStateOf(true)

    fun newId() = nextId++

    fun load() {
        if (!file.exists()) return
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        firstRun = false
        o.optJSONObject("settings")?.let { settings.fromJson(it) }
        o.optJSONArray("tabs")?.forEachObj { t ->
            tabs += Tab(newId(), false, t.optString("url"), t.optString("title")).apply {
                pinned = t.optBoolean("pinned")
                group = t.optString("group").ifBlank { null }
                savedState = t.optString("state").ifBlank { null }
                lastUsed = t.optLong("lastUsed", lastUsed)
            }
        }
        o.optJSONArray("closed")?.forEachObj {
            closed += ClosedTab(it.optString("url"), it.optString("title"), it.optString("state").ifBlank { null }, it.optLong("time"))
        }
        o.optJSONArray("saved")?.forEachObj { saved += it.link() }
        o.optJSONArray("shortcuts")?.forEachObj { shortcuts += it.link() }
        o.optJSONArray("searches")?.let { searches += it.customSearches() }
        o.optJSONArray("history")?.forEachObj { history += it.link() }
        o.optJSONArray("downloads")?.forEachObj {
            downloads += Download(it.optString("name"), it.optString("uri"), it.optString("mime"), it.optLong("size"), it.optLong("time"))
        }
        o.optJSONArray("groups")?.forEachObj { groups += Group(it.optString("name"), it.optLong("color")) }
        o.optJSONObject("sitePerms")?.let { p ->
            p.keys().forEach { host ->
                val m = p.getJSONObject(host)
                sitePerms[host] = m.keys().asSequence().associateWith { m.getInt(it) }
            }
        }
        o.optJSONArray("darkSites")?.let { a -> (0 until a.length()).forEach { darkSites += a.getString(it) } }
        o.optJSONArray("desktopSites")?.let { a -> (0 until a.length()).forEach { desktopSites += a.getString(it) } }
        o.optJSONObject("siteText")?.let { t -> t.keys().forEach { h -> siteText[h] = t.getInt(h) } }
    }

    fun exportJson(includeTabs: Boolean = true): JSONObject = JSONObject().apply {
        put("version", 1)
        put("settings", settings.toJson())
        if (includeTabs) {
            put("tabs", JSONArray(tabs.filter { !it.private && !it.isBlank }.map { t ->
                JSONObject().put("url", t.url).put("title", t.title).put("pinned", t.pinned)
                    .put("group", t.group ?: "").put("state", t.stateJson ?: "").put("lastUsed", t.lastUsed)
            }))
            put("closed", JSONArray(closed.take(50).map {
                JSONObject().put("url", it.url).put("title", it.title).put("state", it.state ?: "").put("time", it.time)
            }))
            put("history", JSONArray(history.take(1000).map { it.json() }))
            put("downloads", JSONArray(downloads.map {
                JSONObject().put("name", it.name).put("uri", it.uri).put("mime", it.mime).put("size", it.size).put("time", it.time)
            }))
        }
        put("saved", JSONArray(saved.map { it.json() }))
        put("shortcuts", JSONArray(shortcuts.map { it.json() }))
        put("searches", JSONArray(searches.map { it.json() }))
        put("groups", JSONArray(groups.map { JSONObject().put("name", it.name).put("color", it.color) }))
        put("sitePerms", JSONObject().apply { sitePerms.forEach { (h, m) -> put(h, JSONObject(m)) } })
        put("darkSites", JSONArray(darkSites.toList()))
        put("desktopSites", JSONArray(desktopSites.toList()))
        put("siteText", JSONObject(siteText.toMap()))
    }

    // every host with something remembered, for the site settings list
    fun customisedSites(): List<String> =
        (sitePerms.keys + darkSites + desktopSites + siteText.keys).filter { it.isNotBlank() }.distinct().sorted()

    fun forgetSite(host: String) {
        sitePerms.remove(host)
        darkSites.remove(host)
        desktopSites.remove(host)
        siteText.remove(host)
        save()
    }

    // import only takes layout, settings, shortcuts and saved links, never tabs or history
    fun importJson(o: JSONObject) {
        o.optJSONObject("settings")?.let { settings.fromJson(it) }
        o.optJSONArray("shortcuts")?.let { a -> shortcuts.clear(); a.forEachObj { shortcuts += it.link() } }
        o.optJSONArray("saved")?.let { a -> saved.clear(); a.forEachObj { saved += it.link() } }
        o.optJSONArray("searches")?.let { a -> searches.clear(); searches += a.customSearches() }
        o.optJSONArray("groups")?.let { a -> groups.clear(); a.forEachObj { groups += Group(it.optString("name"), it.optLong("color")) } }
        save()
    }

    // gecko reports session state on nearly every scroll, so serialise off the main thread from a read-only
    // snapshot of the compose state, taken on main so it is consistent
    private val saveTask = Runnable {
        val snap = Snapshot.takeSnapshot()
        io.execute {
            try {
                val t0 = android.os.SystemClock.uptimeMillis()
                val text = snap.enter { exportJson().toString() }
                val tmp = File(file.path + ".tmp")
                tmp.writeText(text)
                tmp.renameTo(file)
                Perf.mark("store_save", "${android.os.SystemClock.uptimeMillis() - t0} ${text.length}")
            } finally {
                snap.dispose()
            }
        }
    }

    fun save() {
        main.removeCallbacks(saveTask)
        main.postDelayed(saveTask, 1500)
    }

    /** writes now, for when the app is about to be frozen or killed */
    fun flush() {
        main.removeCallbacks(saveTask)
        saveTask.run()
    }

    fun addHistory(url: String, title: String) {
        if (url.isBlank() || url.startsWith("about:")) return
        history.removeAll { it.url == url }
        history.add(0, Link(url, title))
        if (history.size > 1000) history.removeRange(1000, history.size)
        save()
    }

    fun wipeHistory() {
        history.clear()
        closed.clear()
        save()
    }
}

fun JSONArray.forEachObj(f: (JSONObject) -> Unit) {
    for (i in 0 until length()) optJSONObject(i)?.let(f)
}

fun JSONObject.link() = Link(optString("url"), optString("title"), optLong("time"))
fun Link.json(): JSONObject = JSONObject().put("url", url).put("title", title).put("time", time)

fun hostOf(url: String): String =
    runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("").removePrefix("www.")
