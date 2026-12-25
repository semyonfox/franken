package ie.semyon.franken

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri

private fun webIntent(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)

// activities outside franken and other browsers that a page may open this address with
private fun Browser.appHandlers(url: String): List<ActivityInfo> {
    if (!isHttp(url) || Uri.parse(url).host.isNullOrBlank()) return emptyList()
    // startActivity only considers default handlers, so one it would refuse isn't offered
    fun handlers(u: String) = activity.packageManager
        .queryIntentActivities(webIntent(u), PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo }
    // anything that opens every web address is a browser, and a few only say so for one of the two schemes
    val browsers = listOf("https://example.invalid/", "http://example.invalid/").flatMap(::handlers).map { it.packageName } + activity.packageName
    return handlers(url).filter { it.exported && it.isEnabled && it.packageName !in browsers }
}

// package and name of the installed app for this address, for "open in <app>"
fun Browser.appFor(url: String): Pair<String, String>? {
    val app = appHandlers(url).firstOrNull() ?: return null
    return app.packageName to app.loadLabel(activity.packageManager).toString()
}

// the page can move on after appFor, so the address it has now is checked against the app again
fun Browser.openInApp(tab: Tab, pkg: String) {
    if (active !== tab) return
    val url = tab.url
    if (appHandlers(url).none { it.packageName == pkg }) {
        message = "That app can't open this page"
        return
    }
    val ok = runCatching { activity.startActivity(webIntent(url).setPackage(pkg)) }.isSuccess
    if (!ok) message = "Couldn't open the app"
    else if (tab.custom) close(tab, remember = false)
}
