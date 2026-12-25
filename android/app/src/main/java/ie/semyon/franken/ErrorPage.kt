package ie.semyon.franken

import android.text.TextUtils.htmlEncode
import android.util.Base64
import org.mozilla.geckoview.WebRequestError
import java.security.cert.X509Certificate
import java.text.DateFormat
import java.util.Date
import javax.security.auth.x500.X500Principal

// the error page is a data: uri gecko loads in error-page mode, which is what lets its buttons call
// document.addCertException and document.reloadWithHttpsOnlyException, the same calls firefox's own pages make
fun errorPage(uri: String, error: WebRequestError, private: Boolean): String {
    val host = htmlEncode(hostOf(uri).ifBlank { uri })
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
    val safe = htmlEncode(uri)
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
    return "data:text/html;base64," + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
}

private fun certDetail(c: X509Certificate?): String {
    c ?: return ""
    fun cn(p: X500Principal) =
        Regex("CN=([^,]+)").find(p.name)?.groupValues?.get(1) ?: p.name
    val day = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val expired = c.notAfter.before(Date())
    val self = c.subjectX500Principal == c.issuerX500Principal
    fun e(s: String) = htmlEncode(s)
    return "<dl><dt>Issued to</dt><dd>${e(cn(c.subjectX500Principal))}</dd>" +
        "<dt>Issued by</dt><dd>${e(if (self) "Itself (self-signed)" else cn(c.issuerX500Principal))}</dd>" +
        "<dt>${if (expired) "Expired" else "Valid until"}</dt><dd>${e(day.format(c.notAfter))}</dd></dl>"
}
