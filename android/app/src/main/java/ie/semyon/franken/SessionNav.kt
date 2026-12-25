package ie.semyon.franken

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.GeckoSession
import java.util.WeakHashMap

// a navigation held back until the blocker filters. compared by identity, so a newer one makes the last one void
internal class Held(val byApp: Boolean) {
    var refused by mutableStateOf(false)
}

// per session, kept in memory only and dropped with the session, so a private tab's history goes with it
internal class SessionNav {
    // waiting for the blocker, or refused by it with nothing on screen to go back to
    var held by mutableStateOf<Held?>(null)
    // from there until its first page arrives. gecko's own empty page is white, even in dark mode
    var bare by mutableStateOf(false)
    // the last address gecko committed. null until a real one, every new session first reports about:blank
    var shown: String? = null
    // handed history to restore that hasn't committed a page yet
    var restoring = false
    // the shown page's state from before load(), in case that load turns into a download
    var live: GeckoSession.SessionState? = null
    var saved: String? = null

    // gecko opens every session on about:blank. until the held page gets to load, that mustn't replace the tab's own
    // address, title or history
    val empty get() = shown == null && held != null

    fun keep(tab: Tab) {
        // a second load before anything commits keeps the first, which is still what's on screen
        if (live != null || saved != null) return
        live = tab.liveState
        saved = tab.savedState
    }

    fun commit(url: String) {
        if (url == "about:blank" && shown == null) return
        shown = url
        bare = false
        if (held?.refused == true) held = null
        restoring = false
        live = null
        saved = null
    }
}

// what each live session has actually shown. load() and new windows set tab.url before gecko commits anything,
// and a navigation that turns into a download never commits, see settleDownloadNavigation. outside Browser because
// sessions outlast it when android recreates the activity, and a held page can still be waiting then
private val navs = WeakHashMap<GeckoSession, SessionNav>()

internal fun navOf(session: GeckoSession): SessionNav = navs.getOrPut(session) { SessionNav() }

internal fun forgetNav(session: GeckoSession) {
    navs.remove(session)
}
