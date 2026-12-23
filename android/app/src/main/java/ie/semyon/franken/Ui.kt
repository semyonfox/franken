package ie.semyon.franken

import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ChromeReaderMode
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HideSource
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.filled.Shield as FilledShield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tab as TabIcon
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import java.util.Locale

enum class Overlay { NONE, TABS, MENU, SITE, SETTINGS, ADD_TO, HISTORY, EXT_POPUP }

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
                val barArea = !top && !b.fullscreen
                val bottomBar = barArea && !keyboard
                // max stays put while the keyboard is up so gecko doesn't reflow, the bar just counts as hidden
                val maxBarPx = if (barArea) with(density) { (BAR + pad + navBottom).roundToPx() } else 0
                Box(Modifier.fillMaxSize().padding(bottom = if (keyboard) with(density) { imeTarget.toDp() } else 0.dp)) {
                    PageView(
                        b, tab, hidden = locked || covered,
                        bottomBarPx = { if (bottomBar) with(density) { (barH.value + pad + navBottom).roundToPx() } else 0 },
                        maxBarPx = maxBarPx,
                    )
                }
                if (tab != null && tab.isBlank) NewTabPage(b, ui, bottomPad = if (top) 0.dp else BAR + pad + navBottom)
                else if (tab != null && !locked && b.refused(tab)) BlockerFailed(b, tab, bottomPad = if (top) 0.dp else BAR + pad + navBottom)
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
            if (b.popupSession != null) ExtensionPopup(b)
            if (ui.addShortcut) AddShortcutDialog(b) { ui.addShortcut = false }
            b.transfers.prompts.firstOrNull { !it.item.private || tab?.private == true }?.let { DownloadConfirmation(b, it) }
        }
        b.fileSession?.takeIf { !it.private || tab?.private == true }?.let { FileWorkspace(b, it, locked) }
        // hidden, not cancelled, behind the private lock, because the system picker can trigger the lock mid-flow
        if (!locked) UploadSheet(b)
        // the page's dialogs wait for the unlock too. restoring a backup is asked over settings, and choosing the file
        // is enough to lock, so settings still shows its own
        val pageAsks = b.prompt != null || b.permissionAsk != null || b.contextAsk != null
        if (!locked || (ui.overlay == Overlay.SETTINGS && !pageAsks)) Dialogs(b)
    }
}

@Composable
fun barBackground(b: Browser, s: Settings): Color =
    if (s.skin == Skin.GLASS) Color.Transparent
    else if (b.active?.private == true) PrivateTint.copy(alpha = 0.22f).compositeOver(MaterialTheme.colorScheme.surface)
    else MaterialTheme.colorScheme.surface

fun Color.compositeOver(bg: Color): Color {
    val a = alpha
    return Color(red * a + bg.red * (1 - a), green * a + bg.green * (1 - a), blue * a + bg.blue * (1 - a), 1f)
}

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
            if (v.session !== session) {
                if (v.session != null) v.releaseSession()
                if (session != null) v.setSession(session)
            }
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

// stands in for the page when the blocker didn't start and the tab has nothing else to show
@Composable
private fun BlockerFailed(b: Browser, tab: Tab, bottomPad: Dp) {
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
        Button(onClick = { b.reload(tab) }) { Text("Try again") }
    }
}

// shown on extension pages in the firefox, chrome and edge stores
@Composable
fun StoreChip(b: Browser, tab: Tab?) {
    val item = tab?.url?.let(::storeItem) ?: return
    Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
        Button(onClick = { b.installFromStore(item) }) {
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

// any language gecko has models for, the phone's own first. the page's language is left out
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslatePicker(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val close = { ui.translatePicker = false }
    LaunchedEffect(Unit) { b.loadTranslateTargets() }
    val mine = Locale.getDefault().language
    // gecko lists chinese twice (zh-Hans, zh-Hant), so tags with a script keep it in the name
    fun label(code: String) = Locale.forLanguageTag(code).let { if (it.script.isEmpty()) b.languageName(code) else it.getDisplayName(Locale.getDefault()) }
    val from = tab.docLang?.let { Locale.forLanguageTag(it.replace('_', '-')).language }
    var query by remember { mutableStateOf("") }
    // matches the name in the phone's language or the language's own, so "german" and "deutsch" both find it
    fun matches(code: String) = query.isBlank() || listOf(label(code), Locale.forLanguageTag(code).getDisplayName(Locale.forLanguageTag(code)))
        .any { it.contains(query.trim(), ignoreCase = true) }
    val targets = b.translateTargets?.let { all ->
        all.filter { Locale.forLanguageTag(it).language != from }
            .sortedWith(compareBy({ Locale.forLanguageTag(it).language != mine }, { label(it) }))
    }
    val shown = targets?.filter(::matches)
    // fully open, so the search box stays above the keyboard
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        properties = ModalBottomSheetProperties(securePolicy = if (tab.private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
        Text(if (from != null) "Translate from ${b.languageName(from)} into" else "Translate into",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        when {
            targets == null -> Text("Loading languages", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            targets.isEmpty() -> Text("Translation isn't available right now", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                PlainField(query, { query = it }, "Search languages", Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    onGo = { shown?.firstOrNull()?.let { close(); b.translate(tab, it) } })
                if (shown.isNullOrEmpty()) Text("No language matches “${query.trim()}”", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    items(shown.orEmpty(), key = { it }) { code ->
                        Text(label(code), Modifier.fillMaxWidth().clickable(role = Role.Button) { close(); b.translate(tab, code) }
                            .heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 14.dp), fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

// a small pill rather than a popup, so it never covers the page. the first translation of a language pair
// downloads its models, which the chip says before anything is fetched
@Composable
fun TranslateChip(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    if (!tab.offerTranslate || tab.translated || tab.custom || ui.overlay != Overlay.NONE || ui.editing || ui.finding) return
    val c = MaterialTheme.colorScheme
    val lang = b.languageName(tab.docLang)
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(50), color = c.surfaceContainerHigh, contentColor = c.onSurface, shadowElevation = 2.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clickable(role = Role.Button) { b.translate(tab) }.heightIn(min = 48.dp).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Translate, null, Modifier.size(18.dp), tint = c.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Translate from $lang", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    tab.translateSize?.takeIf { it > 0 }?.let {
                        Text(" · ${(it + 999_999) / 1_000_000} MB once", fontSize = 13.sp, color = c.onSurfaceVariant)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Translation options", Modifier.size(20.dp)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Always translate $lang") }, { menu = false; b.alwaysTranslate(tab) })
                        DropdownMenuItem({ Text("Translate into another language") }, { menu = false; ui.translatePicker = true })
                        if (!tab.private) DropdownMenuItem({ Text("Never for this site") }, { menu = false; b.neverTranslateSite(tab) })
                    }
                }
                IconButton(onClick = { b.dismissTranslate(tab) }) { Icon(Icons.Outlined.Close, "Dismiss", Modifier.size(20.dp)) }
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

// ---- the bar ------------------------------------------------------------------

@Composable
fun BarHost(b: Browser, ui: Ui, heightState: State<Dp>) {
    val height = heightState.value
    val s = b.store.settings
    val tab = b.active ?: return
    if (ui.finding) return FindBar(b, ui)
    if (tab.custom) return CustomBar(b, tab)
    val bg = barBackground(b, s)
    val threshold = with(LocalDensity.current) { s.swipeThreshold.dp.toPx() }
    val gestures = Modifier.pointerInput(s.swipeTabs, threshold) {
        var dx = 0f
        var dy = 0f
        detectDragGestures(
            onDragStart = { dx = 0f; dy = 0f },
            onDrag = { change, amount -> change.consume(); dx += amount.x; dy += amount.y },
            onDragEnd = {
                if (abs(dx) > abs(dy) && abs(dx) > threshold && s.swipeTabs) b.switchTab(if (dx < 0) 1 else -1)
                else if (dy < -threshold) runGesture(b, ui, Gesture.BAR_UP)
                else if (dy > threshold) runGesture(b, ui, Gesture.BAR_DOWN)
            },
        )
    }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { runGesture(b, ui, Gesture.BAR_DOUBLE_TAP) }) }

    val compact = height < BAR - 4.dp
    if (s.skin == Skin.GLASS) {
        Row(
            gestures.fillMaxWidth().height(height + BAR_PAD).padding(horizontal = 10.dp, vertical = BAR_PAD / 2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (compact) {
                Capsule(Modifier.weight(1f)) { CompactAddress(b, ui) }
            } else {
                if (s.left.isNotEmpty()) Capsule { s.left.forEach { Slot(b, ui, it) } }
                Capsule(Modifier.weight(1f)) { Address(b, ui, tab, glass = true) }
                if (s.right.isNotEmpty()) Capsule { s.right.forEach { Slot(b, ui, it) } }
            }
        }
    } else {
        Surface(color = bg, modifier = gestures.fillMaxWidth().height(height)) {
            Column {
                if (!s.barTop) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (compact) {
                        CompactAddress(b, ui)
                    } else {
                        s.left.forEach { Slot(b, ui, it) }
                        Box(Modifier.weight(1f).padding(horizontal = 4.dp)) { Address(b, ui, tab, glass = false) }
                        s.right.forEach { Slot(b, ui, it) }
                    }
                }
                if (s.barTop) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
fun Capsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier.height(48.dp).clip(RoundedCornerShape(50)).background(c.surface.copy(alpha = 0.86f))
            .border(1.dp, c.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun CompactAddress(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    Row(Modifier.fillMaxSize().clickable(onClickLabel = "show the toolbar") { b.scrollingDown = false }, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(40.dp))
        Text(
            tab.host.ifBlank { tab.title },
            Modifier.weight(1f),
            textAlign = TextAlign.Center,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Box(Modifier.size(48.dp, 40.dp).clickable(role = Role.Button) { ui.overlay = Overlay.MENU }, contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.MoreHoriz, "Menu", Modifier.size(20.dp))
        }
    }
}

@Composable
fun Address(b: Browser, ui: Ui, tab: Tab, glass: Boolean) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val inlineContext = BarItem.CONTEXT !in b.store.settings.left && BarItem.CONTEXT !in b.store.settings.right
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(shape)
            .background(if (glass) Color.Transparent else c.surfaceVariant)
            .clickable(onClickLabel = "edit the address") { ui.editing = true }
            .semantics { contentDescription = if (tab.isBlank) "Search or type an address" else "Address, ${tab.url}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when {
            tab.isBlank -> Icons.Outlined.Search
            tab.private -> Icons.Outlined.VisibilityOff
            tab.secure == false -> Icons.Outlined.LockOpen
            tab.blocked > 0 -> Icons.Outlined.Shield
            else -> Icons.Outlined.Lock
        }
        val counting = tab.blocked > 0 && !tab.isBlank && tab.secure != false && !tab.private
        val siteLabel = when {
            tab.private -> "Private tab, website settings"
            tab.secure == false -> "Not secure, website settings"
            counting -> "Website settings, ${tab.blocked} ads and trackers blocked"
            else -> "Website settings"
        }
        Box(
            Modifier.height(40.dp).widthIn(min = 48.dp).clickable(enabled = !tab.isBlank, role = Role.Button) { ui.overlay = Overlay.SITE }
                .semantics { contentDescription = siteLabel }.then(if (tab.isBlank) Modifier.clearAndSetSemantics {} else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (counting) {
                // count sits beside the shield in a tinted pill, a corner badge was too small to read
                Row(
                    Modifier.clearAndSetSemantics {}.padding(start = 8.dp, end = 4.dp).clip(RoundedCornerShape(50))
                        .background(c.primary.copy(alpha = 0.16f)).padding(start = 6.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.FilledShield, null, Modifier.size(15.dp), tint = c.primary)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        if (tab.blocked > 99) "99+" else tab.blocked.toString(),
                        fontSize = 12.sp, color = c.primary, fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Icon(icon, null, Modifier.size(18.dp), tint = if (tab.secure == false) c.error else c.onSurfaceVariant)
            }
        }
        // the tab's group, which is also its container
        tab.group?.takeIf { !tab.private }?.let { g -> b.store.groups.find { it.name == g } }?.let { g ->
            Box(Modifier.padding(end = 8.dp).size(10.dp).clip(CircleShape).background(Color(g.color)).semantics { contentDescription = "In group ${g.name}" })
        }
        Text(
            when {
                tab.isBlank -> "Search the web…"
                tab.reader -> "Reader: " + tab.host
                else -> tab.host.ifBlank { tab.url }
            },
            Modifier.weight(1f).clearAndSetSemantics {},
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 15.sp,
            color = if (tab.isBlank) c.onSurfaceVariant else c.onSurface,
        )
        if (tab.isBlank && b.activity.canVoiceSearch) BarButton(Icons.Outlined.Mic, "Voice search") { b.activity.voiceSearch() }
        if (inlineContext) ContextButton(b, ui, tab)
    }
}

@Composable
fun ContextButton(b: Browser, ui: Ui, tab: Tab) {
    val saved = b.store.saved.any { it.url == tab.url }
    val (icon, label) = when {
        tab.loading -> Icons.Outlined.Close to "Stop"
        tab.isBlank -> Icons.Outlined.Add to "Add shortcut"
        saved -> Icons.Outlined.Star to "Remove from saved"
        else -> Icons.Outlined.StarBorder to "Save"
    }
    BarButton(icon, label, tint = if (saved && !tab.loading) MaterialTheme.colorScheme.primary else null) {
        when {
            tab.loading -> tab.session?.stop()
            tab.isBlank -> ui.addShortcut = true
            else -> {
                b.toggleSaved(tab)
                b.message = if (saved) "Removed from saved" else "Saved"
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BarButton(icon: ImageVector, label: String, tint: Color? = null, onLong: (() -> Unit)? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.minimumInteractiveComponentSize().size(42.dp).clip(CircleShape)
            .combinedClickable(enabled = enabled, onLongClick = onLong, onClick = onClick, role = Role.Button),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = (tint ?: MaterialTheme.colorScheme.onSurface).copy(alpha = if (enabled) 1f else 0.35f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Slot(b: Browser, ui: Ui, item: BarItem) {
    val tab = b.active ?: return
    when (item) {
        BarItem.CONTEXT -> ContextButton(b, ui, tab)
        BarItem.TABS -> {
            val count = b.tabsIn(tab.private).size
            Box(
                Modifier.minimumInteractiveComponentSize().size(42.dp).clip(CircleShape).combinedClickable(
                    onLongClick = { runGesture(b, ui, Gesture.TABS_LONG) },
                    onLongClickLabel = b.store.settings.gestures[Gesture.TABS_LONG]?.label?.lowercase(),
                    onClick = { openTabs(b, ui) },
                    onClickLabel = "show tabs",
                    role = Role.Button,
                ).semantics { contentDescription = if (tab.private) "$count private tabs" else if (count == 1) "1 tab" else "$count tabs" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(22.dp).border(1.8.dp, if (tab.private) PrivateTint else MaterialTheme.colorScheme.onSurface, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (count > 99) ":D" else count.toString(), Modifier.clearAndSetSemantics {}, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        BarItem.MENU -> BarButton(Icons.Outlined.MoreHoriz, "Menu", onLong = { runGesture(b, ui, Gesture.MENU_LONG) }) { ui.overlay = Overlay.MENU }
        BarItem.BACK -> BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", enabled = tab.canBack, onLong = { ui.overlay = Overlay.HISTORY }) { b.goBack(tab) }
        BarItem.FORWARD -> BarButton(Icons.AutoMirrored.Outlined.ArrowForward, "Forward", enabled = tab.canForward, onLong = { ui.overlay = Overlay.HISTORY }) { b.goForward(tab) }
        BarItem.RELOAD -> BarButton(Icons.Outlined.Refresh, "Reload") { b.reload(tab) }
        BarItem.SHARE -> BarButton(Icons.Outlined.Share, "Share", enabled = !tab.isBlank) { b.share(tab) }
        BarItem.HOME -> BarButton(Icons.Outlined.Add, "New tab") { b.newTab(private = tab.private) }
        BarItem.PRIVATE -> BarButton(Icons.Outlined.VisibilityOff, "Private tab") { b.newTab(private = true) }
        BarItem.BURN -> BarButton(Icons.Outlined.LocalFireDepartment, "Burn") { b.burn() }
    }
}

fun openTabs(b: Browser, ui: Ui) {
    b.captureThumb()
    val tab = b.active
    ui.tabsPage = if (tab?.private == true) 2 else 3
    ui.overlay = Overlay.TABS
}

fun runGesture(b: Browser, ui: Ui, g: Gesture) {
    val tab = b.active
    when (b.store.settings.gestures[g] ?: g.default) {
        GestureAction.NONE -> {}
        GestureAction.TABS -> openTabs(b, ui)
        GestureAction.NEW_TAB -> b.newTab(private = false)
        GestureAction.NEW_PRIVATE -> b.newTab(private = true)
        GestureAction.RELOAD -> tab?.let { b.reload(it) }
        GestureAction.CLOSE_TAB -> tab?.let { b.close(it) }
        GestureAction.MENU -> ui.overlay = Overlay.MENU
        GestureAction.SAVED -> { ui.tabsPage = 1; ui.overlay = Overlay.TABS }
    }
}

// ---- find ---------------------------------------------------------------------

@Composable
fun FindBar(b: Browser, ui: Ui) {
    val tab = b.active ?: return
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun find(text: String?, back: Boolean = false) {
        val finder = tab.session?.finder ?: return
        finder.displayFlags = org.mozilla.geckoview.GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        finder.find(text, if (back) org.mozilla.geckoview.GeckoSession.FINDER_FIND_BACKWARDS else 0).accept { r ->
            if (ui.finding && b.active === tab && (text == null || text == ui.findText)) {
                ui.findCount = if (r == null || !r.found) "0/0" else "${r.current}/${r.total}"
            }
        }
    }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().height(BAR)) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlainField(
                ui.findText,
                { ui.findText = it; if (it.isNotEmpty()) find(it) else { tab.session?.finder?.clear(); ui.findCount = "" } },
                "Find in page",
                Modifier.weight(1f).focusRequester(focus),
                onGo = { find(null) },
            )
            Text(
                ui.findCount, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = ui.findCount.split("/").let { if (it.size == 2) "match ${it[0]} of ${it[1]}" else "" }
                },
            )
            BarButton(Icons.Outlined.KeyboardArrowUp, "Previous") { find(null, back = true) }
            BarButton(Icons.Outlined.KeyboardArrowDown, "Next") { find(null) }
            BarButton(Icons.Outlined.Close, "Close find") { ui.closeFind(tab) }
        }
    }
}

// asks the keyboard not to learn from or remember what's typed while on() is true, the same flag chrome and
// firefox set in private tabs. on() must read snapshot state: a field can stay focused while it flips, say the
// active tab changes under the find bar, so the keyboard is restarted with the new flag rather than keeping the old one.
// dialogs and sheets inherit this through composition locals, and nested uses add up, any one of them turns it on
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NoKeyboardLearning(on: () -> Boolean, content: @Composable () -> Unit) {
    val current by rememberUpdatedState(on)
    androidx.compose.ui.platform.InterceptPlatformTextInput(
        interceptor = { request, next ->
            val quiet = object : androidx.compose.ui.platform.PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: android.view.inputmethod.EditorInfo) =
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = outAttributes.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
            }
            // each new startInputMethod cancels the last and restarts input, so the keyboard reads fresh EditorInfo
            snapshotFlow { current() }.collectLatest { private -> next.startInputMethod(if (private) quiet else request) }
            awaitCancellation()
        },
        content = content,
    )
}

@Composable
fun PlainField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    onGo: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        modifier = modifier.semantics { contentDescription = hint }.clip(RoundedCornerShape(20.dp)).background(c.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(hint, Modifier.clearAndSetSemantics {}, color = c.onSurfaceVariant)
                inner()
            }
        },
    )
}

// ---- new tab --------------------------------------------------------------------

@Composable
fun NewTabPage(b: Browser, ui: Ui, bottomPad: Dp) {
    val store = b.store
    val tab = b.active ?: return
    var editing by remember { mutableStateOf<Int?>(null) }
    // every fresh new tab, including the one that replaces a closed last tab, eases in. under 300ms, ease-out,
    // opacity and a small scale only, and skipped when the system turns animations off
    val appear = remember(tab.id) { Animatable(if (b.activity.reduceMotion) 1f else 0f) }
    LaunchedEffect(tab.id) { appear.animateTo(1f, tween(220, easing = androidx.compose.animation.core.LinearOutSlowInEasing)) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .graphicsLayer { alpha = appear.value; val k = 0.96f + 0.04f * appear.value; scaleX = k; scaleY = k }
            .padding(bottom = bottomPad + 8.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        Spacer(Modifier.weight(1f))
        if (tab.private) {
            // no weight, so on a short screen the grid gives way and this stays readable
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.VisibilityOff, null, Modifier.size(40.dp), tint = PrivateTint)
                Spacer(Modifier.height(12.dp))
                Text("Private tab", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(
                    "No history, cookies or site data are kept after you close it.",
                    Modifier.padding(horizontal = 40.dp, vertical = 6.dp),
                    textAlign = TextAlign.Center, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.weight(1f))
        }
        if (store.settings.mostVisited && !tab.private) {
            val top by remember {
                derivedStateOf {
                    store.history.groupBy { hostOf(it.url) }.filterKeys { it.isNotBlank() }
                        .entries.sortedByDescending { it.value.size }.take(8).map { it.value.first() }
                }
            }
            if (top.isNotEmpty()) {
                Text("Most visited", Modifier.padding(start = 20.dp, bottom = 4.dp).semantics { heading() }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(top) { l ->
                        Surface(
                            onClick = { b.load(tab, l.url) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) { Text(hostOf(l.url), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 13.sp) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        ShortcutGrid(b, ui, tab) { editing = it }
    }
    editing?.let { i -> ShortcutEditDialog(b, i) { editing = null } }
}

// a shortcut picked up from the grid. pos is its top left corner in the grid, at is the place it would drop into
private class HeldTile(val link: Link, val size: IntSize, pos: Offset, at: Int) {
    var pos by mutableStateOf(pos)
    var at by mutableIntStateOf(at)
    var lift by mutableFloatStateOf(0f)
    var settling by mutableStateOf(false)
    var moved = false
}

private fun MutableList<Link>.moveTo(url: String, at: Int) {
    val from = indexOfFirst { it.url == url }
    if (from >= 0) add(at.coerceIn(0, lastIndex), removeAt(from))
}

private val TILE = RoundedCornerShape(14.dp)

// tap opens, hold and drag reorders, hold and let go edits. the saved order only changes on the drop, so a cancelled
// drag has nothing to undo
@Composable
private fun ShortcutGrid(b: Browser, ui: Ui, tab: Tab, edit: (Int) -> Unit) {
    val shortcuts = b.store.shortcuts
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val grid = rememberLazyGridState()
    var held by remember(tab.id) { mutableStateOf<HeldTile?>(null) }

    // the grid otherwise scrolls along with whichever tile was first on screen when that one changes place
    fun stay() = grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
    fun place(h: HeldTile, at: Int) {
        if (h.at == at) return
        h.at = at
        stay()
    }
    // the place nearest the held tile's middle. the places themselves never move, so it can't flicker between two
    fun aim(h: HeldTile) {
        val middle = h.pos + Offset(h.size.width / 2f, h.size.height / 2f)
        grid.layoutInfo.visibleItemsInfo.filter { it.index < shortcuts.size }
            .minByOrNull { (it.offset.toOffset() + Offset(it.size.width / 2f, it.size.height / 2f) - middle).getDistanceSquared() }
            ?.let { place(h, it.index) }
    }
    fun letGo(h: HeldTile, dropped: Boolean) {
        val from = shortcuts.indexOfFirst { it.url == h.link.url }
        if (from < 0 || !h.moved) {
            held = null
            if (from >= 0 && dropped) edit(from)
            return
        }
        if (!dropped) place(h, from)
        else if (h.at != from) {
            shortcuts.moveTo(h.link.url, h.at)
            b.store.save()
        }
        h.settling = true
    }

    LaunchedEffect(held, held?.settling) {
        val h = held ?: return@LaunchedEffect
        if (h.settling) {
            val from = h.pos
            val lift = h.lift
            animate(0f, 1f, animationSpec = tween(160)) { k, _ ->
                val slot = grid.layoutInfo.visibleItemsInfo.find { it.index == h.at }
                if (slot != null) h.pos = lerp(from, slot.offset.toOffset(), k)
                h.lift = lift * (1 - k)
            }
            held = null
            return@LaunchedEffect
        }
        launch { animate(0f, 1f, animationSpec = tween(120)) { k, _ -> h.lift = k } }
        // past the top or bottom edge the grid scrolls, faster the further out the tile is
        val top = with(density) { 900.dp.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            val below = h.pos.y + h.size.height - grid.layoutInfo.viewportSize.height
            val over = if (h.pos.y < 0) h.pos.y else below.coerceAtLeast(0f)
            if (!h.moved || over == 0f) continue
            if (grid.dispatchRawDelta((over / h.size.height).coerceIn(-1f, 1f) * top * seconds) != 0f) {
                aim(h)
                stay()
            }
        }
    }

    // the drag is read here rather than on a tile, which the grid can drop while it scrolls
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).pointerInput(tab.id) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if ((press.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                val slot = grid.layoutInfo.visibleItemsInfo.find {
                    down.position.x.toInt() - it.offset.x in 0 until it.size.width && down.position.y.toInt() - it.offset.y in 0 until it.size.height
                } ?: return@awaitEachGesture
                val link = shortcuts.getOrNull(slot.index) ?: return@awaitEachGesture
                val start = slot.offset.toOffset()
                val h = HeldTile(link, slot.size, start, slot.index)
                held = h
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                var dropped = false
                try {
                    while (true) {
                        // ahead of the tile and the grid, so neither a tap nor a scroll starts under the drag
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val finger = event.changes.find { it.id == press.id } ?: break
                        // a cancelled gesture arrives as a release someone already used
                        if (finger.isConsumed) break
                        event.changes.forEach { it.consume() }
                        if (!finger.pressed) {
                            dropped = true
                            break
                        }
                        val by = finger.position - press.position
                        if (by.getDistance() > viewConfiguration.touchSlop) h.moved = true
                        h.pos = start + by
                        if (h.moved) aim(h)
                    }
                } finally {
                    letGo(h, dropped)
                }
            }
        },
    ) {
        val tiles = held?.let { h -> shortcuts.toMutableList().apply { moveTo(h.link.url, h.at) } } ?: shortcuts
        // unlimited tiles, the grid scrolls once it passes three rows. each is an icon, five 6dp gaps and a label, which
        // grows with the font size. rounded piece by piece like the layout does, so the third row isn't cut short
        val label = rememberTextMeasurer().measure("Add", MaterialTheme.typography.bodySmall).size.height
        val rows = with(density) { ((52.dp.roundToPx() + 6.dp.roundToPx() * 5 + label) * 3).toDp() }
        LazyVerticalGrid(columns = GridCells.Fixed(4), modifier = Modifier.fillMaxWidth().heightIn(max = rows), state = grid) {
            itemsIndexed(tiles, key = { _, l -> l.url }) { i, l ->
                fun move(to: Int): Boolean {
                    shortcuts.moveTo(l.url, to)
                    b.store.save()
                    return true
                }
                // leaves a gap here and is drawn on top instead, where the grid can't clip it. the gap doesn't slide, so
                // it's already in place when the tile lands
                val lifted = held?.link?.url == l.url
                ShortcutTile(
                    l,
                    Modifier.animateItem(fadeInSpec = null, placementSpec = if (lifted) null else tween(180), fadeOutSpec = null)
                        .graphicsLayer { alpha = if (lifted) 0f else 1f }
                        .padding(6.dp).clip(TILE)
                        .clickable(role = Role.Button) { b.load(tab, l.url) }
                        .semantics {
                            onLongClick("edit shortcut") { edit(i); true }
                            customActions = buildList {
                                add(CustomAccessibilityAction("Edit shortcut") { edit(i); true })
                                if (i > 0) add(CustomAccessibilityAction("Move earlier") { move(i - 1) })
                                if (i < tiles.lastIndex) add(CustomAccessibilityAction("Move later") { move(i + 1) })
                            }
                        }
                        .padding(vertical = 6.dp),
                )
            }
            item {
                Column(
                    Modifier.padding(6.dp).clip(TILE).clickable(role = Role.Button) { ui.addShortcut = true }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).border(1.5.dp, c.outline, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Add, null) }
                    Spacer(Modifier.height(6.dp))
                    Text("Add", Modifier.semantics { contentDescription = "Add shortcut" }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        held?.let { h ->
            ShortcutTile(
                h.link,
                Modifier.align(AbsoluteAlignment.TopLeft).clearAndSetSemantics {}
                    .size(with(density) { h.size.width.toDp() }, with(density) { h.size.height.toDp() })
                    .graphicsLayer {
                        translationX = h.pos.x
                        translationY = h.pos.y
                        scaleX = 1 + 0.08f * h.lift
                        scaleY = scaleX
                    }
                    .padding(6.dp)
                    .graphicsLayer { shadowElevation = 6.dp.toPx() * h.lift; shape = TILE; clip = true }
                    .drawBehind { drawRect(c.surfaceContainerHigh, alpha = h.lift) }
                    .padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ShortcutTile(l: Link, modifier: Modifier) {
    val name = l.title.ifBlank { hostOf(l.url) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Monogram(name, hostOf(l.url), 52.dp)
        Spacer(Modifier.height(6.dp))
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Monogram(label: String, host: String, size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3.2f)).background(siteColor(host)).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(label.trim().take(1).uppercase(), color = Color.White, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---- address editing --------------------------------------------------------------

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
    val ask = typed && q.isNotEmpty() && b.resolve(q) == store.searchUrl(q)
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
private fun hasCopiedLink(ctx: android.content.Context): Boolean {
    val desc = ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClipDescription ?: return false
    if (desc.hasMimeType(android.content.ClipDescription.MIMETYPE_TEXT_URILIST)) return true
    if (android.os.Build.VERSION.SDK_INT < 31 || !desc.hasMimeType(android.content.ClipDescription.MIMETYPE_TEXT_PLAIN)) return false
    return desc.classificationStatus == android.content.ClipDescription.CLASSIFICATION_COMPLETE &&
        desc.getConfidenceScore(android.view.textclassifier.TextClassifier.TYPE_URL) >= 0.5f
}

private fun copiedText(ctx: android.content.Context): String? =
    ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

// the same page reached with different tracking parameters counts once. titles differ between shortcuts and
// history, so they're not part of the key
private val TRACKING = Regex("^(utm_.*|fbclid|gclid|dclid|msclkid|mc_eid|igshid|ref|ref_src|si|ved|ei|sca_esv|oq|gs_lp|sclient|source|sourceid|client)$")

private fun suggestionKey(url: String): String {
    val u = android.net.Uri.parse(url)
    val query = runCatching { u.queryParameterNames }.getOrDefault(emptySet<String>())
        .filterNot { TRACKING.matches(it.lowercase()) }.sorted()
        .joinToString("&") { "$it=${u.getQueryParameter(it)}" }
    return (u.host.orEmpty().removePrefix("www.") + u.path.orEmpty().trimEnd('/') + "?" + query).lowercase()
}

// stricter for open tabs, where a row that's folded away is a tab you can't reach: two ports on a home server or two
// views of a web app are different tabs
private fun tabKey(url: String): String {
    val u = android.net.Uri.parse(url)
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
    val host = androidx.compose.ui.platform.LocalView.current
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            var typed = false
            // paste, undo and redo bring text back that wasn't just typed
            var fromMenu = false
            object : android.widget.EditText(ctx) {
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
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or
                    (if (private) android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                // a single line field cuts text at 5000 characters otherwise, and some addresses are longer
                filters = emptyArray()
                setText(value)
                // everything selected but with the moving end at the start, so a long address opens on its domain
                setSelection(length(), 0)
                addTextChangedListener(object : android.text.TextWatcher {
                    var was = ""
                    var whole = false
                    var added = false
                    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                        was = s.toString()
                        whole = count == s.length
                        added = after > 0
                    }
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable) {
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
                    if (event == null || event.action == android.view.KeyEvent.ACTION_DOWN) submit(v.text.toString())
                    true
                }
                post {
                    requestFocus()
                    context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(this, 0)
                }
            }
        },
        update = { v ->
            if (v.text.toString() != value) v.setText(value)
            v.setTextColor(c.onSurface.toArgb())
            v.setHintTextColor(c.onSurfaceVariant.toArgb())
            v.highlightColor = c.primary.copy(alpha = 0.4f).toArgb()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                listOf(v.textCursorDrawable, v.textSelectHandle, v.textSelectHandleLeft, v.textSelectHandleRight)
                    .forEach { it?.setTint(c.primary.toArgb()) }
            }
        },
        onRelease = { v ->
            // the field is already detached here and has no window of its own to name
            v.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(host.windowToken, 0)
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

// ---- menu ---------------------------------------------------------------------------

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
                            if (tab.translated) b.translate(tab) else ui.translatePicker = true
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
            b.activity.startActivity(android.content.Intent(a).apply {
                if (a.contains("CREDENTIAL")) data = android.net.Uri.parse("package:${b.activity.packageName}")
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
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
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
