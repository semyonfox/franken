package ie.semyon.franken

import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.IDN
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoView

// ---- website settings ------------------------------------------------------------

val PERMS = listOf(
    "location" to "Location",
    "camera" to "Camera",
    "microphone" to "Microphone",
    "autoplay" to "Autoplay with sound",
    "drm" to "Protected video (DRM)",
    "storage" to "Embedded cookies",
    "localnet" to "Local network",
    "notify" to "Notifications",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSheet(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val host = tab.host
    val s = b.store.settings
    // at its full height this fills the screen, so it stays short to keep the ad block switch in reach and scrolls inside
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.pane("Site settings for $host").heightIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(
                Modifier.padding(horizontal = 24.dp).semantics(mergeDescendants = true) { heading() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.clearAndSetSemantics {}) { Monogram(host, host, 40.dp) }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(host, style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            tab.private -> "Private tab"
                            tab.secure == true -> "Connection is secure" + (tab.certIssuer?.let { ", verified by $it" } ?: "")
                            tab.secure == false -> "Connection is not secure"
                            else -> ""
                        },
                        fontSize = 13.sp,
                        color = if (tab.secure == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            if (s.blockLevel != BlockLevel.OFF) {
                SwitchRow(
                    "Ad block on this site",
                    if (b.siteTrusted) "Off for $host" else "${tab.blocked} blocked on this page",
                    !b.siteTrusted,
                ) { b.setSiteBlocking(tab, it) }
            } else {
                InfoRow("Ad block is off", "Turn it on in Settings, Privacy")
            }
            InfoRow("Tracking protection", "Strict. Trackers, fingerprinting and cross-site cookies are blocked.")
            SwitchRow(
                "Dark pages on this site",
                if (tab.private) "For this tab only" else "Inverts colours on sites without their own dark mode",
                b.darkFor(tab),
            ) { b.toggleDark(tab) }
            SwitchRow(
                "Desktop site",
                if (tab.private) "For this tab only" else "Remembered for $host",
                tab.desktop,
            ) { b.toggleDesktop(tab) }
            val text = b.textScaleFor(tab)
            if (text != s.textScale) InfoRow("Text size $text%", "Your default is ${s.textScale}%. Change it from the menu's text size.")
            HorizontalDivider()
            Text("Permissions", Modifier.padding(start = 24.dp, top = 14.dp, bottom = 4.dp).asHeading(), fontWeight = FontWeight.SemiBold)
            // saving a choice would write the private site's host to disk
            if (tab.private) Text("Private tabs use these but can't change them", Modifier.padding(start = 24.dp, bottom = 4.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val perms = b.store.sitePerms[host].orEmpty()
            PERMS.forEach { (key, label) ->
                val v = perms[key] ?: if (key == "autoplay") BLOCK else ASK
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 14.sp)
                    SingleChoiceSegmentedButtonRow {
                        listOf(ASK to "Ask", ALLOW to "Allow", BLOCK to "Block").forEachIndexed { i, (value, name) ->
                            SegmentedButton(
                                selected = v == value,
                                onClick = { b.store.setSitePerm(host, key, value) },
                                // "ask" on its own doesn't say which permission it's for
                                modifier = Modifier.semantics { contentDescription = "$label, $name" },
                                enabled = !tab.private,
                                shape = SegmentedButtonDefaults.itemShape(i, 3),
                                icon = {},
                            ) { Text(name, fontSize = 11.sp) }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 10.dp))
            if (b.blocker.ready) {
                SheetRow("Show hidden items again") {
                    // the message shows behind the sheet
                    ui.overlay = Overlay.NONE
                    b.blocker.resetHidden(host) { n ->
                        b.message = if (n > 0) "Restored $n hidden items" else "Nothing was hidden on $host"
                        b.reload(tab)
                    }
                }
            }
            if (!tab.private && host in b.store.customisedSites()) {
                SheetRow("Reset settings for this site") {
                    b.forgetSite(host)
                    b.message = "$host is back to your defaults"
                    ui.overlay = Overlay.NONE
                    b.reload(tab)
                }
            }
            SheetRow("Clear cookies and site data", danger = true) { b.clearSiteData(host); ui.overlay = Overlay.NONE }
        }
    }
}

@Composable
fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        // the row is the toggle, the size modifier keeps the old 48dp layout
        Switch(checked, null, Modifier.minimumInteractiveComponentSize())
    }
}

@Composable
fun InfoRow(title: String, sub: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 24.dp, vertical = 12.dp)) {
        Text(title, fontSize = 15.sp)
        Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---- add page to ---------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToSheet(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    fun done(msg: String) { b.message = msg; ui.overlay = Overlay.NONE }
    var qr by remember { mutableStateOf(false) }
    if (qr) {
        QrDialog(tab.url) { ui.overlay = Overlay.NONE }
        return
    }
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.pane("Add page to").verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text("Add page to", Modifier.padding(start = 24.dp, bottom = 8.dp).asHeading(), style = MaterialTheme.typography.titleMedium)
            SheetRow("Saved") {
                if (b.store.saved.none { it.url == tab.url }) b.toggleSaved(tab)
                done("Saved")
            }
            // a private page would stay on the phone
            if (!tab.private && isHttp(tab.url)) {
                SheetRow(if (b.store.offline.size(tab.url) == null) "Saved, with an offline copy" else "Saved, with a fresh offline copy") {
                    ui.overlay = Overlay.NONE
                    b.saveOffline(tab)
                }
            }
            SheetRow("Shortcut tiles") {
                if (b.store.shortcuts.opening(tab.url) == null) {
                    b.store.shortcuts += Link(tab.url, tab.title.ifBlank { tab.host }.take(24))
                    b.store.save()
                    done("Added to shortcuts")
                } else {
                    done("Already in your shortcuts")
                }
            }
            // the home screen opens pages with the normal cookies, so one from a group would come up signed out, and a
            // private one would stay on the phone
            if (!tab.private && tab.group == null && isHttp(tab.url)) {
                tab.installableName()?.let { name ->
                    SheetRow("Install $name") { ui.overlay = Overlay.NONE; b.pinSite(tab, install = true) }
                }
                SheetRow("Home screen") { ui.overlay = Overlay.NONE; b.pinSite(tab, install = false) }
            }
            if (tab.url.startsWith("http")) SheetRow("Another phone, as a QR code") { qr = true }
        }
    }
}

// ---- back/forward history ----------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistorySheet(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.pane("Tab history").heightIn(max = 480.dp).padding(bottom = 16.dp)) {
            itemsIndexed(tab.history.reversed()) { ri, (title, url) ->
                val index = tab.history.lastIndex - ri
                val current = index == tab.historyIndex
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Go to this page") { b.goTo(tab, index); ui.overlay = Overlay.NONE }
                        .semantics { if (current) stateDescription = "Current page" }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (current) MaterialTheme.colorScheme.primary else Color.Transparent))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                        Text(hostOf(url), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ---- extension popup ----------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionPopup(b: Browser) {
    val session = b.extensions.popup ?: return
    ModalBottomSheet(onDismissRequest = b.extensions::closePopup, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // another extension's popup can take this one's place, and a view keeps the session it was made with
        key(session) {
            AndroidView(
                factory = {
                    GeckoView(it).apply {
                        setSession(session)
                        // a drag that starts on the page scrolls the page. only the bar above it moves the sheet
                        setOnTouchListener { view, event ->
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent.requestDisallowInterceptTouchEvent(true)
                            false
                        }
                    }
                },
                modifier = Modifier.pane("Extension").fillMaxWidth().height(460.dp),
                onRelease = { it.releaseSession() },
            )
        }
    }
}

// ---- shortcuts -------------------------------------------------------------------------

private val WEB_ADDRESS =
    Regex("""(?:(https?)://)?(\[[^\]]*\]|[^\s:/?#\\@\[\]]+)(?::(\d{1,5}))?([/?#][^\s\x00-\x1f\x7f]*)?""", RegexOption.IGNORE_CASE)
private val DOMAIN_OR_IP = Regex("""\.([a-z][^.]+|\d+)\.?$""", RegexOption.IGNORE_CASE)

// the address to save for what was typed, or null when it isn't a web address. never a search.
// a bare domain gets its slash, the way gecko writes it, so the same page always comes out the same
private fun shortcutUrl(typed: String): String? {
    val (scheme, host, port, rest) = WEB_ADDRESS.matchEntire(typed.trim())?.destructured ?: return null
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
    val ascii = if (host.startsWith("[")) host else runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED) }.getOrNull() ?: return null
    // URI has no host for a malformed name or ip, except that it lets a bare number through. underscores aren't strictly
    // allowed in names but home servers use them
    if (ascii.all(Char::isDigit) || runCatching { URI("https://${ascii.replace('_', 'x')}").host }.getOrNull() == null) return null
    // like in the address bar, a lone word is only a machine on the network when it has a scheme or a port
    val lone = !host.startsWith("[") && !host.equals("localhost", ignoreCase = true) && !DOMAIN_OR_IP.containsMatchIn(ascii)
    if (lone && scheme.isEmpty() && port.isEmpty()) return null
    return scheme.ifEmpty { "https" }.lowercase() + "://" + host.lowercase() +
        (if (port.isEmpty()) "" else ":$port") + "/" + rest.removePrefix("/")
}

private fun List<Link>.opening(url: String): Link? {
    val page = shortcutUrl(url) ?: url
    return find { (shortcutUrl(it.url) ?: it.url) == page }
}

private fun shortcutProblem(url: String?, others: List<Link>): String? {
    if (url == null) return "Enter a web address, like bbc.co.uk"
    return others.opening(url)?.let { "Already in your shortcuts as “${it.title.ifBlank { hostOf(it.url) }}”" }
}

// "Bbc" for bbc.co.uk. the whole host where the first part says little, like en.wikipedia.org, an ip or one of several ports
fun shortcutName(url: String): String {
    val host = hostOf(url).ifEmpty { return url.take(40) }
    val port = Uri.parse(url).port
    if (port != -1) return "$host:$port"
    val first = host.substringBefore('.')
    return if (first.length > 2 && !first.all(Char::isDigit)) first.replaceFirstChar { it.uppercase() } else host
}

@Composable
private fun ShortcutFields(
    address: String, onAddress: (String) -> Unit, name: String, onName: (String) -> Unit,
    problem: String?, addressFocus: FocusRequester, save: () -> Unit,
) {
    OutlinedTextField(
        address, onAddress,
        Modifier.fillMaxWidth().focusRequester(addressFocus).semantics { if (problem != null) error(problem) },
        label = { Text("Address") }, singleLine = true, isError = problem != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    // always here, because TalkBack reads a live region when its text changes and not when it first appears
    Text(
        problem ?: "Like bbc.co.uk. Uses https:// unless you type http://",
        Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 12.sp,
        color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        name, onName, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
    )
}

@Composable
fun AddShortcutDialog(b: Browser, dismiss: () -> Unit) {
    val list = b.store.shortcuts
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    // nothing is flagged until the first try, after that the error follows the typing
    var tried by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    fun save() {
        val url = shortcutUrl(address)
        if (url == null || shortcutProblem(url, list) != null) {
            tried = true
            addressFocus.requestFocus()
            return
        }
        list += Link(url, name.trim().ifEmpty { shortcutName(url) })
        b.store.save()
        dismiss()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.pane("Add shortcut"),
        title = { Text("Add shortcut", Modifier.asHeading()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val problem = if (tried) shortcutProblem(shortcutUrl(address), list) else null
                ShortcutFields(address, { address = it }, name, { name = it }, problem, addressFocus, ::save)
            }
        },
        confirmButton = { TextButton(enabled = address.isNotBlank(), onClick = ::save) { Text("Add") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
fun ShortcutEditDialog(b: Browser, index: Int, dismiss: () -> Unit) {
    val list = b.store.shortcuts
    // the list can change behind the dialog, so the shortcut is followed by its address, which is unique, not its place
    val saved = remember(index) { list.getOrNull(index)?.url }
    fun place() = list.indexOfFirst { it.url == saved }
    val at = place()
    if (saved == null || at < 0) {
        LaunchedEffect(Unit) {
            b.message = "That shortcut is no longer there"
            dismiss()
        }
        return
    }
    val l = list[at]
    var address by remember(saved) { mutableStateOf(saved) }
    var name by remember(saved) { mutableStateOf(l.title) }
    var tried by remember(saved) { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    // an address left alone stays as it is, so a page added from the menu can be renamed whatever its address
    fun typedUrl() = if (address.trim() == saved) saved else shortcutUrl(address)
    fun problem() = typedUrl().let { if (it == saved) null else shortcutProblem(it, list.filter { other -> other.url != saved }) }
    fun save() {
        val url = typedUrl()
        if (url == null || problem() != null) {
            tried = true
            addressFocus.requestFocus()
            return
        }
        val i = place()
        if (i >= 0) {
            // a name that was made from the old address follows the new one
            val title = name.trim().takeUnless { it.isEmpty() || it == shortcutName(saved) } ?: shortcutName(url)
            list[i] = list[i].copy(url = url, title = title)
            b.store.save()
        }
        dismiss()
    }
    fun move(to: (Int) -> Int) {
        val from = place()
        val target = to(from)
        if (from >= 0 && target in list.indices) {
            list.add(target, list.removeAt(from))
            b.store.save()
        }
        dismiss()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.pane("Edit shortcut ${l.title.ifBlank { hostOf(l.url) }}"),
        title = { Text(hostOf(l.url).ifEmpty { "Edit shortcut" }, Modifier.asHeading(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ShortcutFields(address, { address = it }, name, { name = it }, if (tried) problem() else null, addressFocus, ::save)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = at > 0, onClick = { move { 0 } }, modifier = Modifier.semantics { contentDescription = "Move first" }) { Text("First") }
                    TextButton(enabled = at > 0, onClick = { move { it - 1 } }, modifier = Modifier.semantics { contentDescription = "Move earlier" }) { Text("Earlier") }
                    TextButton(enabled = at < list.lastIndex, onClick = { move { it + 1 } }, modifier = Modifier.semantics { contentDescription = "Move later" }) { Text("Later") }
                }
                TextButton(
                    onClick = { list.removeAll { it.url == saved }; b.store.save(); dismiss() },
                    modifier = Modifier.semantics { contentDescription = "Remove shortcut" },
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = ::save) { Text("Save") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

// ---- prompts, permissions, installs, context menu ---------------------------------------

@Composable
fun Dialogs(b: Browser) {
    b.activity.pendingBackup?.let { backup ->
        AlertDialog(
            onDismissRequest = { b.activity.finishRestore(false) },
            title = { Text("Restore this backup?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("This replaces your settings, site display preferences and the lists below.")
                    Spacer(Modifier.height(12.dp))
                    Text("Saved links   ${b.store.saved.size} → ${backup.saved.size}")
                    Text("Shortcuts   ${b.store.shortcuts.size} → ${backup.shortcuts.size}")
                    Text("Search engines   ${b.store.searches.size} → ${backup.searches.size}")
                    Spacer(Modifier.height(12.dp))
                    Text("Groups merge by name. Open tabs, history and site permissions stay on this phone. Lock private tabs keeps its current setting.")
                    if (backup.settings.getBoolean("clearOnExit")) {
                        Spacer(Modifier.height(8.dp))
                        Text("This backup turns on Clear data on exit. Closing Franken will clear tabs, history and site data.", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { b.activity.finishRestore(true) }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { b.activity.finishRestore(false) }) { Text("Cancel") } },
        )
    }
    // keyed, so a question that replaces another gets its own window and fields and never inherits a half typed answer
    b.prompts.open?.let { key(it) { PromptDialog(b, it) } }
    b.permissionAsk?.let { key(it) { PermissionDialog(it) } }
    b.extensions.ask?.let { key(it) { InstallDialog(it) } }
    b.contextAsk?.let { key(it) { ContextMenuSheet(b, it) } }
}

@Composable
fun PermissionDialog(a: PermissionAsk) {
    var remember by remember(a) { mutableStateOf(!a.private) }
    AlertDialog(
        onDismissRequest = { a.onAnswer(false, false) },
        modifier = Modifier.pane("Permission request from ${a.host}"),
        title = { Text("Allow ${a.host} to ${a.label}?", Modifier.asHeading()) },
        text = {
            if (!a.private) Row(
                Modifier.fillMaxWidth().toggleable(remember, role = Role.Checkbox) { remember = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(remember, null, Modifier.minimumInteractiveComponentSize())
                Text("Remember for this site")
            }
        },
        confirmButton = { TextButton(onClick = { a.onAnswer(true, remember) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { a.onAnswer(false, remember) }) { Text("Block") } },
    )
}

@Composable
fun InstallDialog(a: InstallAsk) {
    val name = a.ext.metaData.name?.takeIf { it.isNotBlank() } ?: "this extension"
    val title = when (a.kind) {
        InstallAsk.Kind.INSTALL -> "Add $name?"
        InstallAsk.Kind.UPDATE -> "Update $name?"
        InstallAsk.Kind.OPTIONAL -> "Give $name more access?"
    }
    val access = (a.permissions.map(::describePermission) + describeOrigins(a.origins)).distinct()
    val data = a.data.filter { it != "none" }.map(::describeData).distinct()
    AlertDialog(
        onDismissRequest = { a.onAnswer(false) },
        modifier = Modifier.pane(title),
        title = { Text(title, Modifier.asHeading()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (a.kind == InstallAsk.Kind.INSTALL || access.isNotEmpty()) ConsentList(
                    when (a.kind) {
                        InstallAsk.Kind.INSTALL -> "It will be able to:"
                        InstallAsk.Kind.UPDATE -> "The new version will also be able to:"
                        InstallAsk.Kind.OPTIONAL -> "It will also be able to:"
                    },
                    access,
                )
                if (access.isEmpty() && a.kind == InstallAsk.Kind.INSTALL) Text("Nothing beyond its own pages")
                if (data.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    ConsentList(if (a.kind == InstallAsk.Kind.INSTALL) "Its developer says it collects:" else "Its developer says it will also collect:", data)
                }
                if (a.kind == InstallAsk.Kind.UPDATE) {
                    Spacer(Modifier.height(12.dp))
                    Text("If you don't update, the version you have stays.", fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { a.onAnswer(true) }) {
                Text(
                    when (a.kind) {
                        InstallAsk.Kind.INSTALL -> "Add"
                        InstallAsk.Kind.UPDATE -> "Update"
                        InstallAsk.Kind.OPTIONAL -> "Allow"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { a.onAnswer(false) }) {
                Text(
                    when (a.kind) {
                        InstallAsk.Kind.INSTALL -> "Cancel"
                        InstallAsk.Kind.UPDATE -> "Not now"
                        InstallAsk.Kind.OPTIONAL -> "Don't allow"
                    },
                )
            }
        },
    )
}

@Composable
private fun ConsentList(heading: String, lines: List<String>) {
    Text(heading, Modifier.asHeading(), fontWeight = FontWeight.SemiBold)
    // keep TalkBack from saying "bullet" before every line
    lines.forEach { Text("• $it", Modifier.semantics { contentDescription = it }, fontSize = 14.sp) }
}

// one line for every site makes the ones after it redundant
private fun describeOrigins(origins: List<String>): List<String> {
    val hosts = origins.map { if (it == "<all_urls>") "*" else it.substringAfter("://").substringBefore('/').ifEmpty { it } }
    if ("*" in hosts) return listOf("Read and change data on all websites")
    return hosts.map { host ->
        if (host.startsWith("*.")) "Read and change data on ${host.drop(2)} and its subdomains" else "Read and change data on $host"
    }
}

// mozilla's fixed list, WebExtension.DATA_COLLECTION_PERMISSIONS
private fun describeData(d: String) = when (d) {
    "authenticationInfo" -> "Passwords and sign-in details"
    "bookmarksInfo" -> "Your bookmarks"
    "browsingActivity" -> "The sites you visit"
    "financialAndPaymentInfo" -> "Payment and financial details"
    "healthInfo" -> "Health information"
    "locationInfo" -> "Your location"
    "personalCommunications" -> "Your messages"
    "personallyIdentifyingInfo" -> "Details that identify you, like your name or email"
    "searchTerms" -> "What you search for"
    "technicalAndInteraction" -> "Technical details and how you use it"
    "websiteActivity" -> "What you do on websites"
    "websiteContent" -> "What's on the pages you visit"
    else -> d
}

fun describePermission(p: String) = when (p) {
    "tabs" -> "See your open tabs"
    "history" -> "Read and change your history"
    "bookmarks" -> "Read and change bookmarks"
    "downloads" -> "Manage downloads"
    "cookies" -> "Read cookies"
    "clipboardRead" -> "Read your clipboard"
    "clipboardWrite" -> "Write to your clipboard"
    "nativeMessaging" -> "Talk to other apps"
    "webRequest", "webRequestBlocking" -> "Block and change network requests"
    "privacy" -> "Change privacy settings"
    "notifications" -> "Show notifications"
    "storage", "unlimitedStorage" -> "Store data"
    "geolocation" -> "See your location"
    "management" -> "Manage your other extensions"
    "proxy" -> "Control how you connect to the internet"
    "browsingData" -> "Clear your browsing data"
    "webNavigation" -> "See the pages you open"
    else -> p
}

@Composable
fun PromptDialog(b: Browser, pp: PendingPrompt) {
    // gecko's prompts throw when they're answered twice, and a second tap can land before this dialog is gone, so the
    // answer is only made if there isn't one yet. only the prompt this dialog belongs to is cleared, a newer one may
    // already be showing
    fun finish(answer: () -> PromptDelegate.PromptResponse) {
        if (!pp.prompt.isComplete) pp.done(answer())
        b.prompts.close(pp)
    }
    fun cancel() { b.prompts.dismiss(pp) }
    // tab.url already has a typed address while the old page is still up, so the site is only named once the tab's
    // history agrees with it. a frame inside the page can ask too, so this says where, not who
    val site = b.active?.takeIf { it.session === pp.session }?.let { t ->
        t.host.takeIf { it.isNotBlank() && it == hostOf(t.history.getOrNull(t.historyIndex)?.second.orEmpty()) }
    }
    val heading = pp.prompt.title?.takeIf { it.isNotBlank() } ?: site?.let { "On $it" }
    when (val p = pp.prompt) {
        is PromptDelegate.AlertPrompt -> AlertDialog(
            onDismissRequest = ::cancel,
            modifier = Modifier.pane("Message from the page"),
            title = heading?.let { { Text(it, Modifier.asHeading()) } },
            text = { Text(p.message.orEmpty()) },
            confirmButton = { TextButton(onClick = ::cancel) { Text("OK") } },
        )
        is PromptDelegate.ButtonPrompt -> AlertDialog(
            onDismissRequest = { finish { p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE) } },
            modifier = Modifier.pane("The page asks you to confirm"),
            title = heading?.let { { Text(it, Modifier.asHeading()) } },
            text = { Text(p.message.orEmpty()) },
            confirmButton = { TextButton(onClick = { finish { p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE) } }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { finish { p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE) } }) { Text("Cancel") } },
        )
        is PromptDelegate.TextPrompt -> {
            var text by remember(p) { mutableStateOf(p.defaultValue.orEmpty()) }
            val label = p.message?.takeIf { it.isNotBlank() } ?: "Your answer"
            AlertDialog(
                onDismissRequest = ::cancel,
                modifier = Modifier.pane("The page asks for text"),
                title = heading?.let { { Text(it, Modifier.asHeading()) } },
                text = {
                    Column {
                        Text(p.message.orEmpty())
                        // the message above is the visible label, this ties it to the field for TalkBack
                        OutlinedTextField(text, { text = it }, Modifier.semantics { contentDescription = label }, singleLine = true)
                    }
                },
                confirmButton = { TextButton(onClick = { finish { p.confirm(text) } }) { Text("OK") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.AuthPrompt -> {
            var user by remember(p) { mutableStateOf(p.authOptions.username.orEmpty()) }
            var pass by remember(p) { mutableStateOf(p.authOptions.password.orEmpty()) }
            val onlyPassword = p.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
            // the address asking, which can be a picture on another site rather than the page. for a proxy it's only
            // where the request was going
            val proxy = p.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.PROXY != 0
            val server = p.authOptions.uri?.let(::hostOf)?.takeIf { it.isNotBlank() && !proxy }
            val title = if (server != null) "Sign in to $server" else "Sign in"
            AlertDialog(
                onDismissRequest = ::cancel,
                modifier = Modifier.pane(title),
                title = { Text(title, Modifier.asHeading()) },
                text = {
                    Column {
                        Text(p.message.orEmpty(), fontSize = 13.sp)
                        if (!onlyPassword) OutlinedTextField(user, { user = it }, Modifier.semantics { contentType = ContentType.Username },
                            label = { Text("Username") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false))
                        OutlinedTextField(pass, { pass = it }, Modifier.semantics { password(); contentType = ContentType.Password },
                            label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
                    }
                },
                confirmButton = { TextButton(onClick = { finish { if (onlyPassword) p.confirm(pass) else p.confirm(user, pass) } }) { Text("Sign in") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.ChoicePrompt -> ChoiceDialog(p, ::finish, ::cancel)
        is PromptDelegate.ColorPrompt -> {
            val presets = listOf(
                "#000000" to "Black", "#ffffff" to "White", "#e53935" to "Red", "#fb8c00" to "Orange", "#fdd835" to "Yellow",
                "#43a047" to "Green", "#1e88e5" to "Blue", "#8e24aa" to "Purple", "#6d4c41" to "Brown", "#757575" to "Grey",
            )
            var hex by remember(p) { mutableStateOf(p.defaultValue ?: "#000000") }
            AlertDialog(
                onDismissRequest = ::cancel,
                modifier = Modifier.pane("The page asks for a colour"),
                title = { Text("Pick a colour", Modifier.asHeading()) },
                text = {
                    Column {
                        Column(Modifier.selectableGroup()) {
                            Row { presets.take(5).forEach { (c, n) -> ColorDot(c, n, hex) { hex = it } } }
                            Row { presets.drop(5).forEach { (c, n) -> ColorDot(c, n, hex) { hex = it } } }
                        }
                        OutlinedTextField(hex, { hex = it }, singleLine = true, label = { Text("Hex colour") })
                    }
                },
                confirmButton = { TextButton(onClick = { finish { p.confirm(hex) } }) { Text("OK") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.DateTimePrompt -> DateTimePicker(b, p, ::finish, ::cancel)
        is PromptDelegate.BeforeUnloadPrompt -> AlertDialog(
            onDismissRequest = { finish { p.confirm(AllowOrDeny.DENY) } },
            modifier = Modifier.pane("Leave this page?"),
            title = { Text("Leave this page?", Modifier.asHeading()) },
            text = { Text("Changes you made may not be saved.") },
            confirmButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.ALLOW) } }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.DENY) } }) { Text("Stay") } },
        )
        is PromptDelegate.FolderUploadPrompt -> {
            val folder = p.directoryName?.takeIf { it.isNotBlank() } ?: "the selected folder"
            AlertDialog(
                onDismissRequest = { finish { p.confirm(AllowOrDeny.DENY) } },
                modifier = Modifier.pane("Upload this folder?"),
                title = { Text("Upload this folder?", Modifier.asHeading()) },
                text = { Text("${site ?: "This site"} will be able to read every file in $folder, including files in subfolders.") },
                confirmButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.ALLOW) } }) { Text("Upload") } },
                dismissButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.DENY) } }) { Text("Cancel") } },
            )
        }
        is PromptDelegate.RepostConfirmPrompt -> AlertDialog(
            onDismissRequest = { finish { p.confirm(AllowOrDeny.DENY) } },
            modifier = Modifier.pane("Send the form again?"),
            title = { Text("Send the form again?", Modifier.asHeading()) },
            text = { Text("This page needs to resend data you entered.") },
            confirmButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.ALLOW) } }) { Text("Resend") } },
            dismissButton = { TextButton(onClick = { finish { p.confirm(AllowOrDeny.DENY) } }) { Text("Cancel") } },
        )
        else -> cancel()
    }
}

@Composable
private fun ColorDot(hex: String, name: String, current: String, onClick: (String) -> Unit) {
    val color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
    val selected = hex.equals(current, true)
    // the dot stays 34dp, the tap area around it is 48dp
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .selectable(selected, role = Role.RadioButton) { onClick(hex) }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(color)
                .border(if (selected) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
    }
}

@Composable
private fun ChoiceDialog(p: PromptDelegate.ChoicePrompt, finish: (() -> PromptDelegate.PromptResponse) -> Unit, cancel: () -> Unit) {
    val flat = remember(p) {
        fun walk(list: Array<PromptDelegate.ChoicePrompt.Choice>?, depth: Int): List<Pair<PromptDelegate.ChoicePrompt.Choice, Int>> =
            list.orEmpty().flatMap { c -> if (c.items != null) listOf(c to depth) + walk(c.items, depth + 1) else listOf(c to depth) }
        walk(p.choices, 0)
    }
    val multiple = p.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
    val chosen = remember(p) { mutableStateOf(flat.filter { it.first.selected }.map { it.first.id }.toSet()) }
    AlertDialog(
        onDismissRequest = cancel,
        modifier = Modifier.pane(p.title?.takeIf { it.isNotBlank() } ?: "The page asks you to choose"),
        title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it, Modifier.asHeading()) } },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp).then(if (multiple) Modifier else Modifier.selectableGroup())) {
                itemsIndexed(flat) { _, (c, depth) ->
                    if (c.separator) {
                        HorizontalDivider()
                    } else if (c.items != null) {
                        Text(c.label, Modifier.padding(start = (depth * 12).dp, top = 10.dp).asHeading(), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    } else {
                        val sel = c.id in chosen.value
                        val pick = if (multiple) {
                            Modifier.toggleable(sel, enabled = !c.disabled, role = Role.Checkbox) {
                                chosen.value = if (it) chosen.value + c.id else chosen.value - c.id
                            }
                        } else {
                            Modifier.selectable(sel, enabled = !c.disabled, role = Role.RadioButton) { finish { p.confirm(c) } }
                        }
                        Text(
                            c.label,
                            // 14dp vertical padding brings the row to 48dp
                            Modifier.fillMaxWidth().then(pick)
                                .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .padding(start = (12 + depth * 12).dp, top = 14.dp, bottom = 14.dp, end = 12.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (c.disabled) 0.4f else 1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (multiple) TextButton(onClick = { finish { p.confirm(chosen.value.toTypedArray()) } }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
private fun DateTimePicker(b: Browser, p: PromptDelegate.DateTimePrompt, finish: (() -> PromptDelegate.PromptResponse) -> Unit, cancel: () -> Unit) {
    // the platform pickers are fine here, and they handle locales properly. they're closed when the prompt goes
    DisposableEffect(p) {
        val ctx = b.activity
        val cal = Calendar.getInstance()
        var open: Dialog? = null
        val is24 = DateFormat.is24HourFormat(ctx)
        fun time(h: Int, m: Int, done: (String) -> Unit) {
            open = TimePickerDialog(ctx, { _, hh, mm -> done("%02d:%02d".format(hh, mm)) }, h, m, is24).apply {
                setOnCancelListener { cancel() }
                show()
            }
        }
        val t = p.defaultValue?.substringAfter('T', p.defaultValue.orEmpty())?.split(":")?.mapNotNull { it.toIntOrNull() }
        val h = t?.getOrNull(0) ?: cal.get(Calendar.HOUR_OF_DAY)
        val m = t?.getOrNull(1) ?: cal.get(Calendar.MINUTE)
        when (p.type) {
            PromptDelegate.DateTimePrompt.Type.TIME -> time(h, m) { finish { p.confirm(it) } }
            else -> {
                val d = p.defaultValue?.take(10)?.split("-")?.mapNotNull { it.toIntOrNull() }
                val y = d?.getOrNull(0) ?: cal.get(Calendar.YEAR)
                val mo = (d?.getOrNull(1) ?: (cal.get(Calendar.MONTH) + 1)) - 1
                val day = d?.getOrNull(2) ?: cal.get(Calendar.DAY_OF_MONTH)
                open = DatePickerDialog(ctx, { _, yy, mm, dd ->
                    val date = "%04d-%02d-%02d".format(yy, mm + 1, dd)
                    when (p.type) {
                        PromptDelegate.DateTimePrompt.Type.MONTH -> finish { p.confirm(date.take(7)) }
                        PromptDelegate.DateTimePrompt.Type.WEEK -> {
                            val c = Calendar.getInstance().apply {
                                minimalDaysInFirstWeek = 4; firstDayOfWeek = Calendar.MONDAY; set(yy, mm, dd)
                            }
                            finish { p.confirm("%04d-W%02d".format(c.getWeekYear(), c.get(Calendar.WEEK_OF_YEAR))) }
                        }
                        PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> time(h, m) { finish { p.confirm(date + "T" + it) } }
                        else -> finish { p.confirm(date) }
                    }
                }, y, mo, day).apply {
                    fun ms(v: String?) = v?.take(10)?.let { runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(it)?.time }.getOrNull() }
                    ms(p.minValue)?.let { datePicker.minDate = it }
                    ms(p.maxValue)?.let { datePicker.maxDate = it }
                    setOnCancelListener { cancel() }
                    show()
                }
            }
        }
        onDispose { open?.dismiss() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextMenuSheet(b: Browser, a: ContextAsk) {
    val e = a.element
    val link = e.linkUri
    val src = e.srcUri
    // a sheet that's sliding away mustn't take a newer one with it
    fun close() { if (b.contextAsk === a) b.contextAsk = null }
    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.pane(if (link != null) "Link options" else "Image options").verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                // an embedded image's address is the whole image, megabytes long
                link ?: if (src?.startsWith("data:", ignoreCase = true) == true) "Image on this page" else src.orEmpty(),
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp).asHeading(),
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (link != null) {
                SheetRow("Open in new tab") { b.openFrom(a.tab, link, foreground = false); b.message = "Opened in background"; close() }
                if (!a.tab.private) SheetRow("Open in private tab") { b.newTab(link, private = true); close() }
                if (isHttp(link)) SheetRow("Download link") { b.downloadUrl(link, a.tab); close() }
                SheetRow("Save for later") {
                    if (b.store.saved.none { it.url == link }) { b.store.saved.add(0, Link(link, e.linkText ?: e.title ?: hostOf(link))); b.store.save() }
                    b.message = "Saved"; close()
                }
                CleanLinkRows(b, link, ::close)
            }
            if (src != null && e.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE) {
                if (link != null) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Image", Modifier.padding(horizontal = 24.dp, vertical = 4.dp).asHeading(), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SheetRow("Open image in new tab") { b.openFrom(a.tab, src); close() }
                SheetRow("Download image") { b.downloadUrl(src, a.tab); close() }
                SheetRow("Copy image") { b.shareImage(a.tab, src, copy = true); close() }
                SheetRow("Share image") { b.shareImage(a.tab, src, copy = false); close() }
                SheetRow("Image tools") { b.downloadUrl(src, a.tab, edit = true); close() }
                // android's clipboard only takes about a megabyte, an embedded image would crash it
                if (src.length < 100_000) SheetRow("Copy image address") { copy(b.activity, src); b.message = "Copied"; close() }
            }
        }
    }
}

// TalkBack announces a pane title when the sheet or dialog opens
private fun Modifier.pane(title: String) = semantics { paneTitle = title }

private fun Modifier.asHeading() = semantics { heading() }

fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", text))
}
