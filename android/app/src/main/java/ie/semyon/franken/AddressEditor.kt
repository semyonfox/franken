package ie.semyon.franken

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.textclassifier.TextClassifier
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tab as TabIcon
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@Composable
fun EditAddress(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val store = b.store
    val initial = if (tab.isBlank || tab.url.startsWith("about:")) "" else tab.url
    var value by remember { mutableStateOf(initial) }
    // false while the field holds the page's address or pasted text, even in part
    var typed by remember { mutableStateOf(false) }
    val edit = { text: String, byHand: Boolean -> value = text; typed = byHand }
    val q = value.trim()
    val copiedLink = remember { hasCopiedLink(b.activity) }
    // private tabs only see private ones, and a group only its own, since the same site in another container is
    // another login
    fun switchable() = b.tabsIn(tab.private).filter { it !== tab && !it.isBlank && it.group == tab.group }
    // kept current while pages load or close behind the editor
    val openTabs by remember(q, tab) {
        derivedStateOf {
            if (q.isEmpty()) emptyList<Tab>()
            else switchable()
                .filter { it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true) }
                .sortedByDescending { it.lastUsed }
                .distinctBy { tabKey(it.url) }.take(3)
        }
    }
    val openKeys = openTabs.map { tabKey(it.url) }.toSet()
    // a private tab doesn't bring up where normal tabs have been, only what was saved on purpose
    val history = if (tab.private) emptyList<Link>() else store.history
    val suggestions = remember(q, openKeys) {
        if (q.isEmpty()) {
            // recent sites, one row each, so a run of searches doesn't fill the list with the same page
            history.asSequence().distinctBy { hostOf(it.url) }.take(6).toList()
        } else {
            // lazy, so a long history stops being scanned once eight matches are found
            (store.shortcuts.asSequence() + store.saved.asSequence() + history.asSequence())
                .filter { it.url.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
                .filter { tabKey(it.url) !in openKeys }
                .distinctBy { suggestionKey(it.url) }.take(8).toList()
        }
    }
    // the engine only hears words typed here that enter would send it anyway. addresses, keyword searches, pasted
    // text and everything in a private tab stay on the phone until they're submitted
    val ask = typed && q.isNotEmpty() && store.resolve(q) == store.searchUrl(q)
    val ideas = if (tab.private) emptyList<String>() else rememberSearchSuggestions(b, tab, if (ask) q else "")
    // optimistic: once typing settles, open the connection to whatever enter would load, so the
    // dns, tcp and tls handshakes are done before the tap. gecko ignores repeats for a host it's already connected to.
    // never for a site that's only a suggestion, which would tell it someone is there before it's chosen
    LaunchedEffect(q, typed) {
        if (!typed || tab.private || q.length < 3) return@LaunchedEffect
        delay(250)
        b.preconnect(q)
    }
    fun go(text: String) {
        ui.editing = false
        b.load(tab, text)
    }
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().background(c.background).statusBarsPadding().imePadding().navigationBarsPadding(),
    ) {
        val mic: (() -> Unit)? = if (b.activity.canVoiceSearch) ({ ui.editing = false; b.activity.voiceSearch() }) else null
        if (store.settings.barTop) EditRow(value, edit, tab.private, ::go, mic) { ui.editing = false }
        LazyColumn(Modifier.weight(1f), reverseLayout = !store.settings.barTop) {
            if (q.isEmpty() && copiedLink) item {
                SuggestionRow(Icons.Outlined.ContentPaste, "Go to the link you copied", "From the clipboard") {
                    copiedText(b.activity)?.let(::go)
                }
            }
            if (q.isNotEmpty()) {
                val site = store.keywordSearch(q)
                item {
                    if (site != null) SuggestionRow(Icons.Outlined.Search, "Search ${site.label} for “${site.query}”", "Keyword ${site.keyword}") { go(q) }
                    else SuggestionRow(Icons.Outlined.Search, "Search for “$q”", store.engineLabel) { go(store.searchUrl(q)) }
                }
            }
            items(openTabs) { t ->
                // the label goes first, a long address or large text would push it off the end
                SuggestionRow(Icons.Outlined.TabIcon, t.title.ifBlank { hostOf(t.url) }, "Switch to tab · ${shortUrl(t.url)}", MaterialTheme.colorScheme.primary) {
                    // asked again on the tap, the tab may have closed or changed group since this row was drawn.
                    // selecting a closed one would bring its page back to life outside the tab list
                    if (b.active === tab && t in switchable()) {
                        ui.editing = false
                        b.select(t)
                    }
                }
            }
            // the engine's ideas arrive late, so the closest local rows sit above them and don't move under a finger
            items(suggestions.take(3)) { l -> SuggestedPage(l, tab.private) { go(l.url) } }
            items(ideas) { idea ->
                // through searchUrl, so an idea that reads like an address or a keyword search is still searched
                SuggestionRow(Icons.Outlined.Search, idea, store.engineLabel) { go(store.searchUrl(idea)) }
            }
            items(suggestions.drop(3)) { l -> SuggestedPage(l, tab.private) { go(l.url) } }
        }
        if (!store.settings.barTop) EditRow(value, edit, tab.private, ::go, mic) { ui.editing = false }
    }
}

// like chrome's "link you copied". only the clip's description is read up front, which doesn't trigger android's
// clipboard access toast or reveal anything. the text itself is read when the row is tapped
private fun hasCopiedLink(ctx: Context): Boolean {
    val desc = ctx.getSystemService(ClipboardManager::class.java)?.primaryClipDescription ?: return false
    if (desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) return true
    if (Build.VERSION.SDK_INT < 31 || !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return false
    return desc.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
        desc.getConfidenceScore(TextClassifier.TYPE_URL) >= 0.5f
}

private fun copiedText(ctx: Context): String? =
    ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

// the same page reached with different tracking parameters counts once. titles differ between shortcuts and
// history, so they're not part of the key
private val TRACKING = Regex("^(utm_.*|fbclid|gclid|dclid|msclkid|mc_eid|igshid|ref|ref_src|si|ved|ei|sca_esv|oq|gs_lp|sclient|source|sourceid|client)$")

private fun suggestionKey(url: String): String {
    val u = Uri.parse(url)
    val query = runCatching { u.queryParameterNames }.getOrDefault(emptySet<String>())
        .filterNot { TRACKING.matches(it.lowercase()) }.sorted()
        .joinToString("&") { "$it=${u.getQueryParameter(it)}" }
    return (u.host.orEmpty().removePrefix("www.") + u.path.orEmpty().trimEnd('/') + "?" + query).lowercase()
}

// stricter for open tabs, where a row that's folded away is a tab you can't reach: two ports on a home server or two
// views of a web app are different tabs
private fun tabKey(url: String): String {
    val u = Uri.parse(url)
    return if (u.host.isNullOrEmpty()) url else "${suggestionKey(url)}:${u.port}#${u.fragment.orEmpty()}"
}

private fun shortUrl(url: String) = url.removePrefix("https://").removePrefix("www.")

@Composable
private fun SuggestedPage(l: Link, private: Boolean, onClick: () -> Unit) =
    // private rows are never from history, so they don't look like it either
    SuggestionRow(if (private) Icons.Outlined.Bookmarks else Icons.Outlined.History, l.title.ifBlank { hostOf(l.url) }, shortUrl(l.url), onClick = onClick)

@Composable
fun EditRow(value: String, onChange: (text: String, typed: Boolean) -> Unit, private: Boolean, go: (String) -> Unit, mic: (() -> Unit)?, cancel: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { cancel() }
        AddressField(value, onChange, private, go, Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(c.surfaceVariant))
        if (value.isNotEmpty()) BarButton(Icons.Outlined.Close, "Clear") { onChange("", true) }
        else if (mic != null) BarButton(Icons.Outlined.Mic, "Voice search") { mic() }
    }
}

// a platform EditText, because compose's text field can't scroll a long address while a selection handle or the
// cursor is held at its edge, so the hidden end could never be selected by dragging.
// typed is true once everything in the field came from the keyboard, so none of the address it opened with is left
@Composable
private fun AddressField(value: String, onChange: (text: String, typed: Boolean) -> Unit, private: Boolean, go: (String) -> Unit, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val fontSize = MaterialTheme.typography.bodyLarge.fontSize.value
    val change by rememberUpdatedState(onChange)
    val submit by rememberUpdatedState(go)
    val host = LocalView.current
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            var typed = false
            // paste, undo and redo bring text back that wasn't just typed
            var fromMenu = false
            object : EditText(ctx) {
                override fun onTextContextMenuItem(id: Int): Boolean {
                    fromMenu = true
                    // text copied from a page would bring its colours and sizes along
                    val done = super.onTextContextMenuItem(if (id == android.R.id.paste) android.R.id.pasteAsPlainText else id)
                    fromMenu = false
                    return done
                }
            }.apply {
                background = null
                val d = resources.displayMetrics.density
                setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
                textSize = fontSize
                hint = "Search or type an address"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_FULLSCREEN or
                    (if (private) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                // a single line field cuts text at 5000 characters otherwise, and some addresses are longer
                filters = emptyArray()
                setText(value)
                // everything selected but with the moving end at the start, so a long address opens on its domain
                setSelection(length(), 0)
                addTextChangedListener(object : TextWatcher {
                    var was = ""
                    var whole = false
                    var added = false
                    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                        was = s.toString()
                        whole = count == s.length
                        added = after > 0
                    }
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable) {
                        val now = s.toString()
                        // a keyboard can fix one letter by swapping the whole text, so replacing all of it only counts
                        // as starting afresh when most of the old text is gone. the selection can't tell the two
                        // apart, android moves it before the text changes
                        val kept = now.commonPrefixWith(was).length + now.commonSuffixWith(was).length
                        if (fromMenu && added) typed = false
                        else if (whole && (was.isEmpty() || now.isEmpty() || kept * 2 < was.length)) typed = true
                        change(now, typed)
                    }
                })
                setOnEditorActionListener { v, _, event ->
                    // a hardware enter arrives as key down and up, only the first one counts
                    if (event == null || event.action == KeyEvent.ACTION_DOWN) submit(v.text.toString())
                    true
                }
                post {
                    requestFocus()
                    context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
                }
            }
        },
        update = { v ->
            if (v.text.toString() != value) v.setText(value)
            v.setTextColor(c.onSurface.toArgb())
            v.setHintTextColor(c.onSurfaceVariant.toArgb())
            v.highlightColor = c.primary.copy(alpha = 0.4f).toArgb()
            if (Build.VERSION.SDK_INT >= 29) {
                listOf(v.textCursorDrawable, v.textSelectHandle, v.textSelectHandleLeft, v.textSelectHandleRight)
                    .forEach { it?.setTint(c.primary.toArgb()) }
            }
        },
        onRelease = { v ->
            // the field is already detached here and has no window of its own to name
            v.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(host.windowToken, 0)
        },
    )
}

@Composable
fun SuggestionRow(icon: ImageVector, title: String, sub: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
