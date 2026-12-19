package ie.semyon.franken

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// every setting row, so search can find it and jump to its page
private data class Entry(val title: String, val page: String)

private val INDEX = listOf(
    Entry("Theme", "look"), Entry("Skin: solid or glass", "look"), Entry("Bar position, top or bottom", "look"),
    Entry("Toolbar editor", "toolbar"), Entry("Layout presets", "toolbar"), Entry("Menu items", "menu"),
    Entry("Gestures", "gestures"), Entry("Swipe the bar to switch tabs", "gestures"), Entry("Most visited row", "look"),
    Entry("Ad block level", "privacy"), Entry("Tracking protection", "privacy"), Entry("Clean links", "privacy"), Entry("HTTPS-only mode", "privacy"),
    Entry("DNS over HTTPS", "privacy"), Entry("Clear data on exit", "privacy"), Entry("Lock private tabs", "privacy"),
    Entry("Burn everything", "privacy"), Entry("Search engine", "privacy"), Entry("Search widget", "privacy"), Entry("Search keywords", "privacy"), Entry("Passwords and autofill", "privacy"),
    Entry("Text size", "access"), Entry("Site settings", "sites"), Entry("Desktop site", "sites"),
    Entry("Close tabs automatically", "look"), Entry("Read aloud speed", "access"), Entry("Force zoom", "access"), Entry("Swap tab swipe gestures", "access"),
    Entry("Export settings", "advanced"), Entry("Import settings", "advanced"), Entry("Downloads", "downloads"),
    Entry("Extensions", "extensions"), Entry("About", "advanced"),
)

private val TITLES = mapOf(
    "look" to "Look", "toolbar" to "Toolbar", "menu" to "Menu", "gestures" to "Gestures", "privacy" to "Privacy",
    "access" to "Accessibility", "advanced" to "Advanced", "downloads" to "Downloads", "extensions" to "Extensions",
    "engines" to "Search engines", "sites" to "Site settings",
)

@Composable
fun SettingsScreen(b: Browser, ui: Ui) {
    val page = ui.settingsPage
    BackHandler { if (page != null) ui.settingsPage = null else ui.overlay = Overlay.NONE }
    val title = TITLES[page] ?: "Settings"
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()
            .semantics { paneTitle = if (page == null) title else "$title settings" },
    ) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { if (page != null) ui.settingsPage = null else ui.overlay = Overlay.NONE }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            BarButton(Icons.Outlined.Close, "Close") { ui.overlay = Overlay.NONE }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (page) {
                null -> SettingsHome(b, ui)
                "look" -> LookPage(b)
                "toolbar" -> ToolbarPage(b)
                "menu" -> MenuPage(b)
                "gestures" -> GesturesPage(b)
                "privacy" -> PrivacyPage(b, ui)
                "access" -> AccessPage(b)
                "advanced" -> AdvancedPage(b)
                "downloads" -> DownloadsPage(b)
                "extensions" -> ExtensionsPage(b, ui)
                "engines" -> CustomEnginesPage(b)
                "sites" -> SitesPage(b)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsHome(b: Browser, ui: Ui) {
    var q by remember { mutableStateOf("") }
    PlainField(q, { q = it }, "Search settings", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
    if (q.isNotBlank()) {
        INDEX.filter { it.title.contains(q.trim(), ignoreCase = true) }.forEach { e ->
            NavRow(e.title, TITLES[e.page]) { ui.settingsPage = e.page }
        }
        return
    }
    Header("Look")
    NavRow("Look", "Theme, skin, bar position, tabs") { ui.settingsPage = "look" }
    NavRow("Toolbar", "Slots, presets") { ui.settingsPage = "toolbar" }
    NavRow("Menu", "Choose what the menu shows") { ui.settingsPage = "menu" }
    NavRow("Gestures", "Swipes and long-presses") { ui.settingsPage = "gestures" }
    Header("Privacy")
    NavRow("Privacy", "Ad block, tracking, DNS, private tabs") { ui.settingsPage = "privacy" }
    val sites = b.store.customisedSites().size
    NavRow("Site settings", if (sites == 0) "Nothing set for any site yet" else if (sites == 1) "1 site with its own settings" else "$sites sites with their own settings") { ui.settingsPage = "sites" }
    Header("Accessibility")
    NavRow("Accessibility", "Text size, zoom, swipe direction") { ui.settingsPage = "access" }
    Header("Advanced")
    NavRow("Downloads", "${b.store.downloads.size} files") { ui.settingsPage = "downloads" }
    NavRow("Extensions", "${b.extensions.size} installed") { ui.settingsPage = "extensions" }
    NavRow("Advanced", "Export, import, about") { ui.settingsPage = "advanced" }
}

@Composable
private fun Header(text: String) {
    Text(
        text, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun NavRow(title: String, sub: String?, action: String? = null, state: String? = null, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
            .then(if (state != null) Modifier.semantics { stateDescription = state } else Modifier)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, fontSize = 16.sp)
        if (sub != null) Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// one focus target per option: the row is the radio, the button is just the picture of it
@Composable
private fun RadioRow(text: String, selected: Boolean, modifier: Modifier = Modifier, fontSize: TextUnit = 15.sp, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).then(modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, Modifier.minimumInteractiveComponentSize())
        Text(text, fontSize = fontSize)
    }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Header(title)
    Column(Modifier.selectableGroup()) {
        options.forEach { o -> RadioRow(label(o), o == selected, Modifier.padding(horizontal = 12.dp)) { onPick(o) } }
    }
}

@Composable
private fun LookPage(b: Browser) {
    val s = b.store.settings
    fun save() { b.store.save(); b.applyRuntimeSettings() }
    Choice("Theme", ThemeMode.entries, s.theme, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { s.theme = it; save() }
    Choice("Skin", Skin.entries, s.skin, { if (it == Skin.SOLID) "Solid single bar" else "Glass capsules" }) { s.skin = it; save() }
    Choice("Bar position", listOf(false, true), s.barTop, { if (it) "Top" else "Bottom" }) { s.barTop = it; save() }
    Header("Screen")
    SwitchRow("Hide status bar", "Gives the clock strip to the page, swipe down to peek", s.hideStatusBar) {
        s.hideStatusBar = it; save(); b.activity.setFullscreen(b.fullscreen)
    }
    Header("New tab")
    SwitchRow("Most visited row", "Built from your history on this phone", s.mostVisited) { s.mostVisited = it; save() }
    Choice("Close tabs automatically", AutoClose.entries, s.autoClose, { it.label }) { s.autoClose = it; b.store.save(); b.autoClose() }
    Text(
        "Counts from when you last opened a tab. Pinned and private tabs stay, and closed ones go to recently closed.",
        Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SitesPage(b: Browser) {
    val st = b.store
    val sites = st.customisedSites()
    if (sites.isEmpty()) {
        InfoRow("No sites yet", "Desktop mode, text size, dark pages and permissions you choose for a site show up here")
        return
    }
    val perms = PERMS.toMap()
    sites.forEach { host ->
        val bits = buildList {
            if (host in st.desktopSites) add("desktop site")
            st.siteText[host]?.let { add("text $it%") }
            if (host in st.darkSites) add("dark pages")
            st.sitePerms[host]?.forEach { (k, v) -> add("${(perms[k] ?: k).lowercase()} ${if (v == ALLOW) "allowed" else "blocked"}") }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(host, fontSize = 16.sp)
                Text(bits.joinToString(", ").replaceFirstChar(Char::uppercase), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { b.forgetSite(host) }, Modifier.semantics { contentDescription = "Reset $host" }) { Text("Reset") }
        }
    }
    Text(
        "Reset puts a site back to your defaults and turns ad blocking back on there.",
        Modifier.padding(horizontal = 20.dp, vertical = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ToolbarPage(b: Browser) {
    val s = b.store.settings
    fun save() = b.store.save()
    Header("Presets")
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Preset.entries.forEach { p ->
            val on = s.left == p.left && s.right == p.right
            // bold is the only visual cue, so say it out loud too
            OutlinedButton(onClick = { s.left = p.left; s.right = p.right; save() }, modifier = Modifier.semantics { selected = on }) {
                Text(p.label, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp)
            }
        }
    }
    Header("Preview")
    val preview = (s.left.map { it.label } + "address bar" + s.right.map { it.label }).joinToString(", ")
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).padding(8.dp)
            .clearAndSetSemantics { contentDescription = "Toolbar preview: $preview" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        s.left.forEach { Chip(it.label) }
        Box(Modifier.weight(1f).padding(horizontal = 4.dp).height(32.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text("address", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.right.forEach { Chip(it.label) }
    }
    val used = s.left + s.right
    Header("Slots (${used.size} of $MAX_SLOTS)")
    fun move(item: BarItem, delta: Int) {
        val all = (s.left.map { it to true } + s.right.map { it to false }).toMutableList()
        val i = all.indexOfFirst { it.first == item }
        val j = i + delta
        if (j !in all.indices) return
        val tmp = all[i]; all[i] = all[j]; all[j] = tmp
        s.left = all.filter { it.second }.map { it.first }
        s.right = all.filter { !it.second }.map { it.first }
        save()
    }
    val slots = s.left.map { it to "left" } + s.right.map { it to "right" }
    slots.forEachIndexed { i, (item, side) ->
        fun swap() {
            if (side == "left") { s.left = s.left - item; s.right = listOf(item) + s.right } else { s.right = s.right - item; s.left = s.left + item }
            save()
        }
        fun remove() { s.left = s.left - item; s.right = s.right - item; save() }
        // the buttons stay for touch and switch access, the actions let TalkBack do it all from the row
        val actions = buildList {
            if (i > 0) add(CustomAccessibilityAction("Move earlier") { move(item, -1); true })
            if (i < slots.lastIndex) add(CustomAccessibilityAction("Move later") { move(item, 1); true })
            add(CustomAccessibilityAction("Move to the ${if (side == "left") "right" else "left"} side") { swap(); true })
            add(CustomAccessibilityAction("Remove") { remove(); true })
        }
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { customActions = actions }.padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(item.label, Modifier.weight(1f))
            Text(side, Modifier.semantics { contentDescription = "$side side" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BarButton(Icons.Outlined.SwapHoriz, "Move ${item.label} to the other side") { swap() }
            BarButton(Icons.Outlined.KeyboardArrowUp, "Move ${item.label} earlier") { move(item, -1) }
            BarButton(Icons.Outlined.KeyboardArrowDown, "Move ${item.label} later") { move(item, 1) }
            BarButton(Icons.Outlined.Close, "Remove ${item.label}") { remove() }
        }
    }
    val free = BarItem.entries.filter { it !in used }
    if (used.size < MAX_SLOTS && free.isNotEmpty()) {
        Header("Add")
        free.forEach { item -> NavRow(item.label, null, action = "add to toolbar") { s.right = s.right + item; save() } }
    } else if (used.size >= MAX_SLOTS) {
        Text("Five slots is the limit, so the address always has room.", Modifier.padding(20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (BarItem.TABS !in used || BarItem.MENU !in used) {
        Text("Without a tabs or menu button, use the bar gestures to reach them.", Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Chip(label: String) {
    Text(
        label.take(7),
        Modifier.padding(horizontal = 2.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 6.dp),
        fontSize = 10.sp,
    )
}

@Composable
private fun MenuPage(b: Browser) {
    val s = b.store.settings
    Text("What you turn off is gone from the menu, not greyed out.", Modifier.padding(20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Header("Shown")
    MenuItem.entries.filter { !it.extra }.forEach { m ->
        SwitchRow(m.label, if (m == MenuItem.SETTINGS) "If everything else is off, Settings stays" else null, m in s.menuOn) {
            s.menuOn = if (it) s.menuOn + m else s.menuOn - m; b.store.save()
        }
    }
    Header("Extras")
    MenuItem.entries.filter { it.extra }.forEach { m ->
        SwitchRow(m.label, null, m in s.menuOn) { s.menuOn = if (it) s.menuOn + m else s.menuOn - m; b.store.save() }
    }
}

@Composable
private fun GesturesPage(b: Browser) {
    val s = b.store.settings
    SwitchRow("Swipe the bar sideways to switch tabs", null, s.swipeTabs) { s.swipeTabs = it; b.store.save() }
    Header("Swipe distance: ${s.swipeThreshold}dp")
    Slider(
        s.swipeThreshold.toFloat(), { s.swipeThreshold = it.toInt() }, valueRange = 24f..120f, onValueChangeFinished = { b.store.save() },
        modifier = Modifier.padding(horizontal = 20.dp).semantics { contentDescription = "Swipe distance"; stateDescription = "${s.swipeThreshold} dp" },
    )
    Text(
        "Gestures only live on the bar and buttons, so none of them clash with Android's back and home swipes.",
        Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Gesture.entries.forEach { g ->
        var open by remember { mutableStateOf(false) }
        NavRow(g.label, s.gestures[g]?.label, action = if (open) "collapse" else "choose action", state = if (open) "expanded" else "collapsed") { open = !open }
        if (open) {
            Column(Modifier.selectableGroup()) {
                GestureAction.entries.forEach { a ->
                    RadioRow(a.label, s.gestures[g] == a, Modifier.padding(start = 32.dp), TextUnit.Unspecified) {
                        s.gestures = s.gestures + (g to a); b.store.save(); open = false
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyPage(b: Browser, ui: Ui) {
    val s = b.store.settings
    fun save() { b.store.save(); b.applyRuntimeSettings() }
    Choice("Ad block", BlockLevel.entries, s.blockLevel, {
        when (it) {
            BlockLevel.OFF -> "Off"
            BlockLevel.STANDARD -> "Standard: ads, trackers, malware, cookie banners"
            BlockLevel.STRICT -> "Strict: also pop-ups, chat widgets, newsletters, app banners"
        }
    }) { s.blockLevel = it; b.blocker.setLevel(it); b.store.save() }
    Text("uBlock Origin ${b.blocker.version}, running inside the engine", Modifier.padding(horizontal = 20.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    InfoRow("Tracking protection", "Always strict: trackers, fingerprinting, cryptominers and cross-site cookies are blocked, tracking parameters are stripped from links, and sites get a Global Privacy Control signal.")
    SwitchRow("Clean links", "Remove tracking parameters and redirect wrappers from links you share or copy", s.cleanLinks) { s.cleanLinks = it; b.store.save() }
    SwitchRow("HTTPS-only mode", "Upgrade every connection, warn before an insecure page", s.httpsOnly) { s.httpsOnly = it; save() }
    Choice("DNS over HTTPS", Dns.entries, s.dns, { it.label }) { s.dns = it; save() }
    Header("Private tabs")
    SwitchRow("Lock private tabs", "Fingerprint or screen lock when you come back to the app", s.lockPrivate) { s.lockPrivate = it; b.store.save() }
    Header("Clearing")
    SwitchRow("Clear data on exit", "Tabs, history, cookies and site data go when you close the app", s.clearOnExit) { s.clearOnExit = it; b.store.save() }
    NavRow("Burn everything now", "Close all tabs and wipe history, cookies and site data") { b.burn(); ui.overlay = Overlay.NONE }
    NavRow("Clear history", "${b.store.history.size} pages") { b.store.wipeHistory(); b.message = "History cleared" }
    NavRow("Search engines", "${b.store.engineLabel}, plus your own keyword searches") { ui.settingsPage = "engines" }
    val engine = s.engine ?: Engine.DDG
    SwitchRow(
        "AI answers in search results",
        if (engine.noAi == null) "${engine.label} has no switch for this, its results look the same either way"
        else "Off keeps ${engine.label} to plain web results",
        s.searchAi,
    ) { s.searchAi = it; b.store.save() }
    Text(
        "Search keywords: start with one to search that site directly, like “yt lofi”. " +
            SiteSearch.entries.joinToString(", ") { "${it.keyword} ${it.label}" } + ".",
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val widgets = remember { android.appwidget.AppWidgetManager.getInstance(ctx) }
    if (widgets.isRequestPinAppWidgetSupported) {
        NavRow("Add search widget", "A search bar for your home screen, with voice and private tab buttons") {
            widgets.requestPinAppWidget(android.content.ComponentName(ctx, SearchWidget::class.java), null, null)
        }
    }
    Header("Passwords")
    Text(
        "Franken doesn't keep passwords. Your password manager (Bitwarden, 1Password, Proton Pass, Google) fills logins and passkeys through Android autofill.",
        Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    NavRow("Choose password manager", "Opens Android's autofill and passkey settings") { openPasswords(b) }
}

@Composable
private fun AccessPage(b: Browser) {
    val s = b.store.settings
    Header("Default text size: ${s.textScale}%")
    Slider(
        s.textScale.toFloat(), { b.setTextScale((it / 10).toInt() * 10) }, valueRange = 50f..250f,
        modifier = Modifier.padding(horizontal = 20.dp).semantics { contentDescription = "Default text size"; stateDescription = "${s.textScale} percent" },
    )
    Text(
        "The menu's text size changes one site and remembers it.",
        Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Choice("Read aloud speed", ReadAloud.SPEEDS.sorted(), s.readSpeed, { speedLabel(it) }) { s.readSpeed = it; b.store.save() }
    SwitchRow("Force zoom", "Let you pinch-zoom on sites that try to stop it", s.forceZoom) { s.forceZoom = it; b.store.save(); b.applyRuntimeSettings() }
    SwitchRow("Swap tab swipe gestures", "Off: swipe a card to close it, swipe the context row to switch. On: swipe the page to switch, close with the X.", s.swapSwipe) {
        s.swapSwipe = it; b.store.save()
    }
}

@Composable
private fun AdvancedPage(b: Browser) {
    Header("Backup")
    NavRow("Export settings and layout", "Settings, toolbar, menu, shortcuts and saved links as JSON. No tabs or history.") { b.activity.exportSettings() }
    NavRow("Import settings and layout", null) { b.activity.importSettings() }
    Header("About")
    InfoRow("Franken ${BuildConfig.VERSION_NAME}", "GeckoView ${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION}, uBlock Origin ${b.blocker.version}")
    InfoRow("No telemetry", "Franken sends nothing about you anywhere. The only background requests are filter list updates and Safe Browsing checks.")
}

@Composable
private fun DownloadsPage(b: Browser) {
    if (b.store.downloads.isEmpty()) {
        Text("Nothing downloaded yet", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    b.store.downloads.toList().forEach { d ->
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "open") { b.openDownload(d) }.padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${size(d.size)} · ${ago(d.time)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(modifier = Modifier.semantics { contentDescription = "Share ${d.name}" }, onClick = {
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType(d.mime)
                    .putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse(d.uri))
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                b.activity.startActivity(android.content.Intent.createChooser(i, null))
            }) { Text("Share") }
            TextButton(onClick = { b.deleteDownload(d) }, Modifier.semantics { contentDescription = "Delete ${d.name}" }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}

fun size(bytes: Long): String = when {
    bytes <= 0 -> "?"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / 1048576.0)
}

@Composable
private fun ExtensionsPage(b: Browser, ui: Ui) {
    var url by remember { mutableStateOf("") }
    Text(
        "Open any extension page in one of these stores and tap Add to Franken. Chrome and Edge extensions are converted on the phone, most work but ones that need Chrome-only features won't. The built-in ad block lives in Privacy.",
        Modifier.padding(20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExtStore.entries.forEach { st ->
            OutlinedButton(onClick = { b.newTab(st.home, desktop = st.desktopSite); ui.overlay = Overlay.NONE }, Modifier.semantics { contentDescription = "Open ${st.label}" }) {
                Text(st.label.substringBefore(' '), fontSize = 13.sp)
            }
        }
    }
    b.extensions.toList().forEach { e ->
        val name = e.metaData.name ?: e.id
        // the buttons are named after the extension, a bare "Remove" is useless when swiping through the list
        fun named(verb: String) = Modifier.semantics { contentDescription = "$verb $name" }
        HorizontalDivider(Modifier.padding(top = 12.dp))
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(name, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold)
            Text(e.metaData.description.orEmpty(), fontSize = 12.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                val enabled = e.metaData.enabled
                TextButton(onClick = { b.setExtensionEnabled(e, !enabled) }, named(if (enabled) "Disable" else "Enable")) { Text(if (enabled) "Disable" else "Enable") }
                b.extensionActions[e.id]?.let { a -> TextButton(onClick = { a.click(); ui.overlay = Overlay.NONE }, named("Open")) { Text("Open") } }
                e.metaData.optionsPageUrl?.let { o -> TextButton(onClick = { b.newTab(o); ui.overlay = Overlay.NONE }, named("Options for")) { Text("Options") } }
                TextButton(onClick = { b.uninstall(e) }, named("Remove")) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    Header("Install from a link")
    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(url, { url = it }, Modifier.weight(1f), label = { Text("Store page or .xpi link") }, singleLine = true)
        TextButton(enabled = url.trim().startsWith("https://"), onClick = { b.installAny(url.trim()); url = "" }) { Text("Install") }
    }
}

// ---- first run --------------------------------------------------------------------------

@Composable
fun FirstRun(b: Browser) {
    val s = b.store.settings
    var pick by remember { mutableStateOf<Engine?>(null) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().padding(24.dp)
            .semantics { paneTitle = "Choose a search engine" },
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Franken", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Pick a search engine. Nothing is pre-selected and none of them are paid placements.", Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).selectableGroup()) {
            Engine.entries.forEach { e -> EngineRow(e, pick == e) { pick = e } }
        }
        Button(enabled = pick != null, onClick = { s.engine = pick; b.store.firstRun = false; b.store.save() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Start browsing")
        }
    }
}

@Composable
private fun ColumnScope.EngineRow(e: Engine, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the monogram is just the first letter, reading it out would only stutter the name
        Box(Modifier.clearAndSetSemantics {}) { Monogram(e.label, e.name, 32.dp) }
        Spacer(Modifier.width(14.dp))
        Text(e.label, Modifier.weight(1f))
        RadioButton(selected, null, Modifier.minimumInteractiveComponentSize())
    }
}
