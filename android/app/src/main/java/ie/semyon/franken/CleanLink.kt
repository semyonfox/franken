package ie.semyon.franken

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// ---- clean links ------------------------------------------------------------------
// what leaves the browser through share and copy loses its tracking parameters and redirect wrappers.
// pages you load are a separate job, gecko's own query stripping covers those

private val TRACKERS = hashSetOf(
    "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "mc_eid", "mc_cid", "igshid", "igsh",
    "ref_src", "ref_url", "_hsenc", "_hsmi", "mkt_tok", "oly_enc_id", "oly_anon_id", "vero_id",
    "yclid", "ttclid", "twclid", "s_cid", "srsltid", "_ga", "_gl",
)

// si is a share id on these and an ordinary parameter everywhere else
private val SI_HOSTS = listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "spotify.com")

// google.com plus the country sites, google.ie and google.co.uk style. host has already lost its www
private val GOOGLE = Regex("^google\\.(com|[a-z]{2}|com?\\.[a-z]{2})$")

// a backslash ends the host too, browsers read it as a slash
private val HOST_END = charArrayOf('/', '\\', '?', '#')

// the address without tracking parameters, and without the redirect wrapper when it is one. anything that
// isn't a single http or https address comes back untouched
fun cleanUrl(url: String): String {
    if (!isHttp(url) || url.any { it.isWhitespace() }) return url
    var out = url
    // a wrapper can point at another wrapper. the cap stops a crafted chain from spinning
    for (i in 0 until 4) out = unwrap(out) ?: break
    return stripTracking(out)
}

// host has to be lowercase with any www taken off, or an empty string to skip the per-site names
fun isTrackingParam(name: String, host: String): Boolean {
    val n = name.lowercase()
    return n.startsWith("utm_") || n in TRACKERS || (n == "si" && SI_HOSTS.any { host.under(it) })
}

private fun isHttp(s: String) = s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)

private fun String.under(domain: String) = this == domain || endsWith(".$domain")

// only call on something isHttp accepted
private fun hostIn(url: String): String {
    val start = url.indexOf("://") + 3
    val end = url.indexOfAny(HOST_END, start).let { if (it < 0) url.length else it }
    val authority = url.substring(start, end).substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.lowercase().removePrefix("www.")
}

// works on the raw query text. decoding and encoding again would change values that were encoded another way
private fun stripTracking(url: String): String {
    val hash = url.indexOf('#').let { if (it < 0) url.length else it }
    val mark = url.indexOf('?')
    if (mark < 0 || mark > hash) return url
    val host = hostIn(url)
    val all = url.substring(mark + 1, hash).split('&')
    val kept = all.filterNot { isTrackingParam(it.substringBefore('='), host) }
    if (kept.size == all.size) return url
    val query = kept.filter { it.isNotEmpty() }.joinToString("&")
    return url.substring(0, mark) + (if (query.isEmpty()) "" else "?$query") + url.substring(hash)
}

// the parameters that can carry the real destination, or null when this isn't a known redirect wrapper
private fun wrapperKeys(host: String, path: String): List<String>? = when {
    GOOGLE.matches(host) && path == "/url" -> listOf("q", "url")
    (host == "l.facebook.com" || host == "lm.facebook.com") && path == "/l.php" -> listOf("u")
    host == "l.instagram.com" -> listOf("u")
    host == "out.reddit.com" -> listOf("url")
    host.under("youtube.com") && path == "/redirect" -> listOf("q")
    host == "t.umblr.com" && path == "/redirect" -> listOf("z")
    else -> null
}

// the destination inside a redirect wrapper, or null when there's no usable one and the link stays as it is
private fun unwrap(url: String): String? {
    val hash = url.indexOf('#').let { if (it < 0) url.length else it }
    val mark = url.indexOf('?')
    if (mark < 0 || mark > hash) return null
    val host = hostIn(url)
    val path = url.substring(url.indexOfAny(HOST_END, url.indexOf("://") + 3), mark)
    val target = if (host == "href.li") {
        // href.li takes the whole destination after the question mark, unencoded, fragment and all
        url.substring(mark + 1).let { if (isHttp(it)) it else percentDecode(it) }
    } else {
        val keys = wrapperKeys(host, path) ?: return null
        val params = url.substring(mark + 1, hash).split('&')
        keys.firstNotNullOfOrNull { k ->
            params.firstOrNull { it.startsWith("$k=") }?.let { percentDecode(it.substring(k.length + 1)) }?.takeIf(::isDestination)
        }
    }
    return target?.takeIf(::isDestination)
}

// U+FFFD is what bytes that weren't utf-8 decode to. better to keep the wrapper than hand out a broken link
private fun isDestination(s: String) =
    isHttp(s) && s.none { it.isWhitespace() || it.isISOControl() || it == '\uFFFD' } && hostIn(s).isNotEmpty()

// one layer of percent decoding, what the redirect server would do. URLDecoder isn't used because it also
// turns a plus into a space, and it throws on a stray percent sign
private fun percentDecode(s: String): String {
    if ('%' !in s) return s
    val bytes = s.toByteArray(Charsets.UTF_8)
    val out = ByteArray(bytes.size)
    var n = 0
    var i = 0
    while (i < bytes.size) {
        val hi = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) hex(bytes[i + 1]) else -1
        val lo = if (hi >= 0) hex(bytes[i + 2]) else -1
        if (lo >= 0) {
            out[n++] = (hi * 16 + lo).toByte()
            i += 3
        } else {
            out[n++] = bytes[i]
            i++
        }
    }
    return String(out, 0, n, Charsets.UTF_8)
}

private fun hex(b: Byte): Int = when (val c = b.toInt()) {
    in 48..57 -> c - 48
    in 97..102 -> c - 87
    in 65..70 -> c - 55
    else -> -1
}

// the copy and share rows of the link context menu. every label says what it copies, so when cleaning would
// change the link both versions are offered and the setting only decides which one comes first.
// sharing goes through Browser.shareText, which applies the setting itself
@Composable
fun CleanLinkRows(b: Browser, link: String, close: () -> Unit) {
    val clean = remember(link) { cleanUrl(link) }
    val cleanFirst = b.store.settings.cleanLinks
    fun copying(text: String, said: String): () -> Unit = { copy(b.activity, text); b.message = said; close() }
    when {
        clean == link -> SheetRow("Copy link", onClick = copying(link, "Link copied"))
        cleanFirst -> {
            SheetRow("Copy clean link", onClick = copying(clean, "Clean link copied"))
            SheetRow("Copy original link", onClick = copying(link, "Original link copied"))
        }
        else -> {
            SheetRow("Copy link", onClick = copying(link, "Link copied"))
            SheetRow("Copy clean link", onClick = copying(clean, "Clean link copied"))
        }
    }
    SheetRow("Share link") { b.shareText(link); close() }
}
