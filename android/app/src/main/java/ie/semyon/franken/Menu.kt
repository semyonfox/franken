package ie.semyon.franken

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ChromeReaderMode
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HideSource
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MenuPopover(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val session = tab.session
    var pdf by remember(session, tab.url) { mutableStateOf(false) }
    LaunchedEffect(session, tab.url, tab.loading) {
        if (!tab.isBlank && session?.isOpen == true) {
            session.isPdfJs().accept({ pdf = it == true }, { pdf = false })
        }
    }
    val s = b.store.settings
    val on = s.menuOn
    // kept with the address it was looked up for. private pages don't offer it, the app would keep its own record
    val address = tab.url
    val app = remember(tab, address, on) {
        if (MenuItem.OPEN_APP in on && !tab.isBlank && !tab.private) b.appFor(address) else null
    }
    val c = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val maxMenu = LocalConfiguration.current.screenHeightDp.dp - topInset - navBottom - BAR - 24.dp
    fun close() { ui.overlay = Overlay.NONE }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() },
    ) {
        Surface(
            modifier = Modifier.align(if (s.barTop) Alignment.TopEnd else Alignment.BottomEnd)
                .padding(
                    end = 8.dp,
                    bottom = if (s.barTop) 0.dp else BAR + navBottom + 6.dp,
                    top = if (s.barTop) topInset + BAR + 6.dp else 0.dp,
                )
                .widthIn(max = 340.dp)
                .semantics { paneTitle = "Menu" }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(22.dp),
            color = c.surfaceContainerHigh,
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.heightIn(max = maxMenu).verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
                val page = !tab.isBlank
                if (MenuItem.TOGGLES in on) {
                    // every toggle row is a five column grid so the rows line up with each other
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Toggle(Icons.Outlined.PushPin, "Pin", tab.pinned) { tab.pinned = !tab.pinned; b.store.save() }
                        Toggle(Icons.Outlined.HideSource, "Hide items", false, enabled = page && b.blocker.ready, stateful = false) { b.blocker.pickElement(); close() }
                        Toggle(Icons.Outlined.DarkMode, "Dark", b.darkFor(tab), enabled = page) { b.toggleDark(tab) }
                        Toggle(Icons.Outlined.DesktopWindows, "Desktop", tab.desktop, enabled = page) { b.toggleDesktop(tab); close() }
                        val saved = b.store.saved.any { it.url == tab.url }
                        Toggle(if (saved) Icons.Outlined.Star else Icons.Outlined.StarBorder, "Save", saved, enabled = page) { b.toggleSaved(tab) }
                    }
                    MenuDivider()
                }
                if (MenuItem.TEXT_ROW in on) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        // on a page it's that site's size, the default is in settings, accessibility
                        TextSize(Modifier.weight(3f), b.textScaleFor(tab), if (page) "Text size on this site" else "Text size") {
                            if (page) b.setSiteTextScale(tab, it) else b.setTextScale(it)
                        }
                        Toggle(Icons.Outlined.Translate, "Translate", tab.translated, enabled = page) {
                            if (tab.translated) b.translation.translate(tab) else ui.translatePicker = true
                            close()
                        }
                        Toggle(Icons.AutoMirrored.Outlined.ChromeReaderMode, "Reader", tab.reader, enabled = page) { b.reader(tab); close() }
                    }
                    MenuDivider()
                }
                if (MenuItem.EXTRA_ROW in on) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Toggle(Icons.Outlined.VisibilityOff, "Private", false, stateful = false) { b.newTab(private = true); close() }
                        Toggle(Icons.Outlined.Brightness6, "${ui.brightness}%", ui.brightness < 100, stateful = false) {
                            ui.brightness = when (ui.brightness) { 100 -> 60; 60 -> 30; else -> 100 }
                        }
                        Toggle(Icons.Outlined.Shield, "Ad block", !b.siteTrusted && s.blockLevel != BlockLevel.OFF, enabled = page && s.blockLevel != BlockLevel.OFF) {
                            b.setSiteBlocking(tab, b.siteTrusted)
                        }
                    }
                    MenuDivider()
                }
                // first of the rows so it shows without scrolling. the Files page holds transfers, saved files and the tools
                if (MenuItem.DOWNLOADS in on) MenuRow(Icons.Outlined.Folder, "Files", detail = "Downloads, PDF, photo and video tools") {
                    ui.settingsPage = "downloads"
                    ui.overlay = Overlay.SETTINGS
                }
                // every page visited. Overlay.HISTORY is this tab's back and forward list
                if (MenuItem.HISTORY in on) MenuRow(Icons.Outlined.History, "History") { ui.settingsPage = "history"; ui.overlay = Overlay.SETTINGS }
                if (MenuItem.ADD_TO in on) MenuRow(Icons.Outlined.Bookmarks, "Add page to…", enabled = page) { ui.overlay = Overlay.ADD_TO }
                if (MenuItem.FIND in on) MenuRow(Icons.Outlined.Search, "Find in page", enabled = page) { close(); ui.finding = true }
                if (MenuItem.READ_ALOUD in on) MenuRow(Icons.Outlined.RecordVoiceOver, "Read aloud", enabled = page) { close(); b.readAloud(tab) }
                if (MenuItem.SHARE in on) MenuRow(Icons.Outlined.Share, "Share", enabled = page) { close(); b.share(tab) }
                if (app != null) MenuRow(Icons.AutoMirrored.Outlined.OpenInNew, "Open in ${app.second}") {
                    close()
                    // a redirect can land between the lookup and the tap, and openInApp sends wherever the tab is now
                    if (b.active === tab && tab.url == address) b.openInApp(tab, app.first)
                    else b.message = "The page changed before it could open in ${app.second}"
                }
                if (MenuItem.SITE in on) MenuRow(Icons.Outlined.Tune, "Website settings", enabled = page) { ui.overlay = Overlay.SITE }
                if (MenuItem.PDF in on) MenuRow(Icons.Outlined.PictureAsPdf, "Save as PDF", enabled = page) { close(); b.savePdf(tab) }
                if (pdf) MenuRow(Icons.Outlined.PictureAsPdf, "Edit PDF") { close(); b.editPdf(tab) }
                if (MenuItem.PASSWORDS in on) MenuRow(Icons.Outlined.Password, "Passwords") { close(); openPasswords(b) }
                if (MenuItem.EXTENSIONS in on) MenuRow(Icons.Outlined.Extension, "Extensions") { ui.settingsPage = "extensions"; ui.overlay = Overlay.SETTINGS }
                if (MenuItem.BURN in on) MenuRow(Icons.Outlined.LocalFireDepartment, "Burn everything") { close(); b.burn() }
                if (MenuItem.SETTINGS in on || on.none { !it.extra }) MenuRow(Icons.Outlined.Settings, "Settings") { ui.settingsPage = null; ui.overlay = Overlay.SETTINGS }
            }
        }
    }
}

fun openPasswords(b: Browser) {
    // android 14+ has one screen for credential providers, older versions use autofill settings
    val actions = listOf("android.settings.CREDENTIAL_PROVIDER", "android.settings.REQUEST_SET_AUTOFILL_SERVICE_SETTINGS", android.provider.Settings.ACTION_SETTINGS)
    for (a in actions) {
        val ok = runCatching {
            b.activity.startActivity(Intent(a).apply {
                if (a.contains("CREDENTIAL")) data = Uri.parse("package:${b.activity.packageName}")
            })
        }.isSuccess
        if (ok) return
    }
}

@Composable
fun MenuDivider() = HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
fun RowScope.Toggle(icon: ImageVector, label: String, on: Boolean, enabled: Boolean = true, stateful: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = if (stateful) Role.Switch else Role.Button, onClick = onClick)
            .semantics { if (stateful) stateDescription = if (on) "On" else "Off" }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (on) c.primaryContainer else c.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = (if (on) c.onPrimaryContainer else c.onSurface).copy(alpha = if (enabled) 1f else 0.35f))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, maxLines = 1, color = c.onSurface.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

// text size spans three toggle columns: one pill the same height as the toggle circles, labelled like them
@Composable
fun TextSize(modifier: Modifier, scale: Int, label: String, set: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier.padding(horizontal = 6.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.fillMaxWidth().height(40.dp).clip(CircleShape).background(c.surfaceVariant),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp, 40.dp).clickable(role = Role.Button) { set(scale - 10) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.TextDecrease, "Smaller text", Modifier.size(20.dp), tint = c.onSurface)
            }
            Text(
                "$scale%",
                Modifier.weight(1f).clickable(onClickLabel = "reset to 100 percent", role = Role.Button) { set(100) }
                    .semantics { contentDescription = "$label $scale percent" },
                textAlign = TextAlign.Center,
                fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.onSurface,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Box(Modifier.size(48.dp, 40.dp).clickable(role = Role.Button) { set(scale + 10) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.TextIncrease, "Larger text", Modifier.size(20.dp), tint = c.onSurface)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, Modifier.clearAndSetSemantics {}, fontSize = 11.sp, maxLines = 1, color = c.onSurface)
    }
}

@Composable
fun MenuRow(icon: ImageVector, label: String, enabled: Boolean = true, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.35f
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            if (detail != null) Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
    }
}
