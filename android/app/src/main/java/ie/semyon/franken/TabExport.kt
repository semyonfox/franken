package ie.semyon.franken

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Environment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDate
import kotlin.concurrent.thread

// ---- tab tools: share the open tabs, open a pasted list, close duplicates ------------------
// nothing here runs until the sheet is opened

private enum class TabListFormat(val ext: String, val mime: String) {
    TEXT("txt", "text/plain"),
    // text/plain for the file too, hardly any share target registers for text/markdown
    MARKDOWN("md", "text/plain"),
    HTML("html", "text/html"),
}

// share intents and the clipboard both travel through binder, which gives up somewhere under 1 MB.
// a longer list is shared as a file
private const val MAX_INLINE_CHARS = 100_000

// a pasted list longer than this is almost certainly a mistake, and every tab costs memory and a line in state.json
private const val MAX_PASTED_LINKS = 1000

private fun tabCount(n: Int) = if (n == 1) "1 tab" else "$n tabs"

// normal tabs only. private tabs never leave the browser this way
private fun exportableTabs(b: Browser): List<Tab> = b.store.tabs.filter { !it.private && !it.custom && isHttp(it.url) }

private val SPACES = Regex("\\s+")
private val MD_SPECIAL = Regex("[\\\\\\[\\]]")
private val MD_ESCAPED = Regex("""\\(.)""")

private fun tabLabel(t: Tab) = t.title.ifBlank { t.host.ifBlank { t.url } }.replace(SPACES, " ").trim()

private fun htmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun renderTabs(format: TabListFormat, tabs: List<Tab>): String = when (format) {
    TabListFormat.TEXT -> tabs.joinToString("\n") { it.url }
    TabListFormat.MARKDOWN -> tabs.joinToString("\n") { t ->
        val title = tabLabel(t).replace(MD_SPECIAL) { "\\" + it.value }
        // a bare bracket would end the link early in most markdown readers
        val url = t.url.replace("(", "%28").replace(")", "%29").replace(" ", "%20")
        "- [$title]($url)"
    }
    // the netscape bookmarks format, which is what every browser's bookmark import reads
    TabListFormat.HTML -> buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        append("    <DT><H3 ADD_DATE=\"${System.currentTimeMillis() / 1000}\">Franken tabs ${LocalDate.now()}</H3>\n    <DL><p>\n")
        tabs.forEach { t ->
            append("        <DT><A HREF=\"${htmlEscape(t.url)}\" ADD_DATE=\"${t.lastUsed / 1000}\">${htmlEscape(tabLabel(t))}</A>\n")
        }
        append("    </DL><p>\n</DL><p>\n")
    }
}

private fun shareTabList(b: Browser, format: TabListFormat) {
    val tabs = exportableTabs(b)
    if (tabs.isEmpty()) { b.message = "No open tabs to share"; return }
    val text = renderTabs(format, tabs)
    val subject = "${tabCount(tabs.size)} from Franken"
    if (format != TabListFormat.HTML && text.length <= MAX_INLINE_CHARS) {
        b.shareText(text, subject)
        return
    }

    val activity = b.activity
    val ctx = activity.applicationContext
    thread {
        // under Download/ in the app's external files, the one place the manifest's FileProvider already serves
        val uri = runCatching {
            val dir = File(checkNotNull(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)), "tab-export")
            dir.mkdirs()
            // the app that received an older export has long since read it
            val dayAgo = System.currentTimeMillis() - 86_400_000
            dir.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
            val file = File(dir, "franken-tabs-${LocalDate.now()}.${format.ext}")
            file.writeText(text)
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        }.getOrNull()
        activity.runOnUiThread {
            if (uri == null) { b.message = "Couldn't write the tabs file"; return@runOnUiThread }
            val send = Intent(Intent.ACTION_SEND).setType(format.mime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // the chooser only passes the read grant on for uris in the clip data
            send.clipData = ClipData.newRawUri(null, uri)
            runCatching { activity.startActivity(Intent.createChooser(send, null)) }
                .onFailure { b.message = "Couldn't share the tabs file" }
        }
    }
}

private fun copyTabList(b: Browser, format: TabListFormat) {
    val tabs = exportableTabs(b)
    if (tabs.isEmpty()) { b.message = "No open tabs to copy"; return }
    val copied = runCatching { copy(b.activity, renderTabs(format, tabs)) }.isSuccess
    b.message = if (copied) "Copied ${tabCount(tabs.size)}" else "Too many tabs to copy, share them instead"
}

// ---- open a pasted list --------------------------------------------------------------------

// [title](url), with one level of brackets allowed inside the url. an image link is not a page to open
private val PASTED_LINK = Regex(
    """(?<!!)\[((?:[^\]\\]|\\.)*)\]\(\s*<?(https?://(?:[^()\s<>]|\([^()\s]*\))+)>?[^)]*\)|https?://[^\s<>"']+""",
    RegexOption.IGNORE_CASE,
)
private val MD_IMAGE = Regex("""!\[[^\]]*\]\([^)]*\)""")
// a line that is only a domain, with or without a path. the same test the address bar uses
private val BARE_HOST = Regex("""^[^/\s:@]+\.[a-zA-Z]{2,}(:\d+)?(/\S*)?$""")
private val LIST_MARKER = Regex("""^([-*+\u2022]|\d+[.)])\s+""")

// sentence punctuation after a link isn't part of it, and neither is a bracket that was opened before it
private fun trimUrl(found: String): String {
    var u = found.trimEnd('.', ',', ';', ':', '!', '?')
    while (u.endsWith(')') && u.count { it == ')' } > u.count { it == '(' }) u = u.dropLast(1).trimEnd('.', ',', ';', ':', '!', '?')
    return u
}

// every http or https link in the text, in order, each address once. lines with nothing usable are skipped
// without complaint, so a list can be pasted with its headings and notes still in it
fun parseLinks(text: String): List<Link> {
    val out = LinkedHashMap<String, Link>()
    fun add(url: String, title: String) {
        val normal = url.substringBefore(':').lowercase() + url.substring(url.indexOf(':'))
        if (normal !in out) out[normal] = Link(normal, title)
    }
    text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
        for (m in PASTED_LINK.findAll(line.replace(MD_IMAGE, " "))) {
            if (m.groups[2] != null) {
                val title = m.groupValues[1].replace(MD_ESCAPED) { it.groupValues[1] }.trim()
                add(m.groupValues[2], if (isHttp(title)) "" else title)
            } else {
                val url = trimUrl(m.value)
                if (url.substringAfter("://").isNotEmpty()) add(url, "")
            }
        }
        val host = line.replace(LIST_MARKER, "")
        if (BARE_HOST.matches(host)) add("https://$host", "")
    }
    return out.values.toList()
}

// like restoreClosed: a tab that has an address and no session loads nothing until it is selected
private fun openLinks(b: Browser, links: List<Link>, private: Boolean) {
    b.store.tabs.addAll(links.map { Tab(b.store.newId(), private, it.url, it.title) })
    b.store.save()
}

// ---- duplicates ----------------------------------------------------------------------------

// closing a tab is harder to take back than hiding a suggestion, so this list only holds names that are
// tracking everywhere. the address bar's looser list (ref, source, client) would close tabs that differ
private val TRACKING_PARAMS = Regex(
    "^(utm_.*|fbclid|gclid|gclsrc|dclid|gbraid|wbraid|msclkid|yclid|twclid|ttclid|igshid|igsh|mc_cid|mc_eid|" +
        "mkt_tok|_ga|_gl|_hsenc|_hsmi|srsltid|ref_src|ref_url|oly_enc_id|oly_anon_id|vero_id|s_cid)$",
)

// si is a share id on these and an ordinary parameter everywhere else
private val SHARE_ID_HOSTS = Regex("(^|[./@])(youtube\\.com|youtu\\.be|spotify\\.com)(:\\d+)?$")

// two tabs with the same key show the same page
fun dedupeKey(url: String): String {
    val hash = url.indexOf('#')
    val fragment = if (hash < 0) "" else url.substring(hash + 1)
    val noFragment = if (hash < 0) url else url.substring(0, hash)
    val mark = noFragment.indexOf('?')
    val address = if (mark < 0) noFragment else noFragment.substring(0, mark)
    // scheme and host don't care about case. paths and query values do, video ids for one
    val slash = address.indexOf('/', address.indexOf("://") + 3)
    val origin = (if (slash < 0) address else address.substring(0, slash)).lowercase()
    val path = if (slash < 0) "/" else address.substring(slash)
    val shareId = SHARE_ID_HOSTS.containsMatchIn(origin)
    val query = if (mark < 0) "" else noFragment.substring(mark + 1).split('&').filter { p ->
        val name = p.substringBefore('=').lowercase()
        p.isNotEmpty() && !TRACKING_PARAMS.matches(name) && !(shareId && name == "si")
    }.joinToString("&")
    // "#/inbox" and "#!/inbox" are how single page apps name a page, so those are not a place on this one
    val route = if (fragment.startsWith("/") || fragment.startsWith("!")) "#$fragment" else ""
    return origin + path + (if (query.isEmpty()) "" else "?$query") + route
}

// the tabs to close: all but one of each set that shows the same page. the one kept is the active tab if it's
// among them, then a pinned one, then the most recently used
private fun duplicateTabs(b: Browser, private: Boolean): List<Tab> {
    val active = b.active
    val keepLast = compareBy<Tab>({ it === active }, { it.pinned }, { it.lastUsed })
    return b.store.tabs.filter { it.private == private && !it.custom && !it.isBlank }
        .groupBy { it.group to dedupeKey(it.url) }.values
        .flatMap { same -> same.sortedWith(keepLast).dropLast(1) }
}

// returns each closed tab with the index it had, lowest first, which is what reopenTabs needs
private fun closeDuplicates(b: Browser, private: Boolean): List<Pair<Int, Tab>> {
    val closed = duplicateTabs(b, private).map { b.store.tabs.indexOf(it) to it }.sortedBy { it.first }
    // not remembered as closed tabs. each one is still open in the tab that was kept, and the closed list
    // only holds fifty, so these would push out tabs that really are gone
    closed.forEach { (_, t) -> b.close(t, remember = false) }
    return closed
}

// the closed Tab objects keep their session state, so putting them back restores them lazily like any cold tab
private fun reopenTabs(b: Browser, closed: List<Pair<Int, Tab>>) {
    val tabs = b.store.tabs
    closed.forEach { (index, t) -> if (t !in tabs) tabs.add(index.coerceAtMost(tabs.size), t) }
    b.store.save()
}

// ---- the sheet -----------------------------------------------------------------------------

// private is the context the tab switcher is showing. pasted links open there and duplicates are closed there.
// sharing and copying always take the normal tabs
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabToolsSheet(b: Browser, dismiss: () -> Unit, private: Boolean = false) {
    var pasting by remember { mutableStateOf(false) }
    if (pasting) {
        PasteLinksDialog(b, private, dismiss)
        return
    }
    // counted once when the sheet opens, the lists themselves are built again when a row is tapped
    val shareable = remember { exportableTabs(b).size }
    val duplicates = remember { duplicateTabs(b, private).size }
    var closed by remember { mutableStateOf<List<Pair<Int, Tab>>?>(null) }
    val gone = closed
    val kind = if (private) "private " else ""

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.semantics { paneTitle = "Tab tools" }.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Tab tools",
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            // one node for both states, so its text changing is what a screen reader announces after a close
            Text(
                when {
                    gone != null -> "Closed ${gone.size} duplicate ${kind}${if (gone.size == 1) "tab" else "tabs"}. " +
                        "The most recently used tab for each page is still open."
                    shareable == 0 -> "No open pages to share. Private tabs are never included."
                    else -> "${tabCount(shareable)} to share or copy. Private tabs are never included."
                },
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (gone != null) {
                SheetRow("Undo") {
                    reopenTabs(b, gone)
                    b.message = "Reopened ${tabCount(gone.size)}"
                    dismiss()
                }
                SheetRow("Done") { dismiss() }
            } else {
                if (shareable > 0) {
                    SheetRow("Share as plain text") { shareTabList(b, TabListFormat.TEXT); dismiss() }
                    SheetRow("Share as Markdown links") { shareTabList(b, TabListFormat.MARKDOWN); dismiss() }
                    SheetRow("Share as a bookmarks file") { shareTabList(b, TabListFormat.HTML); dismiss() }
                    SheetRow("Copy as plain text") { copyTabList(b, TabListFormat.TEXT); dismiss() }
                    SheetRow("Copy as Markdown links") { copyTabList(b, TabListFormat.MARKDOWN); dismiss() }
                }
                SheetRow(if (private) "Open a list of links as private tabs" else "Open a list of links") { pasting = true }
                if (duplicates > 0) {
                    SheetRow("Close $duplicates duplicate ${kind}${if (duplicates == 1) "tab" else "tabs"}") {
                        closed = closeDuplicates(b, private)
                    }
                } else {
                    // laid out like a SheetRow, but there is nothing to tap
                    Text(
                        "No duplicate ${kind}tabs",
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 15.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 16.sp,
                    )
                }
            }
        }
    }
}

// a dialog and not a sheet, dialogs already move out of the keyboard's way
@Composable
private fun PasteLinksDialog(b: Browser, private: Boolean, dismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var emptyClipboard by remember { mutableStateOf(false) }
    val links = remember(text) { parseLinks(text) }
    val opening = links.take(MAX_PASTED_LINKS)
    val title = if (private) "Open links as private tabs" else "Open a list of links"
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.semantics { paneTitle = title },
        title = { Text(title, Modifier.semantics { heading() }) },
        text = {
            Column {
                OutlinedTextField(
                    text, { text = it; emptyClipboard = false },
                    label = { Text("Links, one per line") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4, maxLines = 8,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Text(
                    when {
                        emptyClipboard -> "There is no text on the clipboard."
                        text.isBlank() -> "Markdown links work too. Tabs load when you select them."
                        links.isEmpty() -> "No links found yet."
                        links.size > MAX_PASTED_LINKS -> "${links.size} links found. Only the first $MAX_PASTED_LINKS will open."
                        else -> "${links.size} ${if (links.size == 1) "link" else "links"} found."
                    },
                    Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // read on a tap and never before, so opening the dialog doesn't trip android's clipboard notice
                TextButton(onClick = {
                    val clip = b.activity.getSystemService(ClipboardManager::class.java)?.primaryClip
                        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(b.activity)?.toString().orEmpty().trim()
                    emptyClipboard = clip.isEmpty()
                    if (clip.isNotEmpty()) text = if (text.isBlank()) clip else text.trimEnd() + "\n" + clip
                }) { Text("Paste from clipboard") }
            }
        },
        confirmButton = {
            TextButton(enabled = opening.isNotEmpty(), onClick = {
                openLinks(b, opening, private)
                b.message = "Opened ${tabCount(opening.size)}. Each one loads when you select it."
                dismiss()
            }) { Text(if (opening.isEmpty()) "Open" else "Open ${tabCount(opening.size)}") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}
