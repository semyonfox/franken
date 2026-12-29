package ie.semyon.franken

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession

class Tab(
    val id: Long,
    val private: Boolean,
    url: String = "",
    title: String = "",
) {
    var session by mutableStateOf<GeckoSession?>(null)
    var uploadDir: File? = null
    // serialised GeckoSession.SessionState, used to restore lazily
    var savedState: String? = null
    // latest state from gecko. it changes on every scroll, so it only becomes json when something needs the string
    var liveState: GeckoSession.SessionState? = null
    val stateJson: String? get() = if (private) null else liveState?.toString() ?: savedState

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
    // the page's web app manifest, set and cleared by Browser. not saved
    var webAppManifest by mutableStateOf<JSONObject?>(null)
    // gecko offers a translation when the page isn't in the phone's language and no never setting applies
    var offerTranslate by mutableStateOf(false)
    // bytes still to download for this language pair, 0 once the models are on the phone
    var translateSize by mutableStateOf<Long?>(null)
    var reader by mutableStateOf(false)
    // text size chosen in a private tab. normal tabs keep theirs per site in Store.siteText instead
    var textScale by mutableStateOf<Int?>(null)
    var privateDark by mutableStateOf(false)
    // opened by a link from another app: back with no history closes it and returns there, like chrome. not saved
    var fromApp = false
    // opened by an app as a custom tab: slim close-and-share bar instead of the browser's. not saved
    var custom by mutableStateOf(false)
    // when a tap last started a navigation here, so a sign-in that ends by redirecting into an app can go through
    var lastGesture = 0L
    // the tab whose page opened this one with window.open, so closing it (a pay or sign-in popup finishing) goes
    // back there. not saved
    var openerId: Long? = null
    var history by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var historyIndex by mutableIntStateOf(0)
    var lastUsed = System.currentTimeMillis()
    var scrollY = 0

    val isBlank get() = url.isBlank() || url == "about:blank"
    val host get() = hostOf(url)
}

data class Link(val url: String, val title: String, val time: Long = System.currentTimeMillis())
data class ClosedTab(val url: String, val title: String, val state: String?, val group: String? = null, val time: Long = System.currentTimeMillis())
data class Download(
    val name: String,
    val uri: String,
    val mime: String,
    val size: Long,
    val time: Long = System.currentTimeMillis(),
    val source: String = "",
    val folder: String = "",
    val anonymous: Boolean = false,
) {
    val extension get() = name.substringAfterLast('.', "").lowercase()
}
// contextId is the group's gecko container and stays the same when the group is renamed. groups from before it was
// saved keep "group:<name>", where their cookies already are
data class Group(val name: String, val color: Long, val contextId: String = "container:" + UUID.randomUUID())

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
    ADD_TO("Add page to"), FIND("Find in page"), READ_ALOUD("Read aloud"), SHARE("Share"), OPEN_APP("Open in app"), SITE("Website settings"),
    HISTORY("History"), DOWNLOADS("Files"), EXTENSIONS("Extensions"), SETTINGS("Settings"),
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
    var mostVisited by mutableStateOf(true)
    var recentTabs by mutableStateOf(true)
    var cleanLinks by mutableStateOf(true)
    // keyword of a CustomSearch used as the default instead of engine, see CustomEngines.kt
    var customEngine by mutableStateOf<String?>(null)
    var menuOn by mutableStateOf(MenuItem.entries.filter { !it.extra }.toSet())
    var autoClose by mutableStateOf(AutoClose.NEVER)
    var readSpeed by mutableIntStateOf(100)
    // the set-as-default banner: app opens so far, when it may show again after "not now", and "don't ask again"
    var opens by mutableIntStateOf(0)
    var defaultAskAt by mutableStateOf(0L)
    var defaultNever by mutableStateOf(false)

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
        put("recentTabs", recentTabs)
        put("cleanLinks", cleanLinks)
        put("customEngine", customEngine ?: "")
        put("menuOn", JSONArray(menuOn.map { it.name }))
        put("menuKnown", JSONArray(MenuItem.entries.map { it.name }))
        put("autoClose", autoClose.name)
        put("readSpeed", readSpeed)
        put("opens", opens)
        put("defaultAskAt", defaultAskAt)
        put("defaultNever", defaultNever)
    }

    fun fromJson(o: JSONObject) {
        engine = o.optString("engine").let { n -> Engine.entries.find { it.name == n } }
        searchAi = o.optBoolean("searchAi", searchAi)
        barTop = o.optBoolean("barTop", barTop)
        hideStatusBar = o.optBoolean("hideStatusBar", hideStatusBar)
        o.optJSONArray("left")?.let { a -> left = a.enums<BarItem>() }
        o.optJSONArray("right")?.let { a -> right = a.enums<BarItem>() }
        swipeTabs = o.optBoolean("swipeTabs", swipeTabs)
        swipeThreshold = o.optInt("swipeThreshold", swipeThreshold).coerceIn(24, 120)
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
        textScale = o.optInt("textScale", textScale).coerceIn(50, 300)
        forceZoom = o.optBoolean("forceZoom", forceZoom)
        clearOnExit = o.optBoolean("clearOnExit", clearOnExit)
        lockPrivate = o.optBoolean("lockPrivate", lockPrivate)
        httpsOnly = o.optBoolean("httpsOnly", httpsOnly)
        dns = enumOr(o.optString("dns"), dns)
        mostVisited = o.optBoolean("mostVisited", mostVisited)
        recentTabs = o.optBoolean("recentTabs", recentTabs)
        cleanLinks = o.optBoolean("cleanLinks", cleanLinks)
        customEngine = o.text("customEngine").ifBlank { null }
        // a menu item added since the menu was saved starts on, as on a fresh install. 0.2.2 and older didn't
        // save the list they knew, so the items added since are named here
        val known = o.optJSONArray("menuKnown")?.enums<MenuItem>()?.toSet()
            ?: (MenuItem.entries - setOf(MenuItem.READ_ALOUD, MenuItem.HISTORY, MenuItem.OPEN_APP)).toSet()
        o.optJSONArray("menuOn")?.let { a -> menuOn = a.enums<MenuItem>().toSet() + MenuItem.entries.filter { !it.extra && it !in known } }
        autoClose = enumOr(o.optString("autoClose"), autoClose)
        readSpeed = o.optInt("readSpeed", readSpeed).coerceIn(50, 300)
        opens = o.optInt("opens", opens)
        defaultAskAt = o.optLong("defaultAskAt", defaultAskAt)
        defaultNever = o.optBoolean("defaultNever", defaultNever)
    }
}

// the settings that are missing from o, or that fromJson(o) couldn't take as they were
private fun Settings.lostFrom(o: JSONObject): List<String> {
    val read = toJson()
    // toJson leaves engine out until one is chosen
    return (read.keys().asSequence().toSet() + "engine").filter { o.isNull(it) || !sameSetting(o.opt(it), read.opt(it)) }
}

// fromJson adds new menu items and gestures to an older list, so only what was saved has to be there
private fun sameSetting(saved: Any?, read: Any?): Boolean = when (saved) {
    is JSONArray -> read is JSONArray && read.texts().containsAll(saved.texts())
    is JSONObject -> read is JSONObject && saved.keys().asSequence().all { saved.opt(it) == read.opt(it) }
    else -> saved.toString() == read.toString()
}

private fun JSONArray.texts() = List(length()) { opt(it).toString() }

inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    enumValues<E>().find { it.name == name } ?: fallback

inline fun <reified E : Enum<E>> JSONArray.enums(): List<E> =
    (0 until length()).mapNotNull { i -> enumValues<E>().find { it.name == optString(i) } }

// site permission values
const val ASK = 0
const val ALLOW = 1
const val BLOCK = 2

private const val SAVE_FAILED = "Couldn’t save your latest changes. Free up some space, or they may be undone after a restart"
private const val UNREADABLE = "Franken couldn’t read its saved settings, tabs and bookmarks. Tap OK to start fresh and replace them. " +
    "To try reading them again first, don’t tap OK. Force stop Franken in Android’s settings, then open it."
private const val DAMAGED = "Some of Franken’s saved data was damaged. What could be recovered is loaded. Tap OK to carry on with that and " +
    "replace the damaged data. To try reading it again first, don’t tap OK. Force stop Franken in Android’s settings, then open it."
private const val LOST_COLOR = 0xFF808080
// 2 saves the container id with every group and grouped tab. 1 is 0.2.15 and older, where the name decided it
private const val STATE_VERSION = 2
// what clearing history leaves alone in a damaged state.json
private val KEPT_BY_CLEAR =
    listOf("version", "settings", "saved", "shortcuts", "searches", "groups", "darkSites", "desktopSites", "siteText", "sitePerms")

class Store(context: Context) {
    private val file = File(context.filesDir, "state.json")
    // what exportJson() returns, for when state.json can't be read. it never holds tabs, history, downloads or
    // permission grants, so recovering from it can't bring back anything the user cleared
    private val copyFile = File(context.filesDir, "state-copy.json")
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1L

    val settings = Settings()
    val tabs = mutableStateListOf<Tab>()
    // ids of tabs with media running
    val playing = HashSet<Long>()
    val closed = mutableStateListOf<ClosedTab>()
    val saved = mutableStateListOf<Link>()
    val offline by lazy { OfflinePages(context.filesDir) }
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
    // damaged saved data or a failed save, in words for the user. whoever shows it sets it back to null, and for damaged
    // data that is also the user's go-ahead to replace the file
    var notice by mutableStateOf<String?>(null)
    // set when state.json couldn't be read in full, so nothing is written over it before the notice is closed
    private var holdSaves = false
    // KEPT_BY_CLEAR as it was read, damage included, while saves are held. null when state.json wasn't readable at all
    private var damagedState: JSONObject? = null

    fun newId() = nextId++

    fun load() {
        val state = read(file)
        val copy by lazy { read(copyFile) }
        if (state == null && copy == null) {
            if (file.exists() || copyFile.exists()) {
                notice = UNREADABLE
                holdSaves = true
            }
            return
        }
        var damaged = state == null

        // a section's entries, null for a bad one. a section that is missing or has bad entries comes from the copy, and
        // where that can't help the good ones stay. the copy is only read when something here needs it
        fun <T : Any> section(key: String, parse: (JSONObject) -> List<T?>?): List<T> {
            val own = state?.let(parse)
            if (own != null && null !in own) return own.filterNotNull()
            val spare = copy?.let(parse)
            if (state?.has(key) == true || spare != null) damaged = true
            return (spare?.takeIf { null !in it } ?: own ?: spare).orEmpty().filterNotNull()
        }
        fun <T : Any> list(key: String, parse: (Any?) -> T?): List<T> =
            section(key) { o -> o.optJSONArray(key)?.let { a -> List(a.length()) { parse(a.opt(it)) } } }
        fun <T : Any> objects(key: String, id: String = "url", parse: (JSONObject) -> T?): List<T> =
            list(key) { e -> (e as? JSONObject)?.takeIf { it.text(id).isNotBlank() }?.let(parse) }
        fun hosts(key: String) = list(key) { e -> (e as? String)?.takeIf { it.isNotBlank() } }.distinct()
        fun <T : Any> byHost(key: String, parse: (JSONObject, String) -> T?): Map<String, T> =
            section(key) { o ->
                o.optJSONObject(key)?.let { m -> m.keys().asSequence().map { host -> parse(m, host)?.let { host to it } }.toList() }
            }.toMap()

        fun loadSettings() {
            val own = state?.optJSONObject("settings")
            if (own != null) settings.fromJson(own)
            val lost = settings.lostFrom(own ?: JSONObject())
            if (lost.isEmpty()) return
            // an older version's settings lack newer keys, which is only damage if the copy has them
            val spare = copy?.optJSONObject("settings")
            if (spare != null && lost.any { spare.has(it) }) {
                settings.fromJson(spare)
                damaged = true
            } else if (own == null || lost.any { own.has(it) }) {
                damaged = true
            }
        }

        // the group a saved tab goes in, and whether that is the container its session came from. null when the entry
        // doesn't say which container that was
        val named = state?.opt("version") == 1
        fun place(e: JSONObject): Pair<String?, Boolean>? {
            val name = if (named && !e.has("group")) "" else e.opt("group") as? String ?: return null
            if (named) return name.ifBlank { null } to (name.isBlank() || groups.any { it.name == name })
            val id = e.opt("contextId") as? String ?: return null
            groups.find { it.contextId == id }?.let { return it.name to true }
            return if (name.isNotBlank()) name to false else if (id.isBlank()) null to true else null
        }

        Snapshot.withMutableSnapshot {
            firstRun = false
            loadSettings()
            // every version saved bookmarks, so a file without them isn't whole
            if (state?.has("saved") != true) damaged = true
            // repeated addresses are dropped because the lists use them as keys and crash on a repeat
            saved += objects("saved") { it.link() }.distinctBy { it.url }
            shortcuts += objects("shortcuts") { it.link() }.distinctBy { it.url }
            history += objects("history") { it.link() }.distinctBy { it.url }
            downloads += objects("downloads", id = "uri") {
                Download(
                    it.text("name"), it.text("uri"), it.text("mime"), it.optLong("size"),
                    it.optLong("time"), it.text("source"), it.text("folder"), it.optBoolean("anonymous"),
                )
            }.distinctBy { it.uri }
            searches += section("searches") { o ->
                o.optJSONArray("searches")?.let { a ->
                    val entries = List(a.length()) { a.optJSONObject(it) }
                        .filter { e -> e != null && listOf("name", "keyword", "template").all { e.opt(it) is String } }
                    val good = JSONArray(entries).customSearches()
                    List(a.length()) { good.getOrNull(it) }
                }
            }
            // otherwise a later entry that reuses the keyword would quietly become the default
            if (customDefault == null) settings.customEngine = null

            groups += section("groups") { o ->
                o.optJSONArray("groups")?.let { a ->
                    val entries = List(a.length()) { a.optJSONObject(it) }
                    // only a list from before ids were saved gets the old ones. anywhere else a missing id is damage,
                    // and guessing could hand over another group's logins
                    val legacy = o.opt("version") == 1 && entries.none { it?.has("contextId") == true }
                    val ids = hashSetOf<String>()
                    entries.map { g ->
                        val name = g?.text("name").orEmpty()
                        val id = if (legacy) "group:$name" else g?.text("contextId").orEmpty()
                        if (g == null || name.isBlank() || id.isBlank() || !ids.add(id)) null
                        else Group(name, g.optLong("color", -1).takeIf { it in 0..0xffffffffL } ?: LOST_COLOR, id)
                    }
                }
            }.distinctBy { it.name }
            // session state holds what a page knew about its login, so it only goes back into the container it came from
            tabs += objects("tabs") { t ->
                place(t)?.let { (name, same) ->
                    if (!same) damaged = true
                    Tab(newId(), false, t.text("url"), t.text("title")).apply {
                        pinned = t.optBoolean("pinned")
                        group = name
                        savedState = if (same) t.text("state").ifBlank { null } else null
                        lastUsed = t.optLong("lastUsed", lastUsed)
                    }
                }
            }
            // a tab whose group is missing gets the group back with an empty container, so it can't open with the
            // ordinary cookies. a closed tab isn't worth bringing a group back for, it may have been deleted
            for (name in tabs.mapNotNull { it.group }.toSet() - groups.map { it.name }.toSet()) {
                damaged = true
                groups += Group(name, LOST_COLOR)
            }
            closed += objects("closed") { c ->
                place(c)?.let { (name, same) ->
                    if (!same) damaged = true
                    ClosedTab(c.text("url"), c.text("title"), if (same) c.text("state").ifBlank { null } else null, name, c.optLong("time"))
                }
            }.filter { t -> t.group == null || groups.any { it.name == t.group } }

            sitePerms += byHost("sitePerms") { o, host ->
                o.optJSONObject(host)?.let { p ->
                    p.keys().asSequence().associateWith { p.opt(it) as? Int ?: ASK }.filterValues { it == ALLOW || it == BLOCK }.ifEmpty { null }
                }
            }
            darkSites += hosts("darkSites")
            desktopSites += hosts("desktopSites")
            siteText += byHost("siteText") { o, host -> o.optInt(host).takeIf { host.isNotBlank() && it in 50..300 } }
        }
        if (damaged) {
            notice = DAMAGED
            holdSaves = true
            damagedState = state?.let { o -> JSONObject().apply { KEPT_BY_CLEAR.forEach { put(it, o.opt(it)) } } }
        }
    }

    // null when it's missing, cut short or otherwise not json
    private fun read(from: File): JSONObject? = try {
        JSONObject(from.readText())
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    /** settings and bookmarks, never browsing data. a backup leaves out group ids, which only mean something next to this
     *  phone's cookies */
    fun exportJson(forBackup: Boolean = false): JSONObject = JSONObject().apply {
        put("version", if (forBackup) 1 else STATE_VERSION)
        if (forBackup) put("format", BACKUP_FORMAT)
        put("settings", settings.toJson())
        put("saved", JSONArray(saved.map { it.json() }))
        put("shortcuts", JSONArray(shortcuts.map { it.json() }))
        put("searches", JSONArray(searches.map { it.json() }))
        put("groups", JSONArray(groups.map {
            JSONObject().put("name", it.name).put("color", it.color).apply { if (!forBackup) put("contextId", it.contextId) }
        }))
        put("darkSites", JSONArray(darkSites.toList()))
        put("desktopSites", JSONArray(desktopSites.toList()))
        put("siteText", JSONObject(siteText.toMap()))
    }

    // the rest of state.json, which never leaves it
    private fun browsingJson() = JSONObject().apply {
        val ids = groups.associate { it.name to it.contextId }
        fun idOf(group: String?) = group?.let { ids[it] }.orEmpty()
        put("sitePerms", JSONObject().apply { sitePerms.forEach { (h, m) -> put(h, JSONObject(m)) } })
        put("tabs", JSONArray(tabs.filter { !it.private && !it.isBlank && !it.custom }.map { t ->
            JSONObject().put("url", t.url).put("title", t.title).put("pinned", t.pinned)
                .put("group", t.group ?: "").put("contextId", idOf(t.group)).put("state", t.stateJson ?: "").put("lastUsed", t.lastUsed)
        }))
        put("closed", JSONArray(closed.take(50).map {
            JSONObject().put("url", it.url).put("title", it.title).put("state", it.state ?: "")
                .put("group", it.group ?: "").put("contextId", idOf(it.group)).put("time", it.time)
        }))
        put("history", JSONArray(history.take(1000).map { it.json() }))
        put("downloads", JSONArray(downloads.map {
            JSONObject().put("name", it.name).put("uri", it.uri).put("mime", it.mime).put("size", it.size).put("time", it.time)
                .put("source", it.source).put("folder", it.folder).put("anonymous", it.anonymous)
        }))
    }

    // every host with something remembered, for the site settings list
    fun customisedSites(): List<String> =
        (sitePerms.keys + darkSites + desktopSites + siteText.keys).filter { it.isNotBlank() }.distinct().sorted()

    fun setSitePerm(host: String, key: String, value: Int) {
        val perms = sitePerms[host].orEmpty()
        val next = if (value == ASK) perms - key else perms + (key to value)
        if (next.isEmpty()) sitePerms.remove(host) else sitePerms[host] = next
        save()
    }

    fun forgetSite(host: String) {
        sitePerms.remove(host)
        darkSites.remove(host)
        desktopSites.remove(host)
        siteText.remove(host)
        save()
    }

    fun restore(backup: Backup) {
        Snapshot.withMutableSnapshot {
            // turning the private tab lock off needs the phone's screen lock, so a file can't change it
            val lockPrivate = settings.lockPrivate
            settings.fromJson(backup.settings)
            settings.lockPrivate = lockPrivate
            shortcuts.clear()
            shortcuts.addAll(backup.shortcuts)
            saved.clear()
            saved.addAll(backup.saved)
            searches.clear()
            searches.addAll(backup.searches)
            // a group may still own tabs or a login on this phone
            val ids = groups.associate { it.name to it.contextId }
            val names = backup.groups.mapTo(hashSetOf()) { it.name }
            groups.removeAll { it.name in names }
            // only this phone's own ids count, a group that's new here starts with an empty container
            groups.addAll(backup.groups.map { g -> ids[g.name]?.let { g.copy(contextId = it) } ?: Group(g.name, g.color) })
            darkSites.clear()
            darkSites.addAll(backup.darkSites)
            desktopSites.clear()
            desktopSites.addAll(backup.desktopSites)
            siteText.clear()
            siteText.putAll(backup.siteText)
        }
        offline.keepOnly(saved.map { it.url })
        flush()
    }

    fun removeSaved(url: String) {
        saved.removeAll { it.url == url }
        offline.keepOnly(saved.map { it.url })
        save()
    }

    fun addBookmarks(links: List<Link>): Int {
        val have = saved.map { it.url }.toHashSet()
        val found = links.filter { have.add(it.url) }
        saved += found
        save()
        return found.size
    }

    // both only touched on the io thread
    private var savedCopy: String? = null
    private var saveFailed = false

    // gecko reports session state on nearly every scroll, so serialise off the main thread from a read-only
    // snapshot of the compose state, taken on main so it is consistent
    private val saveTask = Runnable {
        if (holdSaves && notice != null) return@Runnable
        holdSaves = false
        damagedState = null
        val snap = Snapshot.takeSnapshot()
        io.execute {
            val failed = try {
                val t0 = SystemClock.uptimeMillis()
                val (copy, browsing) = snap.enter { exportJson().toString() to browsingJson().toString() }
                // state.json is both objects as one, joined as text so the bookmarks are only written out once
                val text = copy.dropLast(1) + "," + browsing.drop(1)
                write(file, text)
                // most saves only touch tabs or history, which the copy leaves out
                if (copy != savedCopy) {
                    write(copyFile, copy)
                    savedCopy = copy
                }
                Perf.mark("store_save", "${SystemClock.uptimeMillis() - t0} ${text.length}")
                false
            } catch (_: IOException) {
                true
            } finally {
                snap.dispose()
            }
            // once per run of failures, the next save tries again anyway
            if (failed != saveFailed) {
                saveFailed = failed
                main.post { if (failed) notice = SAVE_FAILED else if (notice == SAVE_FAILED) notice = null }
            }
        }
    }

    // the old file stays whole until the new one is on disk, so a crash or a full disk can't leave half a file
    private fun write(to: File, text: String) {
        val tmp = File(to.path + ".tmp")
        try {
            FileOutputStream(tmp).use {
                it.write(text.toByteArray())
                it.fd.sync()
            }
            if (!tmp.renameTo(to)) throw IOException("Couldn't replace ${to.name}")
        } finally {
            tmp.delete()
        }
    }

    // clear on exit runs before anyone can answer the notice. this takes the browsing data out of state.json and leaves
    // the rest, the copy and the notice for OK to settle. a file that couldn't be read may hold history, so it goes
    private fun clearDamaged() {
        val kept = damagedState
        val snap = Snapshot.takeSnapshot()
        io.execute {
            try {
                if (kept == null) {
                    File(file.path + ".tmp").delete()
                    file.delete()
                } else {
                    val o = snap.enter { browsingJson() }
                    // sitePerms is in both, and the one from the file wins
                    KEPT_BY_CLEAR.forEach { o.put(it, kept.opt(it)) }
                    write(file, o.toString())
                }
            } catch (_: IOException) {
                // not worth hiding the notice for. clear on exit tries again at the next start, and the save after OK
                // leaves the cleared data out too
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

    fun titleHistory(url: String, title: String) {
        val i = history.indexOfFirst { it.url == url }
        if (i < 0 || title.isBlank() || history[i].title == title) return
        history[i] = history[i].copy(title = title)
        save()
    }

    fun wipeHistory() {
        history.clear()
        closed.clear()
        downloads.replaceAll { it.copy(source = "") }
        if (holdSaves && notice != null) return clearDamaged()
        // straight to disk, and if that fails say so even when earlier failures were already shown
        io.execute { saveFailed = false }
        flush()
    }
}

fun JSONArray.forEachObj(f: (JSONObject) -> Unit) {
    for (i in 0 until length()) optJSONObject(i)?.let(f)
}

// optString turns a json null into the word "null" and numbers into text
private fun JSONObject.text(key: String): String = opt(key) as? String ?: ""
fun JSONObject.link() = Link(text("url"), text("title"), optLong("time"))
fun Link.json(): JSONObject = JSONObject().put("url", url).put("title", title).put("time", time)

fun hostOf(url: String): String =
    runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("").removePrefix("www.")
