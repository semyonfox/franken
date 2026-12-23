package ie.semyon.franken

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

private const val SETTLE_MS = 300L
private const val TIMEOUT_MS = 5_000L
private const val REST_MS = 60_000L
private const val MAX_BYTES = 64L * 1024
private const val MAX_QUERY = 80
private const val MAX_SHOWN = 5

// the address each engine publishes in its own opensearch file, or that firefox ships for google and bing. all of
// them answer ["query", ["suggestion", ...]]. null means it failed when probed in december 2026: ecosia answers 503
// to some words every time, startpage mostly sends empty lists, and brave refused every request with a 429
private val Engine.suggestUrl: String?
    get() = when (this) {
        Engine.DDG -> "https://duckduckgo.com/ac/?type=list&q="
        Engine.KAGI -> "https://kagisuggest.com/api/autosuggest?q="
        Engine.QWANT -> "https://api.qwant.com/v3/suggest/?client=opensearch&q="
        Engine.GOOGLE -> "https://www.google.com/complete/search?client=firefox&q="
        Engine.BING -> "https://www.bing.com/osjson.aspx?query="
        Engine.STARTPAGE, Engine.BRAVE, Engine.ECOSIA -> null
    }

// only the engine a search would really go to, so a custom default never leaks its searches to the built-in under it
private val Store.suggestEngine: Engine?
    get() = if (customDefault != null) null else settings.engine?.takeIf { it.suggestUrl != null }

// ---- opt-in -----------------------------------------------------------------------------

// kept out of Settings, which backups export and restore. it holds the name of the engine that was agreed to rather
// than a yes, so picking another engine or restoring a backup that does can't send typing somewhere new
private fun prefs(b: Browser) = b.activity.getSharedPreferences("search_suggestions", Context.MODE_PRIVATE)

private fun allowed(b: Browser, engine: Engine): Boolean = prefs(b).getString("engine", null) == engine.name

@Composable
fun SearchSuggestionsSetting(b: Browser) {
    val engine = b.store.suggestEngine
    val url = engine?.suggestUrl
    if (engine == null || url == null) {
        InfoRow(
            "Search suggestions",
            "Not available with ${b.store.engineLabel}, so none are requested. They work when the default search engine is " +
                Engine.entries.filter { it.suggestUrl != null }.joinToString(", ") { it.label } + ".",
        )
        return
    }
    var on by remember(engine) { mutableStateOf(allowed(b, engine)) }
    SwitchRow(
        "Search suggestions",
        "Sends what you type in the address bar to ${engine.label} (${hostOf(url)}) before you search. No cookies, but they see " +
            "your IP address. Never in private tabs. Web addresses, keyword searches and likely secrets are held back, but not " +
            "every one is spotted: the start of an address can go before it looks like one, and text your keyboard fills in " +
            "can count as typing. Only for ${engine.label} on this phone, not in backups.",
        on,
    ) {
        on = it
        prefs(b).edit().putString("engine", if (it) engine.name else null).apply()
    }
}

// ---- what may be sent -------------------------------------------------------------------

// when in doubt nothing is sent, losing a few suggestions costs less than sending an address or a login
private val HELD_BACK = listOf(
    // paths, emails, logins, query strings and percent-encoded text
    Regex("""[/\\@=]|%[0-9A-Fa-f]{2}"""),
    // a dot or colon with something straight after it, or nothing yet: site.ie, 10.0.0.1, nas:5000, about:config.
    // the wide dots work in site names too
    Regex("""[.:。．｡：](?!\s)"""),
    Regex("^localhost$", RegexOption.IGNORE_CASE),
    // six digits or more, however they're spaced: phone and card numbers, one-time codes, dates of birth
    Regex("""\d(?:[\s().+-]*\d){5}"""),
    // symbols inside a word, as in pa$$word
    Regex("""[\p{L}\d][!$%^*_~|<>\{\}\[\]`;#]+[\p{L}\d]"""),
    Regex(
        """\b(password|passwd|passphrase|passcode|pwd|pin|otp|cvv|cvc|iban|pps|ppsn|ssn|(api|private|secret) key|""" +
            """access token|seed phrase|recovery (code|key|phrase))\b""",
        RegexOption.IGNORE_CASE,
    ),
)

// keys, hashes and generated passwords: very long, or mixing digits into a word in a way real words don't
private fun looksGenerated(word: String): Boolean {
    if (word.length >= 25) return true
    if (word.length < 8 || word.none(Char::isDigit)) return false
    val switches = word.zipWithNext().count { (a, b) -> a.isDigit() != b.isDigit() }
    return switches > 1 || word.any(Char::isUpperCase) && word.any(Char::isLowerCase)
}

private fun Store.suggestQuery(input: String): String? {
    val q = input.trim()
    if (q.length !in 2..MAX_QUERY || q.any(Char::isISOControl)) return null
    if (HELD_BACK.any { it.containsMatchIn(q) } || q.split(' ').any(::looksGenerated)) return null
    // held back from the bare keyword on, before keywordSearch has any words to match
    val first = q.substringBefore(' ')
    if (searches.any { it.keyword.equals(first, ignoreCase = true) }) return null
    if (SiteSearch.entries.any { it.keyword.equals(first, ignoreCase = true) }) return null
    return q
}

// ---- asking -----------------------------------------------------------------------------

// both are only touched on the main thread. gecko can't abort a request before its headers arrive, so a slot is held
// until gecko is done with it, and on a slow connection newer words wait instead of piling up requests
private val slots = Semaphore(2)
private val restUntil = HashMap<Engine, Long>()

// checked again right before asking, because the wait for a slot can outlast the conditions it started under.
// picture in picture only pauses the activity, so resumed rules that out too, and the flag covers the moment between
private fun mayAsk(b: Browser, tab: Tab, engine: Engine): Boolean =
    b.activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !b.activity.isInPictureInPictureMode &&
        !tab.private && b.store.suggestEngine == engine && allowed(b, engine) &&
        SystemClock.elapsedRealtime() >= (restUntil[engine] ?: 0L)

// a stream that won't close is gecko's to clean up, and no reason to take the browser down
private fun WebResponse.drop() {
    runCatching { body?.close() }
}

// [claim] has the last word once a slot is free, nothing is sent when it says no
private suspend fun GeckoWebExecutor.suggest(engine: Engine, query: String, claim: () -> Boolean): List<String> {
    val url = engine.suggestUrl ?: return emptyList()
    slots.acquire()
    val settled = CompletableDeferred<Unit>()
    var response: WebResponse? = null
    var gone = false
    // runs once per slot, whichever way the request ends. releasing twice would throw
    fun settle() {
        if (settled.complete(Unit)) slots.release()
    }
    // nothing in here suspends, so catching everything can't swallow a cancellation
    runCatching {
        if (!claim()) return@runCatching settle()
        // gecko's own network stack, so the dns over https setting applies. nothing is written to its cache
        val request = WebRequest.Builder(url + URLEncoder.encode(query, "UTF-8")).cacheMode(WebRequest.CACHE_MODE_NO_STORE).build()
        fetch(request, GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS).accept({ r ->
            if (gone) r?.drop() else response = r
            settle()
        }, {
            // offline, a redirect or a bad certificate. suggestions are a nicety, so there is nothing to tell the user
            settle()
        })
    }.onFailure { settle() }
    try {
        settled.await()
        val r: WebResponse = response ?: return emptyList()
        if (r.statusCode == 403 || r.statusCode == 429 || r.statusCode >= 500) restUntil[engine] = SystemClock.elapsedRealtime() + REST_MS
        val body = r.body
        if (r.statusCode != 200 || body == null) return emptyList()
        return runInterruptible(Dispatchers.IO) {
            runCatching {
                val bytes = ByteArrayOutputStream()
                body.copyBounded(bytes, MAX_BYTES)
                parseSuggestions(bytes.toString("UTF-8"), query)
            }.getOrDefault(emptyList())
        }
    } finally {
        gone = true
        response?.drop()
    }
}

private fun parseSuggestions(json: String, query: String): List<String> {
    val words = JSONArray(json).getJSONArray(1)
    return (0 until words.length()).asSequence()
        .mapNotNull { (words.opt(it) as? String)?.trim() }
        .filter { it.length in 1..MAX_QUERY && it.none(Char::isISOControl) && !it.equals(query, ignoreCase = true) }
        .distinctBy { it.lowercase() }
        .take(MAX_SHOWN).toList()
}

private class Found(val query: String, val words: List<String>)

/**
 * suggestions from the default search engine, empty unless the user turned them on for it. [query] must be text the
 * user typed, never the address the field opened with. search for a tapped one with [searchUrl], because the address
 * bar's own rules could read it as a site or a keyword
 */
@Composable
fun rememberSearchSuggestions(b: Browser, tab: Tab, query: String): List<String> {
    val engine = if (tab.private) null else b.store.suggestEngine
    val on = remember(engine) { engine != null && allowed(b, engine) }
    val q = if (on) b.store.suggestQuery(query) else null
    var found by remember(tab, engine) { mutableStateOf<Found?>(null) }
    // a new key cancels the wait or the read still running for the old words, and so does leaving the app
    LaunchedEffect(tab, engine, q) {
        if (engine == null || q == null) {
            found = null
            return@LaunchedEffect
        }
        var asked = false
        b.activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // back in the app with the same words. they were sent once already, so an answer cut off by leaving stays lost
            if (asked) return@repeatOnLifecycle
            delay(SETTLE_MS)
            val words = withTimeoutOrNull(TIMEOUT_MS) {
                GeckoWebExecutor(b.runtime).suggest(engine, q) { mayAsk(b, tab, engine).also { asked = it } }
            }
            found = Found(q, words.orEmpty())
        }
    }
    val last = found
    if (q == null || last == null) return emptyList()
    // until the new answer lands, keep the old ones that still fit so the list doesn't blink on every letter
    return if (last.query == q) last.words else last.words.filter { it.length > q.length && it.startsWith(q, ignoreCase = true) }
}
