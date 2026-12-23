package ie.semyon.franken

import android.text.Html
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

const val BACKUP_FORMAT = "ie.semyon.franken.backup"
private val SECTIONS = arrayOf("version", "settings", "saved", "shortcuts", "searches", "groups", "darkSites", "desktopSites", "siteText")
// menu entries that backups from 0.2.15 and older don't know. Settings.fromJson turns them on
private val ADDED_TO_MENU = setOf(MenuItem.OPEN_APP, MenuItem.HISTORY)

// all parsing and validation finishes before the confirmation dialog can change the live store
class Backup private constructor(o: JSONObject) {
    // written out again from the checked values, with an older menu brought up to date
    val settings: JSONObject
    val saved = o.getJSONArray("saved").links()
    val shortcuts = o.getJSONArray("shortcuts").links()
    val searches = o.getJSONArray("searches").let { a ->
        val engines = a.objects("name", "keyword", "template")
        engines.forEach { it.string("name"); it.string("keyword"); it.string("template") }
        a.customSearches().also { require(it.size == engines.size) }
    }
    val groups = o.getJSONArray("groups").objects("name", "color").map {
        val name = it.string("name")
        val color = it.integer("color")
        require(name.isNotBlank() && color in 0..0xffffffffL)
        Group(name, color)
    }
    val darkSites = o.getJSONArray("darkSites").hosts()
    val desktopSites = o.getJSONArray("desktopSites").hosts()
    val siteText = o.getJSONObject("siteText").let { map ->
        map.keys().asSequence().associateWith { host ->
            val scale = map.integer(host)
            require(host.isNotBlank() && scale in 50..300)
            scale.toInt()
        }
    }

    init {
        require(groups.distinctBy { it.name }.size == groups.size)
        val input = o.getJSONObject("settings")
        val parsed = Settings().apply { fromJson(input) }
        require(parsed.engine != null && parsed.textScale in 50..300 && parsed.swipeThreshold in 24..120)
        require(parsed.opens >= 0 && parsed.defaultAskAt >= 0)
        val slots = parsed.left + parsed.right
        require(slots.size <= MAX_SLOTS && slots.distinct().size == slots.size)
        parsed.customEngine?.let { keyword -> require(searches.any { it.keyword.equals(keyword, ignoreCase = true) }) }
        checkMenu(input)
        // checkMenu has covered the menu, which may rightly differ from the updated one
        checkSettings(input, parsed.toJson().put("menuOn", input.get("menuOn")).put("menuKnown", input.get("menuKnown")))
        settings = parsed.toJson()
    }

    companion object {
        fun parse(text: String): Backup {
            val input = JSONTokener(text)
            val o = JSONObject(input)
            require(input.nextClean() == '\u0000' && o.get("version") == 1)
            // the first v1 exports had no marker. only accept their full shape, and never restore grants
            if (o.has("format")) {
                o.requireOnly("format", *SECTIONS)
                require(o.get("format") == BACKUP_FORMAT)
            } else {
                o.requireOnly("sitePerms", *SECTIONS)
                checkGrants(o.getJSONObject("sitePerms"))
            }
            return Backup(o)
        }
    }
}

// normal startup tolerates missing or obsolete fields. a restore must not silently replace them with defaults
private fun checkSettings(input: JSONObject, expected: JSONObject) {
    require(input.length() == expected.length())
    for (key in expected.keys()) {
        val value = input.get(key)
        when (val want = expected.get(key)) {
            is JSONObject -> checkSettings(input.getJSONObject(key), want)
            is JSONArray -> require(value is JSONArray && value.toString() == want.toString())
            is Long -> require(input.integer(key) == want)
            else -> require(value == want)
        }
    }
}

private fun checkMenu(settings: JSONObject) {
    val known = settings.getJSONArray("menuKnown").menuItems()
    val missing = (MenuItem.entries - known).toSet()
    require(missing.isEmpty() || missing == ADDED_TO_MENU)
    require(known.containsAll(settings.getJSONArray("menuOn").menuItems()))
}

// in any order, since menuOn keeps the order things were switched on
private fun JSONArray.menuItems(): Set<MenuItem> {
    val items = List(length()) { i -> MenuItem.entries.first { it.name == get(i) } }
    return items.toSet().also { require(it.size == items.size) }
}

private fun checkGrants(sites: JSONObject) {
    for (host in sites.keys()) {
        val grants = sites.getJSONObject(host)
        for (name in grants.keys()) require(grants.integer(name) in ALLOW..BLOCK)
    }
}

private fun JSONObject.requireOnly(vararg keys: String) = require(length() == keys.size && keys.all { has(it) })

private fun JSONObject.string(key: String) = get(key) as? String ?: error("Expected text")
private fun JSONObject.integer(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("Expected an integer")
}

private fun JSONArray.objects(vararg keys: String) = List(length()) { i -> getJSONObject(i).apply { requireOnly(*keys) } }

// 0.2.15 let a repeated address through and could export it again. the lists use the address as their key and crash on
// a repeat, so the first one wins
private fun JSONArray.links() = objects("url", "title", "time").map {
    val url = it.string("url")
    require(url.isNotBlank() && url.none(Char::isISOControl))
    Link(url, it.string("title"), it.integer("time"))
}.distinctBy { it.url }

private fun JSONArray.hosts() = List(length()) {
    val host = get(it)
    require(host is String && host.isNotBlank())
    host
}.also { require(it.distinct().size == it.size) }

// chrome and firefox use the netscape bookmarks format. flatten folders, preserving document order
private val BOOKMARK = Regex("<A\\s([^>]*)>(.*?)</A>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HREF = Regex("""\bHREF="([^"]*)"""", RegexOption.IGNORE_CASE)
private val ADDED = Regex("""\bADD_DATE="(\d+)"""", RegexOption.IGNORE_CASE)

fun parseBookmarks(html: String): List<Link> {
    require(html.contains("NETSCAPE-Bookmark-file", ignoreCase = true) || html.contains("<A HREF", ignoreCase = true))
    return BOOKMARK.findAll(html).mapNotNull { m ->
        val attrs = m.groupValues[1]
        val href = HREF.find(attrs)?.groupValues?.get(1) ?: return@mapNotNull null
        val url = Html.fromHtml(href, 0).toString()
        if (!isHttp(url) || hostOf(url).isBlank()) return@mapNotNull null
        val title = Html.fromHtml(m.groupValues[2], 0).toString().trim()
        val added = ADDED.find(attrs)?.groupValues?.get(1)?.toLongOrNull()
        Link(url, title, added?.times(1000) ?: System.currentTimeMillis())
    }.toList()
}
