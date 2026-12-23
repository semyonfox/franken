package ie.semyon.franken

import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val Link.day: LocalDate get() = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
private val Link.label get() = title.ifBlank { hostOf(url).ifBlank { url } }

// every word has to be somewhere in the title or address, in any order
private fun Link.matches(words: List<String>) = words.all { title.contains(it, true) || url.contains(it, true) }

private fun dayLabel(context: Context, time: Long, day: LocalDate, today: LocalDate): String = when {
    // saved without a time
    time <= 0 -> "Earlier"
    day == today -> "Today"
    day == today.minusDays(1) -> "Yesterday"
    // in the phone's language, with the year only when it isn't this one
    else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE)
}

/** every page visited in a normal tab. one tab's back and forward list is HistorySheet */
@Composable
fun HistoryPage(b: Browser, modifier: Modifier, onBack: () -> Unit) {
    val store = b.store
    val c = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var search by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { today = LocalDate.now() }
    // the store keeps the newest visit first, and grouping keeps that order
    val days by remember {
        derivedStateOf {
            val words = filter.split(' ').filter { it.isNotBlank() }
            store.history.filter { it.matches(words) }.groupBy { it.day }.toList()
        }
    }
    // wipeHistory covers more than the pages listed here, so it stays available while any of that is left
    val clearable = store.history.isNotEmpty() || store.closed.isNotEmpty() || store.downloads.any { it.source.isNotEmpty() }
    val list = rememberLazyListState()
    LaunchedEffect(filter) { list.scrollToItem(0) }

    fun endSearch() {
        focusManager.clearFocus()
        filter = ""
        search = false
    }
    // visits from here are recorded like any other, so they never go into a private tab or an app's custom tab
    fun open(link: Link) {
        focusManager.clearFocus()
        val tab = b.active?.takeIf { !it.private && !it.custom }
        if (tab != null) b.load(tab, link.url) else b.newTab(link.url, private = false)
        b.ui.overlay = Overlay.NONE
    }
    fun remove(link: Link) {
        // by address, the title can change while the page is still open in a tab
        store.history.removeAll { it.url == link.url }
        store.save()
        // the message shows at the bottom of the screen, under the keyboard while searching
        keyboard?.hide()
        b.message = "Removed ${link.label}"
    }

    // composed after the settings screen's own handler, so while searching Back clears the search first
    BackHandler(enabled = search, onBack = ::endSearch)
    Column(modifier.fillMaxWidth().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(Icons.AutoMirrored.Outlined.ArrowBack, if (search) "Close search" else "Back") { if (search) endSearch() else onBack() }
            if (search) {
                val focus = remember { FocusRequester() }
                PlainField(filter, { filter = it }, "Search titles and addresses", Modifier.weight(1f).padding(horizontal = 4.dp).focusRequester(focus),
                    onGo = { focusManager.clearFocus() })
                LaunchedEffect(focus) { focus.requestFocus() }
                if (filter.isNotEmpty()) BarButton(Icons.Outlined.Close, "Clear search") { filter = ""; focus.requestFocus() }
            } else {
                Text("History", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (store.history.isNotEmpty()) BarButton(Icons.Outlined.Search, "Search history") { search = true }
                if (clearable) BarButton(Icons.Outlined.DeleteSweep, "Clear all history") { clearing = true }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (store.history.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.History, null, Modifier.size(28.dp), tint = c.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Text("No history yet", style = MaterialTheme.typography.titleMedium)
                    Text("Pages you visit show up here. Pages in private tabs never do.", Modifier.padding(top = 4.dp),
                        color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            } else {
                if (b.active?.private == true) item(key = "private") {
                    Text("Private tabs aren’t recorded here. Pages you open from this list use a normal tab.",
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = c.onSurfaceVariant, fontSize = 13.sp)
                }
                if (days.isEmpty()) item(key = "none") {
                    Text("No matching pages", Modifier.padding(20.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = c.onSurfaceVariant)
                }
            }
            days.forEach { (day, links) ->
                item(key = day.toEpochDay(), contentType = "day") {
                    Text(dayLabel(b.activity, links.first().time, day, today),
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                }
                items(links, key = { it.url }, contentType = { "page" }) { link ->
                    PageRow(b.activity, link, open = { open(link) }, remove = { remove(link) })
                }
            }
        }
    }
    if (clearing) ClearHistoryDialog({ clearing = false }) {
        store.wipeHistory()
        // a tab closed moments ago could still come back from its toast, which would also cover this message
        b.undo = null
        b.message = "History cleared"
        clearing = false
    }
}

@Composable
private fun PageRow(context: Context, link: Link, open: () -> Unit, remove: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val time = if (link.time > 0) DateUtils.formatDateTime(context, link.time, DateUtils.FORMAT_SHOW_TIME) else null
    // http stays visible, it's the one worth noticing
    val address = link.url.removePrefix("https://").removePrefix("www.")
    // two targets side by side rather than nested, so a keyboard or switch reaches each on its own
    Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClickLabel = "open", role = Role.Button, onClick = open)
                // the site alone, a full address takes far too long to read out
                .clearAndSetSemantics { contentDescription = listOfNotNull(link.label, hostOf(link.url).ifBlank { null }, time).joinToString(", ") }
                .padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Monogram(link.label, hostOf(link.url), 36.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(link.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // time first, so a long address or large text never pushes it out
                Text(listOfNotNull(time, address).joinToString(" · "), color = c.onSurfaceVariant, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        var focused by remember { mutableStateOf(false) }
        Box(Modifier.onFocusChanged { focused = it.hasFocus }) {
            BarButton(Icons.Outlined.Close, "Remove ${link.label} from history", tint = c.onSurfaceVariant) {
                // keyboard focus would go with the row and start again from the top, so hand it to a neighbour first
                if (focused && !focusManager.moveFocus(FocusDirection.Down)) focusManager.moveFocus(FocusDirection.Up)
                remove()
            }
        }
    }
}

@Composable
private fun ClearHistoryDialog(close: () -> Unit, clear: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Clear all history?") },
        text = {
            // scrolls, because large text on a short screen doesn't fit
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This removes every page in your history and your recently closed tabs. You can’t undo it.")
                Text("It also forgets where your downloads came from. The files stay on your phone, but Franken can’t redownload them.")
                Text("Open tabs, saved links, cookies and site data aren’t affected.")
            }
        },
        confirmButton = { TextButton(onClick = clear) { Text("Clear history", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}
