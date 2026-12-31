package ie.semyon.franken

import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

enum class Overlay { NONE, TABS, MENU, SITE, SETTINGS, ADD_TO, HISTORY }

class Ui {
    var overlay by mutableStateOf(Overlay.NONE)
    var editing by mutableStateOf(false)
    var finding by mutableStateOf(false)
    var findText by mutableStateOf("")
    var findCount by mutableStateOf("")
    var tabsPage by mutableIntStateOf(3)
    var settingsPage by mutableStateOf<String?>(null)
    var addShortcut by mutableStateOf(false)
    var brightness by mutableIntStateOf(100)
    var translatePicker by mutableStateOf(false)

    fun closeFind(tab: Tab?) {
        if (!finding) return
        finding = false
        findText = ""
        findCount = ""
        tab?.session?.finder?.clear()
    }
}

val BAR = 56.dp
val BAR_COMPACT = 34.dp
// vertical padding around the glass bar, part of what covers the page. the classic bar has none
val BAR_PAD = 8.dp

@Composable
fun FrankenRoot(b: Browser) {
    val s = b.store.settings
    FrankenTheme(s.theme) { dark ->
        LaunchedEffect(dark) { b.activity.setSystemBarIcons(dark) }
        Surface(color = MaterialTheme.colorScheme.background) {
            NoKeyboardLearning({ b.active?.private == true }) {
                if (s.engine == null) FirstRun(b) else BrowserScreen(b)
            }
        }
        // out here so it also shows over first run, which is where damaged settings land you. it only names franken's
        // own data, so it's fine over the private lock. a fullscreen video, which may be a small window with nowhere to
        // tap OK, plays on and the notice waits
        if (!b.fullscreen) b.store.notice?.let { text ->
            SavedDataNotice(
                text,
                ok = {
                    b.store.notice = null
                    // saves held back by the notice were dropped, not queued
                    b.store.flush()
                },
                close = { b.activity.moveTaskToBack(true) },
            )
        }
    }
}

// a dialog rather than a toast, which times out and gives way to the next one. OK can let the store replace data it
// couldn't read, so nothing else counts as one: back leaves the app like Close, and a tap outside does nothing.
// leaving doesn't finish the activity, which would run clear on exit
@Composable
private fun SavedDataNotice(text: String, ok: () -> Unit, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    modifier = Modifier.semantics { paneTitle = "Saved data" },
    title = { Text("Saved data", Modifier.semantics { heading() }) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onClick = ok) { Text("OK") } },
    dismissButton = { TextButton(onClick = close) { Text("Close Franken") } },
    properties = DialogProperties(dismissOnClickOutside = false),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(b: Browser) {
    val ui = b.ui
    val s = b.store.settings
    val tab = b.active
    val focus = LocalFocusManager.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        // a returning app can replace Find or the address field. release its keyboard's Back handler first
        if (ui.finding || ui.editing) focus.clearFocus(force = true)
    }
    val locked = tab != null && tab.private && s.lockPrivate && !b.activity.privateUnlocked
    // an app's custom tab always has its slim bar on top, like chrome's
    val top = s.barTop || tab?.custom == true
    // a top bar that shrinks would resize the page every frame, so only the bottom bar goes compact
    val compact = b.scrollingDown && !ui.editing && !ui.finding && tab?.isBlank == false && !top
    // read only where it's drawn, so the animation doesn't recompose the whole screen every frame
    val barH = animateDpAsState(if (compact) BAR_COMPACT else BAR, label = "bar")
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val pad = if (s.skin == Skin.GLASS) BAR_PAD else 0.dp

    BackHandler(enabled = true) {
        when {
            ui.overlay != Overlay.NONE -> ui.overlay = Overlay.NONE
            // the page and anything it asked stay as they were behind the lock, so all that's left is to leave.
            // the lock has its own button for normal tabs
            locked -> b.activity.moveTaskToBack(true)
            ui.editing -> ui.editing = false
            ui.finding -> ui.closeFind(tab)
            // a dialog the page is waiting on goes before the page does
            b.dismissDialog() -> {}
            b.fullscreen -> tab?.session?.exitFullScreen()
            tab != null && b.dismissRefusal(tab) -> {}
            tab?.canBack == true -> b.goBack(tab)
            tab != null && (tab.fromApp || tab.custom) -> b.closeAppTab(tab)
            tab != null && !tab.isBlank && b.tabsIn(tab.private).size > 1 -> b.close(tab)
            else -> b.activity.moveTaskToBack(true)
        }
    }

    // apply the brightness extra to the window
    LaunchedEffect(ui.brightness) {
        val w = b.activity.window
        w.attributes = w.attributes.apply { screenBrightness = if (ui.brightness >= 100) -1f else ui.brightness / 100f }
    }

    // whatever was open about a private page closes when it locks. the switcher and settings can stay, they cover
    // the lock and keep private tabs hidden themselves
    LaunchedEffect(locked) {
        if (!locked) return@LaunchedEffect
        ui.editing = false
        if (ui.overlay != Overlay.TABS && ui.overlay != Overlay.SETTINGS) ui.overlay = Overlay.NONE
    }

    // a full screen overlay hides everything under it, so screen readers shouldn't walk into the page or its bar
    val covered = ui.overlay == Overlay.TABS || ui.overlay == Overlay.SETTINGS || ui.editing
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().then(if (covered || locked) Modifier.clearAndSetSemantics {} else Modifier)) {
            if (!b.fullscreen) Spacer(Modifier.statusBarsPadding())
            if (top && !b.fullscreen) BarHost(b, ui, barH)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // edge-to-edge means android no longer resizes the window for the keyboard, so the page shrinks
                // itself (gecko then scrolls the focused field into view) and the bottom bar steps aside.
                // the animation target, not the animated inset, so the page resizes once rather than every frame
                val imeTarget = WindowInsets.imeAnimationTarget.getBottom(density)
                val keyboard = imeTarget > 0 && !ui.editing && !ui.finding
                val refused = tab?.let { b.refused(it) }
                val barArea = !top && !b.fullscreen
                val bottomBar = barArea && !keyboard
                // max stays put while the keyboard is up so gecko doesn't reflow, the bar just counts as hidden
                val maxBarPx = if (barArea) with(density) { (BAR + pad + navBottom).roundToPx() } else 0
                Box(Modifier.fillMaxSize().padding(bottom = if (keyboard) with(density) { imeTarget.toDp() } else 0.dp)) {
                    PageView(
                        b, tab.takeIf { refused == null }, hidden = locked || covered,
                        bottomBarPx = { if (bottomBar) with(density) { (barH.value + pad + navBottom).roundToPx() } else 0 },
                        maxBarPx = maxBarPx,
                    )
                }
                if (tab != null && tab.isBlank) NewTabPage(b, ui, bottomPad = if (top) 0.dp else BAR + pad + navBottom)
                else if (!locked && refused != null) BlockerFailed(refused, bottomPad = if (top) 0.dp else BAR + pad + navBottom)
                else if (tab != null && b.bare(tab)) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                if (tab != null && !b.fullscreen) {
                    PageProgress(
                        tab,
                        Modifier.align(if (bottomBar) Alignment.BottomCenter else Alignment.TopCenter)
                            .offset { IntOffset(0, if (bottomBar) -(barH.value + pad + navBottom).roundToPx() else 0) },
                    )
                }
                if (bottomBar) {
                    // find keeps the bar above the keyboard
                    Column(Modifier.align(Alignment.BottomCenter).then(if (ui.finding) Modifier.windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars)) else Modifier)) {
                        StoreChip(b, tab)
                        if (!locked) BlockerNote(b, tab)
                        ReadAloudBar(b)
                        TranslateChip(b, ui)
                        DefaultBanner(b, ui)
                        if (ui.overlay != Overlay.SETTINGS) Toasts(b)
                        BarHost(b, ui, barH)
                        Spacer(Modifier.height(navBottom).fillMaxWidth().background(barBackground(b, s)))
                    }
                }
                // picture in picture is fullscreen too. a message that comes up meanwhile shows afterwards
                if (top && !b.fullscreen) Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
                    if (!locked) BlockerNote(b, tab)
                    ReadAloudBar(b)
                    TranslateChip(b, ui)
                    DefaultBanner(b, ui)
                    if (ui.overlay != Overlay.SETTINGS) Toasts(b)
                }
                if (ui.translatePicker && !locked) TranslatePicker(b, ui)
            }
        }

        val cover = ui.overlay == Overlay.TABS || ui.overlay == Overlay.SETTINGS
        LaunchedEffect(cover) {
            // after the switcher's thumbnail has been captured and its entrance has run
            if (cover) delay(400)
            b.covered = cover
        }
        if (locked && b.fileSession == null) PrivateLock(b, visible = ui.overlay == Overlay.NONE)
        // keyed so a switch to a private tab makes a new field, with the keyboard told not to learn from it
        if (ui.editing && !locked) androidx.compose.runtime.key(tab?.id) { EditAddress(b, ui) }
        if (ui.overlay == Overlay.MENU && !locked) MenuPopover(b, ui)
        if (ui.overlay == Overlay.TABS) TabsScreen(b, ui)
        // closing the last tab lands on the new tab page, the same as opening the app, not a switcher with one blank card
        LaunchedEffect(b.lastTabClosed) { if (b.lastTabClosed > 0 && ui.overlay == Overlay.TABS) ui.overlay = Overlay.NONE }
        if (ui.overlay == Overlay.SETTINGS) SettingsScreen(b, ui)
        if (!locked) {
            if (ui.overlay == Overlay.SITE) SiteSheet(b, ui)
            if (ui.overlay == Overlay.ADD_TO) AddToSheet(b, ui)
            if (ui.overlay == Overlay.HISTORY) HistorySheet(b, ui)
            if (b.extensions.popup != null) ExtensionPopup(b)
            if (ui.addShortcut) AddShortcutDialog(b) { ui.addShortcut = false }
            b.transfers.prompts.firstOrNull { !it.item.private || tab?.private == true }?.let { DownloadConfirmation(b, it) }
        }
        b.fileSession?.takeIf { !it.private || tab?.private == true }?.let { FileWorkspace(b, it, locked) }
        // hidden, not cancelled, behind the private lock, because the system picker can trigger the lock mid-flow
        if (!locked) UploadSheet(b)
        // the page's dialogs wait for the unlock too. restoring a backup is asked over settings, and choosing the file
        // is enough to lock, so settings still shows its own
        val pageAsks = b.prompts.open != null || b.permissionAsk != null || b.contextAsk != null
        if (!locked || (ui.overlay == Overlay.SETTINGS && !pageAsks)) Dialogs(b)
    }
}

@Composable
fun barBackground(b: Browser, s: Settings): Color =
    if (s.skin == Skin.GLASS) Color.Transparent
    else if (b.active?.private == true) PrivateTint.copy(alpha = 0.22f).compositeOver(MaterialTheme.colorScheme.surface)
    else MaterialTheme.colorScheme.surface

@Composable
fun PageView(b: Browser, tab: Tab?, hidden: Boolean, bottomBarPx: () -> Int, maxBarPx: Int) {
    val session = tab?.session
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { b.refresher.also { (it.parent as? ViewGroup)?.removeView(it) } },
        update = { r ->
            // a locked private page stays out of talkback's reach as well as out of sight
            r.importantForAccessibility = if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            val v = b.view
            v.showPage(session)
            // the bar floats over the page. gecko lays fixed elements out above the full bar and wants to be
            // told how much of it is currently hidden, not how much shows
            if (v.getTag(R.id.franken_bar_max) != maxBarPx) {
                v.setTag(R.id.franken_bar_max, maxBarPx)
                v.setDynamicToolbarMaxHeight(maxBarPx)
            }
            // bottomBarPx reads the bar animation, which re-runs this block only and not the screen
            val hidden = -(maxBarPx - bottomBarPx()).coerceAtLeast(0)
            if (v.getTag(R.id.franken_bar_hidden) != hidden) {
                v.setTag(R.id.franken_bar_hidden, hidden)
                v.setVerticalClipping(hidden)
            }
        },
    )
}

// its own scope, so loading progress only redraws the bar and not the whole screen
@Composable
fun PageProgress(tab: Tab, modifier: Modifier) {
    if (!tab.loading || tab.progress >= 100) return
    LinearProgressIndicator(
        progress = { tab.progress / 100f },
        modifier = modifier.fillMaxWidth().height(3.dp),
        color = if (tab.private) PrivateTint else MaterialTheme.colorScheme.primary,
        trackColor = Color.Transparent,
    )
}

// a page waits for the ad blocker after an install or update, which would otherwise look like one that won't load
@Composable
fun BlockerNote(b: Browser, tab: Tab?) {
    if (tab == null || tab.isBlank || !b.waiting(tab) || b.ui.overlay != Overlay.NONE || b.ui.editing) return
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Surface(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(24.dp), color = c.surfaceContainerHigh, contentColor = c.onSurface, shadowElevation = 2.dp,
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp).clearAndSetSemantics {}, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Getting ad blocking ready", fontSize = 14.sp)
            }
        }
    }
}

// stands in for the page when the blocker didn't start
@Composable
internal fun BlockerFailed(request: Blocker.Waiter, bottomPad: Dp = 0.dp) = androidx.compose.runtime.key(request) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(bottom = bottomPad)
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Ad blocking didn’t start, so the page wasn’t opened",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium,
        )
        Button(onClick = request::retry) { Text("Try again") }
        TextButton(onClick = request::openOnce) { Text("Open once with ads", textAlign = TextAlign.Center) }
    }
}

// shown on extension pages in the firefox, chrome and edge stores
@Composable
fun StoreChip(b: Browser, tab: Tab?) {
    val item = tab?.url?.let(::storeItem) ?: return
    Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
        Button(onClick = { b.extensions.installFromStore(item) }) {
            Icon(Icons.Outlined.Extension, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Add to Franken")
        }
    }
}

@Composable
fun Toasts(b: Browser) {
    val msg = b.message
    val undo = b.undo
    LaunchedEffect(msg) { if (msg != null) { delay(2600); b.message = null } }
    LaunchedEffect(undo) { if (undo != null) { delay(4500); b.undo = null } }
    // no title: it puts the page on screen for anyone looking, and private tabs are meant to leave nothing behind
    val text = undo?.let { if (it.tab.private) "Private tab closed" else "Tab closed" } ?: msg
    AnimatedVisibility(text != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
        Surface(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text.orEmpty(), Modifier.weight(1f).padding(vertical = 10.dp), fontSize = 14.sp, maxLines = 2)
                if (undo != null) TextButton(onClick = { b.undoClose() }) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
            }
        }
    }
}

// asks once the app has been opened a few times, and never while it already is the default. "not now" waits a
// week, "don't ask again" is for good. settings has the same switch for later
@Composable
fun DefaultBanner(b: Browser, ui: Ui) {
    val s = b.store.settings
    val a = b.activity
    val tab = b.active
    val show = s.opens >= 3 && !s.defaultNever && System.currentTimeMillis() >= s.defaultAskAt && a.canAskDefault &&
        !a.isDefaultBrowser && tab != null && !tab.custom && !tab.private && ui.overlay == Overlay.NONE && !ui.editing && !ui.finding
    if (!show) return
    fun later() { s.defaultAskAt = System.currentTimeMillis() + 7 * 86_400_000L; b.store.save() }
    val c = MaterialTheme.colorScheme
    Surface(
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = c.surfaceContainerHigh,
        contentColor = c.onSurface,
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text("Open links in Franken?", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                "Make it your default browser and links from other apps open here, with ad blocking.",
                Modifier.padding(top = 2.dp, end = 8.dp), fontSize = 13.sp, color = c.onSurfaceVariant,
            )
            // wraps whole buttons at large font sizes rather than breaking "Set as default" over two lines
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { s.defaultNever = true; b.store.save() }) { Text("Don't ask again", color = c.onSurfaceVariant) }
                TextButton(onClick = { later() }) { Text("Not now") }
                TextButton(onClick = { later(); a.askToBeDefault() }) { Text("Set as default", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
