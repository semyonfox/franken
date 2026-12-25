package ie.semyon.franken

// how text typed in the address bar becomes something to load

private val SCHEMES = setOf("http", "https", "about", "file", "data", "view-source")
private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".test")
private val IP = Regex("""\d{1,3}(\.\d{1,3}){3}""")
private val DOMAIN = Regex("""[^/\s]+\.[a-zA-Z]{2,}(:\d+)?([/?#].*)?""")

// a single name with a port, like nas:5000, is a machine on the network rather than a search
private val MACHINE = Regex("""[a-zA-Z0-9-]+:\d+([/?#].*)?""")

fun Store.resolve(input: String): String {
    val t = input.trim()
    if (t.isEmpty()) return ""
    val scheme = t.substringBefore(':', "").lowercase()
    if (scheme in SCHEMES) return scheme + t.substring(scheme.length)
    if (t.contains(' ')) return keywordSearch(t)?.url ?: searchUrl(t)
    val host = t.substringBefore('/').substringBefore(':').lowercase()
    val ip = IP.matches(host)
    if (ip || host == "localhost" || DOMAIN.matches(t) || MACHINE.matches(t)) {
        // home servers mostly speak plain http, so typed local addresses go there like in other browsers.
        // anything else goes as http when https-only is on, so gecko upgrades it itself and, if the site has
        // no https, shows the page that can continue on http. with it off, https is the safer first try
        val local = ip || !host.contains('.') || LOCAL_SUFFIXES.any { host.endsWith(it) }
        return if (local || settings.httpsOnly) "http://$t" else "https://$t"
    }
    return keywordSearch(t)?.url ?: searchUrl(t)
}
