package ie.semyon.franken

import android.Manifest
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.Base64
import android.webkit.URLUtil
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.ProgressDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.IsoFields
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val SITE_NAME = "ie.semyon.franken.site.NAME"
private const val SITE_SCOPE = "ie.semyon.franken.site.SCOPE"
private const val SITE_DISPLAY = "ie.semyon.franken.site.DISPLAY"
private const val SITE_THEME = "ie.semyon.franken.site.THEME"
private const val SITE_ID = "ie.semyon.franken.site.ID"

private const val MAX_ICON_BYTES = 2 * 1024 * 1024
// for every request together. pinning goes ahead with the letter icon after this
private const val ICON_BUDGET_MS = 6_000L
private const val MAX_SAVED_STATE = 100_000
// the launcher and recents keep the address, and android refuses a shortcut that's too big
private const val MAX_ADDRESS = 2_048

// ---- what a site says about itself -------------------------------------------------

// gecko hands over normalised addresses, so an origin is a plain prefix. no second url parser to disagree with it
private val ORIGIN = Regex("^https?://[^/?#\\\\@\\s]+(?=/)")
private fun originOf(url: String): String? = ORIGIN.find(url)?.value

// scope ends its origin with a slash, so https://a.com/ can't match https://a.com.evil/ or https://a.com@evil/
private data class SiteApp(val id: String, val name: String, val start: String, val scope: String, val display: String, val theme: Int?) {
    operator fun contains(url: String) = url.startsWith(scope)

    fun intent(context: Context): Intent =
        // the address is what documentLaunchMode tells sites apart by, so each keeps one card in recents
        Intent(Intent.ACTION_VIEW, Uri.parse(start), context, SiteActivity::class.java)
            .putExtra(SITE_ID, id).putExtra(SITE_NAME, name).putExtra(SITE_SCOPE, scope).putExtra(SITE_DISPLAY, display)
            .apply { theme?.let { putExtra(SITE_THEME, it) } }

    companion object {
        private val DISPLAYS = setOf("standalone", "fullscreen", "minimal-ui")
        private val ID = Regex("[0-9a-f]{16,64}")

        private fun valid(start: String, scope: String): Boolean {
            val origin = originOf(start) ?: return false
            return origin.startsWith("https://") && scope.startsWith("$origin/") && start.startsWith(scope) && start.length <= MAX_ADDRESS
        }

        // null unless the page and its manifest agree on one https origin and it asks for a window of its own
        fun of(manifest: JSONObject, page: String): SiteApp? {
            val start = manifest.text("start_url") ?: return null
            val origin = originOf(start)
            if (origin == null || origin != originOf(page)) return null
            val display = manifest.text("display")?.takeIf { it in DISPLAYS } ?: return null
            val name = cleanName(manifest.text("name") ?: manifest.text("short_name") ?: return null)
            if (name.isEmpty()) return null
            val folder = start.bare().substringBeforeLast('/') + "/"
            val scope = manifest.text("scope")?.bare()?.takeIf { valid(start, it) } ?: folder
            if (!valid(start, scope)) return null
            val id = shortcutId("$origin ${manifest.text("id") ?: start}")
            return SiteApp(id, name, start, scope, display, manifest.colour("theme_color"))
        }

        // the launcher hands this back long after it was written, so it's checked again
        fun from(intent: Intent): SiteApp? {
            val start = intent.dataString ?: return null
            val scope = intent.getStringExtra(SITE_SCOPE) ?: return null
            val id = intent.getStringExtra(SITE_ID)?.takeIf(ID::matches) ?: return null
            val display = intent.getStringExtra(SITE_DISPLAY)?.takeIf { it in DISPLAYS } ?: return null
            if (!valid(start, scope)) return null
            val theme = if (intent.hasExtra(SITE_THEME)) intent.getIntExtra(SITE_THEME, 0) or OPAQUE else null
            return SiteApp(id, intent.getStringExtra(SITE_NAME) ?: hostOf(start), start, scope, display, theme)
        }
    }
}

private const val OPAQUE = 0xFF shl 24

private fun String.bare() = substringBefore('#').substringBefore('?')
private fun JSONObject.text(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }
// geckoview has already turned #rrggbbaa into android's #aarrggbb
private fun JSONObject.colour(key: String): Int? =
    text(key)?.let { runCatching { android.graphics.Color.parseColor(it) or OPAQUE }.getOrNull() }

// gecko gives purpose and sizes as lists, a manifest itself has them as one spaced string
private fun JSONObject.words(key: String): List<String> = when (val v = opt(key)) {
    is JSONArray -> (0 until v.length()).map { v.optString(it) }
    is String -> v.split(' ')
    else -> emptyList()
}.map { it.lowercase() }.filter { it.isNotEmpty() }

// control characters and the ones that flip text direction could make a name read as something else
private fun cleanName(raw: String) = raw
    .filterNot { it in '\u200E'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
    .replace(Regex("[\\s\\p{Cc}]+"), " ").trim().take(45).trimEnd { it.isHighSurrogate() }

private fun shortcutId(key: String) = WebPush.instanceOf(key)

private fun Tab.siteApp(): SiteApp? = if (private || group != null) null else webAppManifest?.let { SiteApp.of(it, url) }

// ---- adding to the home screen -------------------------------------------------------

// the name for an "install" row, null when this page can't be installed. private and group tabs never can: an
// installed site runs with the ordinary cookies, and its start address may have been made for the group's login
fun Tab.installableName(): String? = siteApp()?.name

// asks the launcher to pin the page on screen, or with install the site it belongs to, in a window of its own
fun Browser.pinSite(tab: Tab, install: Boolean) {
    val url = tab.url
    val app = if (install) tab.siteApp() else null
    // the menu hides these already. a pinned page always opens with the ordinary cookies, so it can't come from a
    // private or group tab
    if (active !== tab || tab.private || tab.group != null || !isHttp(url) || tab.host.isBlank() || install && app == null) {
        message = if (install) "This page can’t be installed" else "This page can’t go on the home screen"
        return
    }
    if (url.length > MAX_ADDRESS && app == null) {
        message = "This page’s address is too long for a shortcut"
        return
    }
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) {
        message = "Your launcher doesn’t support shortcuts"
        return
    }
    val host = tab.host
    val label = app?.name ?: cleanName(tab.title).ifEmpty { host }
    val manifest = tab.webAppManifest
    val size = (108 * activity.resources.displayMetrics.density).roundToInt()
    activity.lifecycleScope.launch {
        val slow = launch { delay(700); message = "Getting the site’s icon" }
        val icon = try {
            findIcon(runtime, url, manifest, size)
        } finally {
            slow.cancel()
        }
        val art = withContext(Dispatchers.Default) {
            icon?.let { runCatching { iconArt(it, size) }.getOrNull() } ?: letterArt(label, host, size)
        }
        val id = app?.id ?: shortcutId("link $url")
        if (app != null) withContext(Dispatchers.IO) { runCatching { keepTaskIcon(activity.applicationContext, id, art) } }
        val info = ShortcutInfoCompat.Builder(activity, id)
            .setShortLabel(label.take(24).trimEnd { it.isHighSurrogate() })
            .setLongLabel(label)
            .setIcon(IconCompat.createWithAdaptiveBitmap(art))
            .setIntent(app?.intent(activity) ?: Intent(Intent.ACTION_VIEW, Uri.parse(url), activity, MainActivity::class.java))
            .build()
        // nothing suspends from here on. the launcher's dialog mustn't land over another page or another app
        val same = active === tab && tab.url == url && !tab.private && tab.group == null && (app == null || tab.siteApp() == app)
        if (!same || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            message = "You left the page before it was added"
            return@launch
        }
        // android keeps the old name and icon of a shortcut that is already pinned unless it's updated first
        runCatching { ShortcutManagerCompat.updateShortcuts(activity, listOf(info)) }
        val asked = runCatching { ShortcutManagerCompat.requestPinShortcut(activity, info, null) }.getOrDefault(false)
        if (!asked) message = "Couldn’t add it to the home screen"
    }
}

private fun iconFolder(context: Context) = File(context.filesDir, "site-icons")
private fun iconFile(context: Context, id: String) = File(iconFolder(context), "$id.png")

// the launcher owns the pinned icon and won't give it back, so recents needs a copy. android doesn't say when a
// shortcut is removed, so copies nobody has pinned any more go the next time one is added
private fun keepTaskIcon(context: Context, id: String, art: Bitmap) {
    val folder = iconFolder(context).apply { mkdirs() }
    runCatching {
        val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { "${it.id}.png" }
        folder.listFiles()?.forEach { if (it.name !in pinned) it.delete() }
    }
    val side = art.width * 2 / 3
    val inset = (art.width - side) / 2f
    val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(-inset, -inset) })
        }
    }
    Canvas(out).drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), side * 0.24f, side * 0.24f, paint)
    iconFile(context, id).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

// ---- icons ---------------------------------------------------------------------------

private class SiteIcon(val bitmap: Bitmap, val maskable: Boolean)
private class IconLink(val url: String, val maskable: Boolean, val size: Int)

// maskable first, then the smallest that's still sharp, then the largest of the small ones
private fun manifestIcons(manifest: JSONObject?): List<IconLink> {
    val icons = manifest?.optJSONArray("icons") ?: return emptyList()
    return (0 until minOf(icons.length(), 50)).mapNotNull { icons.optJSONObject(it) }.mapNotNull { icon ->
        val src = icon.text("src") ?: return@mapNotNull null
        // android can't decode svg
        if (icon.text("type")?.contains("svg") == true || src.bare().endsWith(".svg", true)) return@mapNotNull null
        val purpose = icon.words("purpose")
        val maskable = "maskable" in purpose
        if (purpose.isNotEmpty() && !maskable && "any" !in purpose) return@mapNotNull null
        IconLink(src, maskable, icon.words("sizes").maxOfOrNull { it.substringBefore('x').toIntOrNull() ?: 0 } ?: 0)
    }.sortedWith(compareBy<IconLink>({ it.size < 96 }, { !it.maskable }, { it.size < 192 }, { if (it.size < 192) -it.size else it.size })).take(3)
}

// straight from the site and only when someone asks to pin it. no cookies go along and nothing is cached
private suspend fun findIcon(runtime: GeckoRuntime, page: String, manifest: JSONObject?, size: Int): SiteIcon? {
    val origin = originOf(page) ?: return null
    // a page on http, like a home server, may only offer icons from itself
    fun allowed(url: String) = url.startsWith("https://") || url.startsWith("$origin/")
    val executor = GeckoWebExecutor(runtime)
    val until = SystemClock.elapsedRealtime() + ICON_BUDGET_MS
    val links = manifestIcons(manifest) + IconLink("$origin/apple-touch-icon.png", false, 0) + IconLink("$origin/favicon.ico", false, 0)
    for (link in links) {
        if (!allowed(link.url) || link.url.length > MAX_ADDRESS) continue
        if (SystemClock.elapsedRealtime() >= until) return null
        executor.icon(link.url, size, until)?.let { return SiteIcon(it, link.maskable) }
    }
    return null
}

// null for anything that goes wrong, only a cancellation is thrown. redirects aren't followed, one could lead somewhere
// the page couldn't have named itself
private suspend fun GeckoWebExecutor.icon(url: String, size: Int, until: Long): Bitmap? {
    val settled = CompletableDeferred<Unit>()
    var response: WebResponse? = null
    var gone = false
    // gecko throws for an address it can't use. nothing in here suspends, so this can't swallow a cancellation
    runCatching {
        val request = WebRequest.Builder(url).header("Accept", "image/png,image/webp,image/*;q=0.8")
            .cacheMode(WebRequest.CACHE_MODE_NO_STORE).build()
        fetch(request, GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS).accept({ r ->
            if (gone) runCatching { r?.body?.close() } else response = r
            settled.complete(Unit)
        }, { settled.complete(Unit) })
    }.onFailure { settled.complete(Unit) }
    try {
        withTimeoutOrNull(until - SystemClock.elapsedRealtime()) { settled.await() }
        val r: WebResponse = response ?: return null
        if (r.statusCode != 200) return null
        return withContext(Dispatchers.IO) {
            runCatching { r.bytes(until) { isActive }?.let { decodeIcon(it, size) } }.getOrNull()
        }
    } finally {
        // gecko holds the connection open until the stream is closed, even for an answer that comes too late
        gone = true
        runCatching { response?.body?.close() }
    }
}

// the clock is checked between reads as well, a server that drips bytes never trips the read timeout
private fun WebResponse.bytes(until: Long, wanted: () -> Boolean): ByteArray? {
    val input = body ?: return null
    setReadTimeoutMillis(2_000)
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
        if (out.size() > MAX_ICON_BYTES || SystemClock.elapsedRealtime() > until || !wanted()) return null
    }
}

// the header is read first, so a small file that unpacks into a huge picture is turned away or sampled down
private fun decodeIcon(bytes: ByteArray, size: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val small = minOf(options.outWidth, options.outHeight)
    val large = max(options.outWidth, options.outHeight)
    // under 32 the site's first letter looks better
    if (small < 32 || large > 4096) return null
    options.inJustDecodeBounds = false
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    options.inSampleSize = 1
    while (large / (options.inSampleSize * 2) >= size) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

// adaptive icons are 108 units wide, launchers cut their shape out of the middle 72
private fun iconArt(icon: SiteIcon, size: Int): Bitmap {
    val bitmap = icon.bitmap
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val edge = cornerColour(bitmap)
    canvas.drawColor(edge ?: plateFor(bitmap))
    val part = when {
        // drawn to be cut, so its edges meet the launcher's shape
        icon.maskable -> 72f / 108
        // 50 fits inside a circle of 72, so no shape clips it. a tiny favicon stays smaller than it is blurry
        max(bitmap.width, bitmap.height) < 72 -> 36f / 108
        else -> 50f / 108
    }
    val scale = size * part / max(bitmap.width, bitmap.height)
    val w = bitmap.width * scale / 2
    val h = bitmap.height * scale / 2
    val middle = size / 2f
    canvas.drawBitmap(bitmap, null, RectF(middle - w, middle - h, middle + w, middle + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    return out
}

// the same letter on the same colour as the site's tile inside franken
private fun letterArt(label: String, host: String, size: Int): Bitmap {
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(siteColor(host).toArgb())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = size * 0.3f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    val text = label.trim().ifEmpty { host }
    val letter = String(Character.toChars(text.codePointAt(0))).uppercase()
    canvas.drawText(letter, size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return out
}

// a solid picture carries on to the edge of the icon in its own background colour
private fun cornerColour(b: Bitmap): Int? {
    val corners = listOf(b.getPixel(0, 0), b.getPixel(b.width - 1, 0), b.getPixel(0, b.height - 1), b.getPixel(b.width - 1, b.height - 1))
    val first = corners[0]
    val same = corners.all { c -> c ushr 24 == 0xFF && listOf(16, 8, 0).all { abs((c shr it and 0xFF) - (first shr it and 0xFF)) < 16 } }
    return first.takeIf { same }
}

// white, unless the logo itself is nearly white and would vanish
private fun plateFor(b: Bitmap): Int {
    val small = Bitmap.createScaledBitmap(b, 16, 16, true)
    var light = 0.0
    var total = 0.0
    for (x in 0 until 16) for (y in 0 until 16) {
        val c = small.getPixel(x, y)
        val alpha = (c ushr 24) / 255.0
        light += alpha * android.graphics.Color.luminance(c)
        total += alpha
    }
    return if (total > 0 && light / total > 0.88) 0xFF202421.toInt() else android.graphics.Color.WHITE
}

// ---- an installed site ------------------------------------------------------------------

// one page of an installed site. a second one is a window the first opened, like a sign-in or payment popup
private class SitePage(val session: GeckoSession, url: String) {
    var url by mutableStateOf(url)
    var canBack by mutableStateOf(false)
    var secure by mutableStateOf<Boolean?>(null)
    var fullscreen by mutableStateOf(false)
    // its content process went away
    var gone by mutableStateOf(false)
    var state: GeckoSession.SessionState? = null
    // showed a real address at least once. until then url and state are what it's meant to open
    var started by mutableStateOf(false)
    // the blocker wasn't ready in time, so nothing was opened
    var refused by mutableStateOf(false)
    // counts what was asked for, so only the latest opens after a wait
    var asks = 0
    var lastGesture = 0L
}

// an installed site in its own task, without the browser around it. it shares the ordinary cookies and the blocker,
// and touches nothing the browser owns: no tabs, no history and no runtime delegates. the address shows
// whenever the page isn't the installed site, or isn't secure
class SiteActivity : ComponentActivity() {
    private val franken get() = application as FrankenApp
    private val store get() = franken.store
    private var site by mutableStateOf<SiteApp?>(null)
    private val pages = mutableStateListOf<SitePage>()
    private lateinit var runtime: GeckoRuntime
    private lateinit var blocker: Blocker
    private lateinit var view: GeckoView

    private var permissionAsk by mutableStateOf<PermissionAsk?>(null)
    private var androidAsk: AndroidAsk? = null
    // a cancelled dialog reports nothing at all, so the result is ignored and what is granted now decides
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { settleAndroid() }

    private var picked: ((List<Uri>) -> Unit)? = null
    private val oneFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { gotFiles(listOfNotNull(it)) }
    private val manyFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { gotFiles(it) }
    private val uploads by lazy { File(cacheDir, "$UPLOADS/${UUID.randomUUID()}") }

    private var asking: PendingPrompt? = null
    private var choosing: PendingPrompt? = null
    private var dialog: AlertDialog? = null

    private var playing: GeckoSession? = null
    // tab ids count up from zero and read aloud is -1. set once, because a closing activity no longer knows its task
    private var mediaOwner = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = SiteApp.from(intent)
        if (app == null) {
            toast("This shortcut is damaged. Add the site again.")
            finishAndRemoveTask()
            return
        }
        site = app
        mediaOwner = -2L - taskId
        runtime = franken.ensureRuntime()
        franken.preloadProcesses()
        blocker = franken.blocker!!
        // set while the browser is open, which has made these choices already
        if (franken.toast == null) applyPrivacy()
        sweepUploads()
        view = BrowserView(this)

        val savedUrl = savedInstanceState?.getString("url")
        val state = savedInstanceState?.getString("state")?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }
        start(savedUrl ?: app.start, state)

        onBackPressedDispatcher.addCallback(this) { back() }
        setContent {
            val current = site ?: return@setContent
            FrankenTheme(store.settings.theme) { dark ->
                Screen(current, dark)
                permissionAsk?.let { PermissionDialog(it) }
            }
        }
        describeTask(app)
    }

    // the icon was tapped again. the page stays where it was, only what the site says about itself is refreshed
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val app = SiteApp.from(intent) ?: return
        setIntent(intent)
        site = app
        describeTask(app)
    }

    override fun onStart() {
        super.onStart()
        if (pages.lastOrNull()?.gone == true) revive() else pages.lastOrNull()?.session?.setActive(true)
    }

    override fun onStop() {
        super.onStop()
        pages.forEach { if (it.session !== playing) it.session.setActive(false) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val page = pages.firstOrNull() ?: return
        if (store.settings.clearOnExit || !isHttp(page.url)) return
        // android limits what an activity may hand over. a long history starts again from the address, a page with a
        // huge address from the site's own start
        val room = MAX_SAVED_STATE - page.url.length
        if (room < 0) return
        outState.putString("url", page.url)
        page.state?.toString()?.takeIf { it.length <= room }?.let { outState.putString("state", it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        // only a damaged shortcut gets here without one, and it never opened anything
        if (!::view.isInitialized) return
        androidAsk?.let { androidAsk = null; it.done(false) }
        dismissQuestions()
        MediaService.stop(applicationContext, mediaOwner)
        view.releaseSession()
        pages.forEach { it.session.close() }
        val copies = uploads
        thread { copies.deleteRecursively() }
    }

    // the user's settings as Browser.applyRuntimeSettings sets them. without them a site opened before the browser
    // would skip encrypted dns and https-only
    private fun applyPrivacy() {
        val s = store.settings
        runtime.settings.apply {
            setForceUserScalableEnabled(s.forceZoom)
            setPreferredColorScheme(
                when (s.theme) {
                    ThemeMode.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
                    ThemeMode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
                    ThemeMode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
                },
            )
            setAllowInsecureConnections(if (s.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
            val dns = s.dns.uri
            if (dns != null) {
                setTrustedRecursiveResolverUri(dns)
                setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
            } else {
                setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
            }
        }
    }

    // name and icon in recents, so the site doesn't look like a second franken
    private fun describeTask(app: SiteApp) {
        lifecycleScope.launch {
            val icon = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(iconFile(applicationContext, app.id).path) }
            // the builder that replaced this only takes resource icons
            @Suppress("DEPRECATION") val description = ActivityManager.TaskDescription(app.name, icon, app.theme ?: 0)
            setTaskDescription(description)
        }
    }

    // ---- pages ----------------------------------------------------------------

    private fun makePage(url: String): SitePage {
        val mode = when (site?.display) {
            "fullscreen" -> GeckoSessionSettings.DISPLAY_MODE_FULLSCREEN
            "minimal-ui" -> GeckoSessionSettings.DISPLAY_MODE_MINIMAL_UI
            else -> GeckoSessionSettings.DISPLAY_MODE_STANDALONE
        }
        val session = GeckoSession(
            GeckoSessionSettings.Builder()
                .useTrackingProtection(true)
                .suspendMediaWhenInactive(false)
                .displayMode(mode)
                .build(),
        )
        return SitePage(session, url).also(::wire)
    }

    private fun start(url: String, state: GeckoSession.SessionState?, at: Int = 0) {
        // history whose current page isn't the saved one is from a moment earlier, the address wins
        val history = state?.takeIf { s -> runCatching { s.isNotEmpty() && s.getOrNull(s.currentIndex)?.uri == url }.getOrDefault(false) }
        val page = makePage(url)
        if (at < pages.size) pages[at] = page else pages.add(page)
        page.state = history
        page.session.open(runtime)
        load(page)
    }

    // a page's first load, and again when a tap retries it. loadUri waits at the gate in onLoadRequest
    private fun load(page: SitePage) {
        val history = page.state ?: return page.session.loadUri(page.url)
        gated(page) { page.session.restoreState(history) }
    }

    // gecko doesn't ask onLoadRequest about history or a reload
    private fun gated(page: SitePage, go: () -> Unit) {
        val open = gate(page)
        if (blocker.holding) open.accept { if (it == AllowOrDeny.ALLOW) go() } else go()
    }

    private fun goBack(page: SitePage) = gated(page) { page.session.goBack() }

    private fun reload(page: SitePage) = when {
        page.gone -> revive()
        page.refused -> load(page)
        // nothing to reload yet, and it would take the place of the load that's waiting. a popup starts out blank too
        !page.started || page.url == "about:blank" -> {}
        else -> gated(page) { page.session.reload() }
    }

    // holds a page until ads are blocked. a refused one only tries again from a tap
    private fun gate(page: SitePage): GeckoResult<AllowOrDeny> {
        page.refused = false
        val ask = ++page.asks
        fun current() = page.session.isOpen && page.asks == ask
        val open = blocker.gate {
            when {
                !current() -> {}
                page === pages.firstOrNull() && !page.started -> page.refused = true
                // what's on screen stays there
                visible(page.session) -> toast("Ad blocking didn’t start, so the page wasn’t opened. Try again.")
            }
        }
        return if (blocker.holding) open.map { if (current()) it else AllowOrDeny.DENY } else open
    }

    private fun revive() {
        val page = pages.lastOrNull() ?: return
        start(page.url.takeIf(::isHttp) ?: site?.start ?: return, page.state, pages.lastIndex)
        pages.last().session.setActive(true)
    }

    private fun closePage(page: SitePage) {
        if (page === pages.firstOrNull()) return finishAndRemoveTask()
        if (!pages.remove(page)) return
        stopMedia(page.session)
        dismissQuestions(page.session)
        page.session.close()
        if (pages.last().gone) revive()
        else pages.last().session.setActive(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    // android or a bug took the page's process. a popup is no use without the page it was talking to
    private fun lost(page: SitePage, crashed: Boolean) {
        if (page !in pages) return
        stopMedia(page.session)
        if (page !== pages.first()) return closePage(page)
        dismissQuestions(page.session)
        page.gone = true
        page.fullscreen = false
        if (!crashed && page === pages.last() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) revive()
    }

    // the site asks for this when its notification is tapped, which opened the browser first. nothing else brings it
    // forward, and the tap is only used up once there's a task to show
    private fun comeForward(page: SitePage) {
        val own = taskId
        if (own == -1 || !page.started || page.gone || !page.session.isOpen || !onScreen(page.session)) return
        // android throws for a task that has just gone. id is -1 for one with no activity left, which would be
        // relaunched, and the taskId that replaced it needs android 10
        @Suppress("DEPRECATION")
        val task = runCatching { getSystemService(ActivityManager::class.java).appTasks.find { it.taskInfo?.id == own } }.getOrNull() ?: return
        if (WebNotifier.takeFocus(page.session, page.url)) runCatching { task.moveToFront() }
    }

    private fun back() {
        val page = pages.lastOrNull() ?: return finishAndRemoveTask()
        when {
            page.fullscreen -> page.session.exitFullScreen()
            page.canBack && !page.gone -> goBack(page)
            page !== pages.first() -> closePage(page)
            // like any other app, back at the start leaves it as it is
            else -> moveTaskToBack(true)
        }
    }

    private fun wire(page: SitePage) {
        val s = page.session
        s.contentDelegate = object : ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) = closePage(page)
            override fun onCrash(session: GeckoSession) = lost(page, crashed = true)
            override fun onKill(session: GeckoSession) = lost(page, crashed = false)
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) = download(response)
            override fun onFocusRequest(session: GeckoSession) = comeForward(page)

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (fullScreen && !onScreen(session)) return session.exitFullScreen()
                page.fullscreen = fullScreen
                if (!fullScreen) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                // the bar with the address goes away, so say whose page this is
                else if (site?.contains(page.url) != true) toast("${addressOf(page.url)} is full screen. Press back to leave.")
            }
        }

        s.navigationDelegate = object : NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                val now = url.orEmpty()
                // every session reports a blank page before its first one. a popup's is kept, since the page that
                // opened it can write anything there while the real address loads
                if (now == "about:blank" && !page.started && page === pages.firstOrNull()) return
                // gecko never takes a question back, so the last site's would stay up over this one
                if (page.started && originOf(page.url) != originOf(now)) dismissQuestions(session)
                page.started = true
                page.url = now
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { page.canBack = canGoBack }

            override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val uri = request.uri
                if (request.hasUserGesture) page.lastGesture = SystemClock.elapsedRealtime()
                // gecko can create a window before it has an address
                if (uri.isEmpty() && request.target == NavigationDelegate.TARGET_WINDOW_NEW) return GeckoResult.allow()
                val scheme = uri.substringBefore(':').lowercase()
                // gecko stops everything else until a new window is answered, so that isn't held. its own session asks again
                if (scheme == "http" || scheme == "https") {
                    return if (request.target == NavigationDelegate.TARGET_WINDOW_NEW) GeckoResult.allow() else gate(page)
                }
                if (scheme in setOf("about", "data", "blob", "javascript")) return GeckoResult.allow()
                // another app opens from a tap or a redirect soon after one, like a bank's approval step. addresses
                // inside the phone or the browser never do
                val local = scheme in setOf("file", "content", "resource", "chrome", "jar", "moz-extension", "view-source")
                val recent = page.lastGesture > 0 && SystemClock.elapsedRealtime() - page.lastGesture < 60_000
                if (!local && recent) openExternal(page, uri)
                return GeckoResult.deny()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val popup = makePage("about:blank")
                // gecko opens the session itself after this returns, so it isn't shown before then
                view.post {
                    if (isDestroyed) return@post popup.session.close()
                    pages.lastOrNull()?.session?.let {
                        dismissQuestions(it)
                        if (it !== playing) it.setActive(false)
                    }
                    pages.add(popup)
                    popup.session.setActive(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                }
                return GeckoResult.fromValue(popup.session)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? =
                GeckoResult.fromValue(errorPage(uri.orEmpty(), error))
        }

        s.progressDelegate = object : ProgressDelegate {
            override fun onSecurityChange(session: GeckoSession, info: ProgressDelegate.SecurityInformation) {
                if (page.started) page.secure = info.isSecure
            }

            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                // the blank page before the first one would replace the history that's waiting to be restored
                if (page.started) page.state = state
            }
        }

        s.mediaSessionDelegate = object : MediaSession.Delegate {
            private fun report(session: GeckoSession, media: MediaSession, on: Boolean) {
                val app = site ?: return
                MediaService.play(applicationContext, mediaOwner, false, SiteMedia(media), on, page = app.name, site = addressOf(page.url))
                playing = if (on) session else null
            }
            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) = report(session, mediaSession, true)
            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (playing === session) report(session, mediaSession, false)
            }
            override fun onPositionState(session: GeckoSession, mediaSession: MediaSession, state: MediaSession.PositionState) =
                MediaService.position(applicationContext, mediaOwner, state.duration, state.position, state.playbackRate)
            override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) =
                MediaService.metadata(applicationContext, mediaOwner, meta)
            override fun onStop(session: GeckoSession, mediaSession: MediaSession) = stopMedia(session)
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) = stopMedia(session)
            override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
                if (onScreen(session)) requestedOrientation = if (enabled && meta != null && meta.width > meta.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }

        s.permissionDelegate = permissions
        s.promptDelegate = prompts
    }

    private fun stopMedia(session: GeckoSession) {
        // another page of this site has taken over the notification
        if (playing != null && playing !== session) return
        playing = null
        MediaService.stop(applicationContext, mediaOwner)
    }

    private fun openExternal(page: SitePage, uri: String) {
        val intent = runCatching {
            if (uri.startsWith("intent:", true)) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        }.getOrNull() ?: return
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        // replaces the page's own flags, which could hand out access to franken's files
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        if (runCatching { startActivity(intent) }.isSuccess) return
        val fallback = intent.getStringExtra("browser_fallback_url")
        if (fallback != null && isHttp(fallback)) page.session.loadUri(fallback) else toast("No app can open this link")
    }

    private fun openInFranken(url: String) =
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    // the browser's own queue. it can have a question first, like a name already in use, and only the browser shows those
    private fun download(response: WebResponse) {
        if (response.statusCode !in 200..299 && response.statusCode != 0 || response.statusCode == 206 || response.body == null) {
            runCatching { response.body?.close() }
            return toast("Couldn’t download the file")
        }
        val type = response.header("Content-Type")?.substringBefore(';')?.trim()
        // a vague type mustn't replace the suffix the site gave the file
        val known = type?.takeIf { mimeOf("", it) != mimeOf("") }
        val name = fileName(URLUtil.guessFileName(response.uri, response.header("Content-Disposition"), known))
        val item = Transfer(name, mimeOf(name, type), downloadLink(response.uri), false, false, franken.transfers.folder)
        item.attach(response)
        franken.transfers.offer(item)
        startActivity(Intent(this, MainActivity::class.java).setAction(ACTION_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun errorPage(uri: String, error: WebRequestError): String {
        val host = TextUtils.htmlEncode(addressOf(uri))
        val (title, body) = when {
            error.category == WebRequestError.ERROR_CATEGORY_SECURITY ->
                "Not a safe connection" to "Franken couldn’t confirm this is really $host, so the page wasn’t opened."
            error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING ->
                "Dangerous page blocked" to "$host is reported for harmful or deceptive content."
            error.code == WebRequestError.ERROR_OFFLINE -> "You’re offline" to "Reconnect and try again."
            error.code == WebRequestError.ERROR_UNKNOWN_HOST -> "Can’t reach $host" to "Check your connection and try again."
            error.code == WebRequestError.ERROR_NET_TIMEOUT -> "$host took too long" to "Try again in a moment."
            else -> "Page didn’t load" to "Something went wrong reaching $host (error ${error.code})."
        }
        val retry = if (isHttp(uri)) """<a href="${TextUtils.htmlEncode(uri)}">Try again</a>""" else ""
        val html = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>$title</title><style>
            :root{color-scheme:light dark;--fg:#1b1c1a;--mute:#5d5f5a;--bg:#f7f7f5;--accent:#1f8a5b}
            @media (prefers-color-scheme:dark){:root{--fg:#e6e6e2;--mute:#a8aaa4;--bg:#121412;--accent:#5fc796}}
            body{font:16px/1.5 system-ui,sans-serif;margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;color:var(--fg);background:var(--bg)}
            main{max-width:460px;padding:24px}h1{font-size:22px;line-height:1.3;margin:0 0 8px;overflow-wrap:anywhere}p{margin:0 0 20px;color:var(--mute);overflow-wrap:anywhere}
            a{display:inline-flex;align-items:center;min-height:48px;padding:0 22px;border-radius:999px;background:var(--accent);color:var(--bg);font-weight:600;text-decoration:none}
            </style><main><h1>$title</h1><p>$body</p>$retry</main>"""
        return "data:text/html;base64," + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // ---- screen ---------------------------------------------------------------

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Screen(app: SiteApp, dark: Boolean) {
        val page = pages.lastOrNull() ?: return
        val outside = page.url !in app
        val bar = !page.fullscreen && (outside || page.secure == false || app.display == "minimal-ui")
        val immersive = page.fullscreen || (app.display == "fullscreen" && !bar)
        val surface = MaterialTheme.colorScheme.surface
        val strip = if (bar) surface else app.theme?.let { Color(it) } ?: surface
        LaunchedEffect(immersive) { hideBars(immersive) }
        LaunchedEffect(strip, dark) {
            val c = WindowCompat.getInsetsController(window, window.decorView)
            c.isAppearanceLightStatusBars = strip.luminance() > 0.4f
            c.isAppearanceLightNavigationBars = !dark
        }
        val density = LocalDensity.current
        // the keyboard's final height, so the page resizes once rather than on every frame
        val keyboard = WindowInsets.imeAnimationTarget.getBottom(density)
        val gestures = if (immersive) 0 else WindowInsets.navigationBars.getBottom(density)
        val bottom = with(density) { max(keyboard, gestures).toDp() }
        Column(Modifier.fillMaxSize().background(surface)) {
            if (!immersive) Spacer(Modifier.fillMaxWidth().background(strip).statusBarsPadding())
            val sides = if (immersive) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            Column(sides.weight(1f).padding(bottom = bottom)) {
                if (bar) SiteBar(app, page, outside)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { view },
                        update = { v ->
                            if (v.session !== page.session) {
                                if (v.session != null) v.releaseSession()
                                v.setSession(page.session)
                            }
                        },
                    )
                    when {
                        page.gone -> Stopped("This page stopped working", "Reload", ::revive)
                        page.started -> {}
                        page.refused -> Stopped("Ad blocking didn’t start, so the page wasn’t opened", "Try again") { load(page) }
                        blocker.holding && page === pages.first() -> Surface(
                            Modifier.align(Alignment.BottomCenter).padding(24.dp), shape = MaterialTheme.shapes.large, tonalElevation = 2.dp,
                        ) {
                            Text("Getting ad blocking ready", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SiteBar(app: SiteApp, page: SitePage, outside: Boolean) {
        val c = MaterialTheme.colorScheme
        val insecure = page.secure == false || !page.url.startsWith("https://", true)
        Surface(color = c.surface, modifier = Modifier.fillMaxWidth().height(BAR)) {
            Column {
                Row(Modifier.weight(1f).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        page !== pages.firstOrNull() -> BarButton(Icons.Outlined.Close, "Close this window") { closePage(page) }
                        outside -> BarButton(Icons.Outlined.Close, "Back to ${app.name}") { page.session.loadUri(app.start) }
                        else -> BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", enabled = page.canBack) { goBack(page) }
                    }
                    Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (insecure) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (insecure) "Not secure" else "Secure",
                            Modifier.size(14.dp), tint = if (insecure) c.error else c.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        // the end of a host is the part that says whose it is, so a long one loses its start
                        Text(addressOf(page.url), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    }
                    BarButton(Icons.Outlined.Refresh, "Reload") { reload(page) }
                    BarButton(Icons.Outlined.Public, "Open in Franken", enabled = isHttp(page.url)) { openInFranken(page.url) }
                }
                HorizontalDivider(color = c.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }

    @Composable
    private fun Stopped(what: String, button: String, again: () -> Unit) = Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(what, color = MaterialTheme.colorScheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Button(onClick = again) { Text(button) }
    }

    private fun hideBars(hide: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
    }

    // ---- permissions ----------------------------------------------------------

    // the page behind a question. an answer that comes after it closed or moved to another site isn't for it
    private inner class Asker(val session: GeckoSession?) {
        private val origin = current()
        val here get() = origin != null && current() == origin
        private fun current() = pages.find { it.session === session }?.let { originOf(it.url) }
    }

    private class AndroidAsk(val perms: List<String>, val page: Asker, val done: (Boolean) -> Unit)

    private fun missing(perms: List<String>) = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun requestAndroid(page: Asker, perms: List<String>, done: (Boolean) -> Unit) {
        val missing = missing(perms)
        if (missing.isEmpty()) return done(true)
        if (androidAsk != null || !visible(page.session)) return done(false)
        androidAsk = AndroidAsk(perms, page, done)
        if (runCatching { permissionLauncher.launch(missing.toTypedArray()) }.isFailure) settleAndroid()
    }

    private fun settleAndroid() {
        val ask = androidAsk ?: return
        // cleared first, the answer can lead straight to the next request
        androidAsk = null
        ask.done(missing(ask.perms).isEmpty() && ask.page.here)
    }

    // a site that's allowed can still need android's own permission. without it gecko is told to ask again, see Browser
    private fun withAndroid(page: Asker, perms: List<String>, answer: GeckoResult<Int>): GeckoResult<Int> = answer.then { v ->
        val result = GeckoResult<Int>()
        if (v == ContentPermission.VALUE_ALLOW) requestAndroid(page, perms) { ok ->
            result.complete(if (ok && page.here) v else ContentPermission.VALUE_PROMPT)
        } else result.complete(v)
        result
    }

    // the answers are the browser's own per site ones, so website settings in franken shows and changes them
    private fun ask(session: GeckoSession, host: String, keys: List<String>, label: (List<String>) -> String): GeckoResult<Int> {
        val saved = store.sitePerms[host].orEmpty()
        if (host.isBlank() || keys.any { saved[it] == BLOCK }) return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
        val pending = keys.filter { saved[it] != ALLOW }
        if (pending.isEmpty()) return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
        if (!onScreen(session)) return GeckoResult.fromValue(ContentPermission.VALUE_PROMPT)
        val result = GeckoResult<Int>()
        permissionAsk?.onAnswer(false, false)
        permissionAsk = PermissionAsk(host, label(pending), false, session) { allow, remember ->
            if (permissionAsk === this) permissionAsk = null
            if (remember) {
                store.sitePerms[host] = store.sitePerms[host].orEmpty() + pending.associateWith { if (allow) ALLOW else BLOCK }
                store.save()
            }
            result.complete(
                when {
                    allow -> ContentPermission.VALUE_ALLOW
                    remember -> ContentPermission.VALUE_DENY
                    // gecko writes a deny down for good, this one may be asked again
                    else -> ContentPermission.VALUE_PROMPT
                },
            )
        }
        return result
    }

    private val permissions = object : PermissionDelegate {
        override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
            val list = permissions?.toList().orEmpty()
            // gecko asks for the camera and microphone through whichever window it opened last, so those go by the page
            // on screen. the site itself is still asked about under its own session
            val device = list.any { it == Manifest.permission.CAMERA || it == Manifest.permission.RECORD_AUDIO }
            requestAndroid(Asker(if (device) pages.lastOrNull()?.session else session), list) { ok ->
                if (ok) callback.grant() else callback.reject()
            }
        }

        override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int> {
            val host = hostOf(perm.uri)
            fun one(key: String, label: String) = ask(session, host, listOf(key)) { label }
            return when (perm.permission) {
                PermissionDelegate.PERMISSION_GEOLOCATION -> withAndroid(
                    Asker(session),
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    one("location", "know your location"),
                )
                PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> withAndroid(
                    Asker(session),
                    if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList(),
                    one("notify", "send you notifications"),
                )
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE, PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE ->
                    GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
                PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ->
                    GeckoResult.fromValue(if (store.sitePerms[host]?.get("autoplay") == ALLOW) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
                PermissionDelegate.PERMISSION_XR -> GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> one("drm", "play protected (DRM) video")
                PermissionDelegate.PERMISSION_STORAGE_ACCESS -> one("storage", "use cookies while embedded on ${hostOf(perm.thirdPartyOrigin ?: "")}")
                PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS, PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS ->
                    one("localnet", "connect to devices on your network")
                else -> GeckoResult.fromValue(perm.value)
            }
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out PermissionDelegate.MediaSource>?,
            audio: Array<out PermissionDelegate.MediaSource>?,
            callback: PermissionDelegate.MediaCallback,
        ) {
            if (video?.isEmpty() == true || audio?.isEmpty() == true || (video == null && audio == null)) return callback.reject()
            val page = Asker(session)
            val wanted = listOfNotNull(video?.let { "camera" }, audio?.let { "microphone" })
            ask(session, hostOf(uri), wanted) { "use your " + it.joinToString(" and ") }.accept { v ->
                if (v == ContentPermission.VALUE_ALLOW && page.here) callback.grant(video?.firstOrNull(), audio?.firstOrNull()) else callback.reject()
            }
        }
    }

    // ---- questions from the page --------------------------------------------------

    private fun builder() = AlertDialog.Builder(this, dialogTheme())

    private fun dialogTheme(): Int {
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val dark = when (store.settings.theme) {
            ThemeMode.SYSTEM -> night == android.content.res.Configuration.UI_MODE_NIGHT_YES
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
        return if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    }

    // what the user is looking at. any other page gets a no, its question would sit over one that didn't ask
    private fun onScreen(session: GeckoSession) = !isFinishing && !isDestroyed && pages.lastOrNull()?.session === session

    // android's own dialogs and pickers would open over whatever app is in front now
    private fun visible(session: GeckoSession?) =
        session != null && onScreen(session) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    // everything still open, or only what one page asked
    private fun dismissQuestions(from: GeckoSession? = null) {
        permissionAsk?.takeIf { from == null || it.session === from }?.onAnswer(false, false)
        choosing?.takeIf { from == null || it.session === from }?.dismiss()
        asking?.takeIf { from == null || it.session === from }?.let { it.dismiss(); dialog?.dismiss() }
    }

    // a prompt throws when it's answered twice, so the answer is only made if there isn't one yet
    private fun PendingPrompt.answer(with: () -> PromptResponse) { if (!prompt.isComplete) done(with()) }

    // a second dialog for the same question, like a time after a date, takes the first one's place
    private fun show(ask: PendingPrompt, next: AlertDialog): GeckoResult<PromptResponse> {
        if (!onScreen(ask.session)) {
            ask.dismiss()
            return ask.result
        }
        if (asking !== ask) asking?.dismiss()
        asking = ask
        val old = dialog
        dialog = next
        old?.dismiss()
        next.setOnDismissListener { if (dialog === next) { dialog = null; ask.dismiss() } }
        ask.prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) {
                ask.dismiss()
                if (asking === ask) dialog?.dismiss()
            }
        }
        next.show()
        return ask.result
    }

    private fun pending(session: GeckoSession, prompt: PromptDelegate.BasePrompt) = PendingPrompt(prompt, GeckoResult(), session)

    private fun confirm(
        session: GeckoSession, prompt: PromptDelegate.BasePrompt, title: String?, text: String?, yes: String, no: String?,
        accept: () -> PromptResponse,
    ): GeckoResult<PromptResponse> {
        val ask = pending(session, prompt)
        val b = builder().setTitle(title?.ifBlank { null }).setMessage(text).setPositiveButton(yes) { _, _ -> ask.answer(accept) }
        if (no != null) b.setNegativeButton(no, null)
        return show(ask, b.create())
    }

    // anything not here, such as a colour picker or a folder upload, is dismissed by gecko
    private val prompts = object : PromptDelegate {
        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) =
            confirm(session, prompt, prompt.title, prompt.message, "OK", null) { prompt.dismiss() }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) =
            confirm(session, prompt, prompt.title, prompt.message, "OK", "Cancel") { prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE) }

        override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) =
            confirm(session, prompt, "Leave this page?", "Changes you made may not be saved.", "Leave", "Stay") { prompt.confirm(AllowOrDeny.ALLOW) }

        override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) =
            confirm(session, prompt, "Send the form again?", "This page needs to resend data you entered.", "Resend", "Cancel") {
                prompt.confirm(AllowOrDeny.ALLOW)
            }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> {
            val ask = pending(session, prompt)
            val b = builder()
            val field = EditText(b.context).apply {
                setText(prompt.defaultValue.orEmpty())
                isSingleLine = true
                contentDescription = prompt.message
            }
            b.setTitle(prompt.title?.ifBlank { null }).setMessage(prompt.message).setView(padded(b.context, field))
                .setPositiveButton("OK") { _, _ -> ask.answer { prompt.confirm(field.text.toString()) } }.setNegativeButton("Cancel", null)
            return show(ask, b.create())
        }

        override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt): GeckoResult<PromptResponse> {
            val ask = pending(session, prompt)
            val options = prompt.authOptions
            val onlyPassword = options.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
            val b = builder()
            fun field(label: String, value: String?, type: Int, autofill: String) = EditText(b.context).apply {
                hint = label
                inputType = InputType.TYPE_CLASS_TEXT or type
                setAutofillHints(autofill)
                setText(value.orEmpty())
            }
            val user = field("Username", options.username, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, android.view.View.AUTOFILL_HINT_USERNAME)
            val pass = field("Password", options.password, InputType.TYPE_TEXT_VARIATION_PASSWORD, android.view.View.AUTOFILL_HINT_PASSWORD)
            val fields = if (onlyPassword) padded(b.context, pass) else padded(b.context, user, pass)
            val where = options.uri?.let(::addressOf)?.ifBlank { null }
            b.setTitle(if (where != null) "Sign in to $where" else "Sign in").setMessage(prompt.message).setView(fields)
                .setPositiveButton("Sign in") { _, _ ->
                    ask.answer {
                        if (onlyPassword) prompt.confirm(pass.text.toString()) else prompt.confirm(user.text.toString(), pass.text.toString())
                    }
                }.setNegativeButton("Cancel", null)
            return show(ask, b.create())
        }

        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
            val ask = pending(session, prompt)
            fun flat(list: Array<PromptDelegate.ChoicePrompt.Choice>?): List<PromptDelegate.ChoicePrompt.Choice> =
                list.orEmpty().flatMap { listOf(it) + flat(it.items) }.filterNot { it.separator }
            val b = builder().setTitle(prompt.title?.ifBlank { null }).setNegativeButton("Cancel", null)
            if (prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                // a disabled option can't be greyed out in this list, so it isn't offered but keeps its state
                val (fixed, free) = flat(prompt.choices).filter { it.items == null }.partition { it.disabled }
                val on = BooleanArray(free.size) { free[it].selected }
                b.setMultiChoiceItems(free.map { it.label }.toTypedArray<CharSequence>(), on) { _, i, checked -> on[i] = checked }
                    .setPositiveButton("OK") { _, _ ->
                        val ids = fixed.filter { it.selected }.map { it.id } + free.filterIndexed { i, _ -> on[i] }.map { it.id }
                        ask.answer { prompt.confirm(ids.toTypedArray()) }
                    }
            } else {
                val choices = flat(prompt.choices)
                val rows = object : ArrayAdapter<String>(b.context, android.R.layout.simple_list_item_single_choice, choices.map { it.label }) {
                    override fun areAllItemsEnabled() = false
                    override fun isEnabled(position: Int) = choices[position].let { it.items == null && !it.disabled }
                    override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup) =
                        super.getView(position, convertView, parent).also { it.alpha = if (isEnabled(position)) 1f else 0.55f }
                }
                b.setSingleChoiceItems(rows, choices.indexOfFirst { it.selected }) { d, i ->
                    ask.answer { prompt.confirm(choices[i]) }
                    d.dismiss()
                }
            }
            return show(ask, b.create())
        }

        override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt): GeckoResult<PromptResponse> {
            val ask = pending(session, prompt)
            val given = prompt.defaultValue.orEmpty()
            val time = runCatching { LocalTime.parse(given.substringAfter('T')) }.getOrDefault(LocalTime.now())
            fun askTime(done: (String) -> Unit) = show(ask, TimePickerDialog(this@SiteActivity, dialogTheme(), { _, h, m ->
                done("%02d:%02d".format(java.util.Locale.ROOT, h, m))
            }, time.hour, time.minute, DateFormat.is24HourFormat(this@SiteActivity)))

            if (prompt.type == PromptDelegate.DateTimePrompt.Type.TIME) return askTime { ask.answer { prompt.confirm(it) } }
            val day = runCatching { LocalDate.parse(given.take(10).let { if (it.length == 7) "$it-01" else it }) }.getOrDefault(LocalDate.now())
            return show(ask, DatePickerDialog(this@SiteActivity, dialogTheme(), { _, y, m, d ->
                val date = LocalDate.of(y, m + 1, d)
                when (prompt.type) {
                    PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> askTime { ask.answer { prompt.confirm("${date}T$it") } }
                    PromptDelegate.DateTimePrompt.Type.MONTH -> ask.answer { prompt.confirm(date.toString().take(7)) }
                    PromptDelegate.DateTimePrompt.Type.WEEK -> ask.answer {
                        prompt.confirm("%04d-W%02d".format(java.util.Locale.ROOT, date.get(IsoFields.WEEK_BASED_YEAR), date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)))
                    }
                    else -> ask.answer { prompt.confirm(date.toString()) }
                }
            }, day.year, day.monthValue - 1, day.dayOfMonth))
        }

        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val ask = pending(session, prompt)
            if (prompt.type == PromptDelegate.FilePrompt.Type.FOLDER || picked != null || !visible(session)) {
                ask.dismiss()
                return ask.result
            }
            prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) = ask.dismiss()
            }
            choosing = ask
            // the files are for the page that asked. if it moves on behind the picker nothing is read or handed over
            fun page() = pages.last().url.substringBefore('#')
            val from = page()
            fun live() = !prompt.isComplete && onScreen(session) && page() == from
            picked = { uris ->
                if (uris.isEmpty() || !live()) ask.dismiss()
                else lifecycleScope.launch {
                    val batch = File(uploads, UUID.randomUUID().toString())
                    val files = withContext(Dispatchers.IO) { runCatching { copyIn(uris, batch) } }.getOrElse {
                        toast("Couldn’t read the selected files")
                        return@launch ask.dismiss()
                    }
                    if (live()) ask.done(prompt.confirm(this@SiteActivity, files))
                    else {
                        ask.dismiss()
                        withContext(Dispatchers.IO) { batch.deleteRecursively() }
                    }
                }
            }
            val types = Accept(prompt.mimeTypes).pickerTypes.ifEmpty { listOf("*/*") }.toTypedArray()
            val many = prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE
            if (runCatching { (if (many) manyFiles else oneFile).launch(types) }.isFailure) {
                picked = null
                toast("No app can pick a file")
                ask.dismiss()
            }
            return ask.result
        }

        override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
            if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss())
            val link = prompt.uri?.let { if (store.settings.cleanLinks) cleanUrl(it) else it }
            val text = listOfNotNull(prompt.text, link).filter { it.isNotBlank() }.joinToString("\n")
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, prompt.title)
            val shared = runCatching { startActivity(Intent.createChooser(send, null)) }.isSuccess
            return GeckoResult.fromValue(prompt.confirm(if (shared) PromptDelegate.SharePrompt.Result.SUCCESS else PromptDelegate.SharePrompt.Result.FAILURE))
        }
    }

    private fun padded(context: Context, vararg fields: EditText) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = (20 * resources.displayMetrics.density).roundToInt()
        setPadding(side, 0, side, 0)
        fields.forEach { addView(it) }
    }

    // ---- uploads --------------------------------------------------------------

    private fun gotFiles(uris: List<Uri>) {
        val done = picked
        picked = null
        done?.invoke(uris)
    }

    // gecko reads real files only, so it gets private copies that go when the site closes. the page learns the name and
    // contents, never where the file was
    private fun copyIn(uris: List<Uri>, batch: File): Array<Uri> {
        try {
            var room = minOf(cacheDir.usableSpace / 2, 1024L * 1024 * 1024)
            val files = Array(uris.size) { i ->
                // a folder each, two files can have the same name
                val file = File(File(batch, "$i").apply { mkdirs() }, contentResolver.describe(uris[i]).name)
                checkNotNull(contentResolver.openInputStream(uris[i])).use { input ->
                    file.outputStream().use { room -= input.copyBounded(it, room) }
                }
                Uri.fromFile(file)
            }
            // closed meanwhile, so onDestroy may have cleared up before this was written
            check(!isDestroyed)
            return files
        } catch (e: Exception) {
            batch.deleteRecursively()
            throw e
        }
    }

    // copies left by a process that was killed. only the first site in a process does this, so none are in use
    private fun sweepUploads() {
        if (swept) return
        swept = true
        val old = File(cacheDir, UPLOADS).listFiles() ?: return
        thread { old.forEach { it.deleteRecursively() } }
    }

    private companion object {
        const val UPLOADS = "site-uploads"
        var swept = false
    }
}

private class SiteMedia(private val m: MediaSession) : MediaControls {
    override fun play() = m.play()
    override fun pause() = m.pause()
    override fun stop() = m.stop()
    override fun seekTo(seconds: Double) = m.seekTo(seconds, false)
}

// the full host, www and port included, or for anything that isn't a web page what kind of address it is
private fun addressOf(url: String): String {
    if (!isHttp(url)) return url.substringBefore(',').take(40)
    val uri = Uri.parse(url)
    return uri.host.orEmpty() + if (uri.port != -1) ":${uri.port}" else ""
}
