package ie.semyon.franken

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.mozilla.geckoview.AllowOrDeny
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
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }) {
        Column(Modifier.pane("Site settings for $host").verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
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
            SwitchRow("Dark pages on this site", "Inverts colours on sites without their own dark mode", host in b.store.darkSites) { b.toggleDark(tab) }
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
                                onClick = { b.setSitePerm(host, key, value) },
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
    val ctx = b.activity
    fun done(msg: String) { b.message = msg; ui.overlay = Overlay.NONE }
    var qr by remember { mutableStateOf(false) }
    if (qr) {
        QrDialog(tab.url) { ui.overlay = Overlay.NONE }
        return
    }
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }) {
        Column(Modifier.pane("Add page to").padding(bottom = 24.dp)) {
            Text("Add page to", Modifier.padding(start = 24.dp, bottom = 8.dp).asHeading(), style = MaterialTheme.typography.titleMedium)
            SheetRow("Saved") {
                if (b.store.saved.none { it.url == tab.url }) b.toggleSaved(tab)
                done("Saved")
            }
            SheetRow("Shortcut tiles") {
                if (b.store.shortcuts.none { it.url == tab.url }) {
                    b.store.shortcuts += Link(tab.url, tab.title.ifBlank { tab.host }.take(24))
                    b.store.save()
                }
                done("Added to shortcuts")
            }
            SheetRow("Home screen") {
                if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) {
                    val info = ShortcutInfoCompat.Builder(ctx, "site-" + tab.url.hashCode())
                        .setShortLabel(tab.title.ifBlank { tab.host }.take(24))
                        .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
                        .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(tab.url), ctx, MainActivity::class.java))
                        .build()
                    ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
                    ui.overlay = Overlay.NONE
                } else {
                    done("Your launcher doesn't support shortcuts")
                }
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
    ModalBottomSheet(onDismissRequest = { ui.overlay = Overlay.NONE }) {
        LazyColumn(Modifier.pane("Tab history").heightIn(max = 480.dp).padding(bottom = 16.dp)) {
            itemsIndexed(tab.history.reversed()) { ri, (title, url) ->
                val index = tab.history.lastIndex - ri
                val current = index == tab.historyIndex
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Go to this page") { tab.session?.gotoHistoryIndex(index); ui.overlay = Overlay.NONE }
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
    val session = b.popupSession ?: return
    ModalBottomSheet(onDismissRequest = { session.close(); b.popupSession = null }) {
        AndroidView(
            factory = { GeckoView(it).apply { setSession(session) } },
            modifier = Modifier.pane("Extension").fillMaxWidth().height(460.dp),
            onRelease = { it.releaseSession() },
        )
    }
}

// ---- shortcuts -------------------------------------------------------------------------

@Composable
fun AddShortcutDialog(b: Browser, dismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.pane("Add shortcut"),
        title = { Text("Add shortcut", Modifier.asHeading()) },
        text = {
            Column {
                OutlinedTextField(url, { url = it }, label = { Text("Site, like bbc.co.uk") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = url.isNotBlank(), onClick = {
                // a typed domain always becomes that domain, never a search
                val t = url.trim()
                val full = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) t else "https://$t"
                if (b.store.shortcuts.none { it.url == full }) {
                    b.store.shortcuts += Link(full, name.trim().ifBlank { hostOf(full).substringBefore('.').replaceFirstChar { it.uppercase() } })
                    b.store.save()
                }
                dismiss()
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
fun ShortcutEditDialog(b: Browser, index: Int, dismiss: () -> Unit) {
    val list = b.store.shortcuts
    val l = list.getOrNull(index) ?: return dismiss()
    var name by remember { mutableStateOf(l.title) }
    fun move(to: Int) {
        if (to !in list.indices) return
        list.removeAt(index)
        list.add(to, l)
        b.store.save()
        dismiss()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.pane("Edit shortcut ${l.title.ifBlank { hostOf(l.url) }}"),
        title = { Text(hostOf(l.url), Modifier.asHeading()) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = index > 0, onClick = { move(0) }, modifier = Modifier.semantics { contentDescription = "Move first" }) { Text("First") }
                    TextButton(enabled = index > 0, onClick = { move(index - 1) }, modifier = Modifier.semantics { contentDescription = "Move earlier" }) { Text("Earlier") }
                    TextButton(enabled = index < list.lastIndex, onClick = { move(index + 1) }, modifier = Modifier.semantics { contentDescription = "Move later" }) { Text("Later") }
                }
                TextButton(onClick = { list.removeAt(index); b.store.save(); dismiss() }, modifier = Modifier.semantics { contentDescription = "Remove shortcut" }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { list[index] = l.copy(title = name.trim()); b.store.save(); dismiss() }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

// ---- prompts, permissions, installs, context menu ---------------------------------------

@Composable
fun Dialogs(b: Browser) {
    b.prompt?.let { PromptDialog(b, it) }
    b.permissionAsk?.let { PermissionDialog(it) }
    b.installAsk?.let { InstallDialog(it) }
    b.contextAsk?.let { ContextMenuSheet(b, it) }
}

@Composable
fun PermissionDialog(a: PermissionAsk) {
    var remember by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { a.onAnswer(false, false) },
        modifier = Modifier.pane("Permission request from ${a.host}"),
        title = { Text("Allow ${a.host} to ${a.label}?", Modifier.asHeading()) },
        text = {
            Row(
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
    val name = a.ext.metaData.name ?: "extension"
    AlertDialog(
        onDismissRequest = { a.onAnswer(false) },
        modifier = Modifier.pane("Add $name?"),
        title = { Text("Add $name?", Modifier.asHeading()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("It will be able to:", Modifier.asHeading(), fontWeight = FontWeight.SemiBold)
                val lines = a.permissions.map(::describePermission) +
                    (if (a.origins.any { it == "<all_urls>" || it.startsWith("*://*/") }) listOf("Read and change data on all websites")
                    else a.origins.map { "Read and change data on ${it.removePrefix("*://").removeSuffix("/*")}" })
                if (lines.isEmpty()) Text("Nothing beyond its own pages")
                // keep TalkBack from saying "bullet" before every line
                lines.distinct().forEach { Text("• $it", Modifier.semantics { contentDescription = it }, fontSize = 14.sp) }
            }
        },
        confirmButton = { TextButton(onClick = { a.onAnswer(true) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { a.onAnswer(false) }) { Text("Cancel") } },
    )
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
    else -> p
}

@Composable
fun PromptDialog(b: Browser, pp: PendingPrompt) {
    // only clear the prompt this dialog belongs to, a newer one may already be showing
    fun finish(r: PromptDelegate.PromptResponse) { if (b.prompt === pp) b.prompt = null; pp.done(r) }
    fun cancel() { if (b.prompt === pp) b.prompt = null; pp.dismiss() }
    // PendingPrompt doesn't carry the session, so only the auth prompt can name its site
    when (val p = pp.prompt) {
        is PromptDelegate.AlertPrompt -> AlertDialog(
            onDismissRequest = { finish(p.dismiss()) },
            modifier = Modifier.pane("Message from the page"),
            title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it, Modifier.asHeading()) } },
            text = { Text(p.message.orEmpty()) },
            confirmButton = { TextButton(onClick = { finish(p.dismiss()) }) { Text("OK") } },
        )
        is PromptDelegate.ButtonPrompt -> AlertDialog(
            onDismissRequest = { finish(p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) },
            modifier = Modifier.pane("The page asks you to confirm"),
            title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it, Modifier.asHeading()) } },
            text = { Text(p.message.orEmpty()) },
            confirmButton = { TextButton(onClick = { finish(p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { finish(p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }) { Text("Cancel") } },
        )
        is PromptDelegate.TextPrompt -> {
            var text by remember(p) { mutableStateOf(p.defaultValue.orEmpty()) }
            val label = p.message?.takeIf { it.isNotBlank() } ?: "Your answer"
            AlertDialog(
                onDismissRequest = ::cancel,
                modifier = Modifier.pane("The page asks for text"),
                title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it, Modifier.asHeading()) } },
                text = {
                    Column {
                        Text(p.message.orEmpty())
                        // the message above is the visible label, this ties it to the field for TalkBack
                        OutlinedTextField(text, { text = it }, Modifier.semantics { contentDescription = label }, singleLine = true)
                    }
                },
                confirmButton = { TextButton(onClick = { finish(p.confirm(text)) }) { Text("OK") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.AuthPrompt -> {
            var user by remember(p) { mutableStateOf(p.authOptions.username.orEmpty()) }
            var pass by remember(p) { mutableStateOf(p.authOptions.password.orEmpty()) }
            val onlyPassword = p.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
            val site = p.authOptions.uri?.let(::hostOf)?.takeIf { it.isNotBlank() }
            AlertDialog(
                onDismissRequest = ::cancel,
                modifier = Modifier.pane(if (site != null) "Sign in to $site" else "Sign in"),
                title = { Text("Sign in", Modifier.asHeading()) },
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
                confirmButton = { TextButton(onClick = { finish(if (onlyPassword) p.confirm(pass) else p.confirm(user, pass)) }) { Text("Sign in") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.ChoicePrompt -> ChoiceDialog(p, ::finish, ::cancel)
        is PromptDelegate.ColorPrompt -> {
            val presets = listOf(
                "#000000" to "Black", "#ffffff" to "White", "#e53935" to "Red", "#fb8c00" to "Orange", "#fdd835" to "Yellow",
                "#43a047" to "Green", "#1e88e5" to "Blue", "#8e24aa" to "Purple", "#6d4c41" to "Brown", "#757575" to "Grey",
            )
            var hex by remember { mutableStateOf(p.defaultValue ?: "#000000") }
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
                confirmButton = { TextButton(onClick = { finish(p.confirm(hex)) }) { Text("OK") } },
                dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
            )
        }
        is PromptDelegate.DateTimePrompt -> DateTimePicker(b, p, ::finish, ::cancel)
        is PromptDelegate.BeforeUnloadPrompt -> AlertDialog(
            onDismissRequest = { finish(p.confirm(AllowOrDeny.DENY)) },
            modifier = Modifier.pane("Leave this page?"),
            title = { Text("Leave this page?", Modifier.asHeading()) },
            text = { Text("Changes you made may not be saved.") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.ALLOW)) }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.DENY)) }) { Text("Stay") } },
        )
        is PromptDelegate.RepostConfirmPrompt -> AlertDialog(
            onDismissRequest = { finish(p.confirm(AllowOrDeny.DENY)) },
            modifier = Modifier.pane("Send the form again?"),
            title = { Text("Send the form again?", Modifier.asHeading()) },
            text = { Text("This page needs to resend data you entered.") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.ALLOW)) }) { Text("Resend") } },
            dismissButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.DENY)) }) { Text("Cancel") } },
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
private fun ChoiceDialog(p: PromptDelegate.ChoicePrompt, finish: (PromptDelegate.PromptResponse) -> Unit, cancel: () -> Unit) {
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
                            Modifier.selectable(sel, enabled = !c.disabled, role = Role.RadioButton) { finish(p.confirm(c)) }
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
            if (multiple) TextButton(onClick = { finish(p.confirm(chosen.value.toTypedArray())) }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
private fun DateTimePicker(b: Browser, p: PromptDelegate.DateTimePrompt, finish: (PromptDelegate.PromptResponse) -> Unit, cancel: () -> Unit) {
    // the platform pickers are fine here, and they handle locales properly. they're closed when the prompt goes
    androidx.compose.runtime.DisposableEffect(p) {
        val ctx = b.activity
        val cal = java.util.Calendar.getInstance()
        var open: android.app.Dialog? = null
        val is24 = android.text.format.DateFormat.is24HourFormat(ctx)
        fun time(h: Int, m: Int, done: (String) -> Unit) {
            open = android.app.TimePickerDialog(ctx, { _, hh, mm -> done("%02d:%02d".format(hh, mm)) }, h, m, is24).apply {
                setOnCancelListener { cancel() }
                show()
            }
        }
        val t = p.defaultValue?.substringAfter('T', p.defaultValue.orEmpty())?.split(":")?.mapNotNull { it.toIntOrNull() }
        val h = t?.getOrNull(0) ?: cal.get(java.util.Calendar.HOUR_OF_DAY)
        val m = t?.getOrNull(1) ?: cal.get(java.util.Calendar.MINUTE)
        when (p.type) {
            PromptDelegate.DateTimePrompt.Type.TIME -> time(h, m) { finish(p.confirm(it)) }
            else -> {
                val d = p.defaultValue?.take(10)?.split("-")?.mapNotNull { it.toIntOrNull() }
                val y = d?.getOrNull(0) ?: cal.get(java.util.Calendar.YEAR)
                val mo = (d?.getOrNull(1) ?: (cal.get(java.util.Calendar.MONTH) + 1)) - 1
                val day = d?.getOrNull(2) ?: cal.get(java.util.Calendar.DAY_OF_MONTH)
                open = android.app.DatePickerDialog(ctx, { _, yy, mm, dd ->
                    val date = "%04d-%02d-%02d".format(yy, mm + 1, dd)
                    when (p.type) {
                        PromptDelegate.DateTimePrompt.Type.MONTH -> finish(p.confirm(date.take(7)))
                        PromptDelegate.DateTimePrompt.Type.WEEK -> {
                            val c = java.util.Calendar.getInstance().apply {
                                minimalDaysInFirstWeek = 4; firstDayOfWeek = java.util.Calendar.MONDAY; set(yy, mm, dd)
                            }
                            finish(p.confirm("%04d-W%02d".format(c.getWeekYear(), c.get(java.util.Calendar.WEEK_OF_YEAR))))
                        }
                        PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> time(h, m) { finish(p.confirm(date + "T" + it)) }
                        else -> finish(p.confirm(date))
                    }
                }, y, mo, day).apply {
                    fun ms(v: String?) = v?.take(10)?.let { runCatching { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).parse(it)?.time }.getOrNull() }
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
    fun close() { b.contextAsk = null }
    ModalBottomSheet(onDismissRequest = ::close) {
        Column(Modifier.pane(if (link != null) "Link options" else "Image options").padding(bottom = 24.dp)) {
            Text(
                link ?: src ?: "",
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp).asHeading(),
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (link != null) {
                SheetRow("Open in new tab") { b.newTab(link, private = a.tab.private, select = false); b.message = "Opened in background"; close() }
                if (!a.tab.private) SheetRow("Open in private tab") { b.newTab(link, private = true); close() }
                SheetRow("Save for later") {
                    if (b.store.saved.none { it.url == link }) { b.store.saved.add(0, Link(link, e.linkText ?: e.title ?: hostOf(link))); b.store.save() }
                    b.message = "Saved"; close()
                }
                CleanLinkRows(b, link, ::close)
            }
            if (src != null && e.type == org.mozilla.geckoview.GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE) {
                SheetRow("Open image in new tab") { b.newTab(src, private = a.tab.private); close() }
                SheetRow("Download image") { b.downloadUrl(src, a.tab.private); close() }
                SheetRow("Copy image address") { copy(b.activity, src); b.message = "Copied"; close() }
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
