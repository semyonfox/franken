package ie.semyon.franken

import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ChromeReaderMode
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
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
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import kotlin.math.abs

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
}

val BAR = 56.dp
val BAR_COMPACT = 34.dp
// vertical padding around the glass bar, part of what covers the page. the classic bar has none
val BAR_PAD = 8.dp

@Composable
fun FrankenRoot(b: Browser) {
    val s = b.store.settings
    FrankenTheme(s.theme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            NoKeyboardLearning({ b.active?.private == true }) {
                if (s.engine == null) FirstRun(b) else BrowserScreen(b)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(b: Browser) {
    val ui = b.ui
    val s = b.store.settings
    val tab = b.active
    val locked = tab != null && tab.private && s.lockPrivate && !b.activity.privateUnlocked
    // a top bar that shrinks would resize the page every frame, so only the bottom bar goes compact
    val compact = b.scrollingDown && !ui.editing && !ui.finding && tab?.isBlank == false && !s.barTop
    // read only where it's drawn, so the animation doesn't recompose the whole screen every frame
    val barH = animateDpAsState(if (compact) BAR_COMPACT else BAR, label = "bar")
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val pad = if (s.skin == Skin.GLASS) BAR_PAD else 0.dp

    BackHandler(enabled = true) {
        when {
            ui.overlay != Overlay.NONE -> ui.overlay = Overlay.NONE
            ui.editing -> ui.editing = false
            ui.finding -> { ui.finding = false; ui.findText = ""; ui.findCount = ""; tab?.session?.finder?.clear() }
            b.fullscreen -> tab?.session?.exitFullScreen()
            tab?.canBack == true -> tab.session?.goBack()
            tab != null && tab.fromApp -> { b.close(tab); b.activity.moveTaskToBack(true) }
            tab != null && !tab.isBlank && b.tabsIn(tab.private).size > 1 -> b.close(tab)
            else -> b.activity.moveTaskToBack(true)
        }
    }

    // apply the brightness extra to the window
    LaunchedEffect(ui.brightness) {
        val w = b.activity.window
        w.attributes = w.attributes.apply { screenBrightness = if (ui.brightness >= 100) -1f else ui.brightness / 100f }
    }

    // a full screen overlay hides everything under it, so screen readers shouldn't walk into the page or its bar
    val covered = ui.overlay == Overlay.TABS || ui.overlay == Overlay.SETTINGS || ui.editing
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
            if (!b.fullscreen) Spacer(Modifier.statusBarsPadding())
            if (s.barTop && !b.fullscreen) BarHost(b, ui, barH)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // edge-to-edge means android no longer resizes the window for the keyboard, so the page shrinks
                // itself (gecko then scrolls the focused field into view) and the bottom bar steps aside.
                // the animation target, not the animated inset, so the page resizes once rather than every frame
                val imeTarget = WindowInsets.imeAnimationTarget.getBottom(density)
                val keyboard = imeTarget > 0 && !ui.editing && !ui.finding
                val barArea = !s.barTop && !b.fullscreen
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
                if (tab != null && tab.isBlank) NewTabPage(b, ui, bottomPad = if (s.barTop) 0.dp else BAR + pad + navBottom)
                if (tab != null) {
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
                        ReadAloudBar(b)
                        Toasts(b)
                        BarHost(b, ui, barH)
                        Spacer(Modifier.height(navBottom).fillMaxWidth().background(barBackground(b, s)))
                    }
                }
                if (s.barTop) Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { ReadAloudBar(b); Toasts(b) }
            }
        }

        val cover = ui.overlay == Overlay.TABS || ui.overlay == Overlay.SETTINGS
        LaunchedEffect(cover) {
            // after the switcher's thumbnail has been captured and its entrance has run
            if (cover) delay(400)
            b.covered = cover
        }
        if (locked) PrivateLock(b, visible = ui.overlay == Overlay.NONE)
        if (ui.editing) EditAddress(b, ui)
        if (ui.overlay == Overlay.MENU) MenuPopover(b, ui)
        if (ui.overlay == Overlay.TABS) TabsScreen(b, ui)
        if (ui.overlay == Overlay.SETTINGS) SettingsScreen(b, ui)
        if (ui.overlay == Overlay.SITE) SiteSheet(b, ui)
        if (ui.overlay == Overlay.ADD_TO) AddToSheet(b, ui)
        if (ui.overlay == Overlay.HISTORY) HistorySheet(b, ui)
        if (b.popupSession != null) ExtensionPopup(b)
        if (ui.addShortcut) AddShortcutDialog(b) { ui.addShortcut = false }
        Dialogs(b)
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

// ---- the bar ------------------------------------------------------------------

@Composable
fun BarHost(b: Browser, ui: Ui, heightState: State<Dp>) {
    val height = heightState.value
    val s = b.store.settings
    val tab = b.active ?: return
    if (ui.finding) return FindBar(b, ui)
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
        BarItem.BACK -> BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", enabled = tab.canBack, onLong = { ui.overlay = Overlay.HISTORY }) { tab.session?.goBack() }
        BarItem.FORWARD -> BarButton(Icons.AutoMirrored.Outlined.ArrowForward, "Forward", enabled = tab.canForward, onLong = { ui.overlay = Overlay.HISTORY }) { tab.session?.goForward() }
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
            ui.findCount = if (r == null || !r.found) "0/0" else "${r.current}/${r.total}"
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
            BarButton(Icons.Outlined.Close, "Close find") { ui.finding = false; ui.findText = ""; ui.findCount = ""; tab.session?.finder?.clear() }
        }
    }
}

// asks the keyboard not to learn from or remember what's typed while on() is true, the same flag chrome and
// firefox set in private tabs. on() is read when a field takes focus, so it follows whichever tab is active then
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NoKeyboardLearning(on: () -> Boolean, content: @Composable () -> Unit) {
    val current by rememberUpdatedState(on)
    androidx.compose.ui.platform.InterceptPlatformTextInput(
        interceptor = { request, next ->
            if (!current()) next.startInputMethod(request)
            else next.startInputMethod(object : androidx.compose.ui.platform.PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: android.view.inputmethod.EditorInfo) =
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = outAttributes.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
            })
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

@OptIn(ExperimentalFoundationApi::class)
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
        if (tab.private) {
            Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.VisibilityOff, null, Modifier.size(40.dp), tint = PrivateTint)
                Spacer(Modifier.height(12.dp))
                Text("Private tab", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(
                    "No history, cookies or site data are kept after you close it.",
                    Modifier.padding(horizontal = 40.dp, vertical = 6.dp),
                    textAlign = TextAlign.Center, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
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
        // unlimited tiles, the grid scrolls once it passes three rows
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(horizontal = 12.dp),
            reverseLayout = false,
        ) {
            itemsIndexed(store.shortcuts, key = { _, l -> l.url }) { i, l ->
                Column(
                    Modifier.padding(6.dp).clip(RoundedCornerShape(14.dp))
                        .combinedClickable(
                            onClick = { b.load(tab, l.url) }, onLongClick = { editing = i }, onLongClickLabel = "edit shortcut", role = Role.Button,
                        )
                        .semantics { customActions = listOf(CustomAccessibilityAction("Edit shortcut") { editing = i; true }) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Monogram(l.title.ifBlank { hostOf(l.url) }, hostOf(l.url), 52.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(l.title.ifBlank { hostOf(l.url) }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            item {
                Column(
                    Modifier.padding(6.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { ui.addShortcut = true }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Add, null) }
                    Spacer(Modifier.height(6.dp))
                    Text("Add", Modifier.semantics { contentDescription = "Add shortcut" }, fontSize = 12.sp)
                }
            }
        }
    }
    editing?.let { i -> ShortcutEditDialog(b, i) { editing = null } }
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
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val q = value.text.trim()
    val copiedLink = remember { hasCopiedLink(b.activity) }
    val suggestions = remember(q) {
        if (q.isEmpty()) {
            // recent sites, one row each, so a run of searches doesn't fill the list with the same page
            store.history.asSequence().distinctBy { hostOf(it.url) }.take(6).toList()
        } else {
            // lazy, so a long history stops being scanned once eight matches are found
            (store.shortcuts.asSequence() + store.saved.asSequence() + store.history.asSequence())
                .filter { it.url.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
                .distinctBy { suggestionKey(it) }.take(8).toList()
        }
    }
    // optimistic: once typing settles, open the connection to whatever enter would load, so the
    // dns, tcp and tls handshakes are done before the tap. gecko ignores repeats for a host it's already connected to
    LaunchedEffect(q) {
        if (q.length < 3) return@LaunchedEffect
        delay(250)
        b.preconnect(suggestions.firstOrNull { it.url.contains(q, ignoreCase = true) }?.url ?: q)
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
        if (store.settings.barTop) EditRow(value, { value = it }, focus, ::go, mic) { ui.editing = false }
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
                    else SuggestionRow(Icons.Outlined.Search, "Search for “$q”", store.engineLabel) { go(q) }
                }
            }
            items(suggestions) { l ->
                SuggestionRow(Icons.Outlined.History, l.title.ifBlank { hostOf(l.url) }, l.url.removePrefix("https://").removePrefix("www.")) { go(l.url) }
            }
        }
        if (!store.settings.barTop) EditRow(value, { value = it }, focus, ::go, mic) { ui.editing = false }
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

private fun suggestionKey(l: Link): String {
    val u = android.net.Uri.parse(l.url)
    val query = runCatching { u.queryParameterNames }.getOrDefault(emptySet<String>())
        .filterNot { TRACKING.matches(it.lowercase()) }.sorted()
        .joinToString("&") { "$it=${u.getQueryParameter(it)}" }
    return (u.host.orEmpty().removePrefix("www.") + u.path.orEmpty().trimEnd('/') + "?" + query).lowercase()
}

@Composable
fun EditRow(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, focus: FocusRequester, go: (String) -> Unit, mic: (() -> Unit)?, cancel: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { cancel() }
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { go(value.text) }),
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search or type an address" }
                .clip(RoundedCornerShape(20.dp)).background(c.surfaceVariant).padding(horizontal = 16.dp, vertical = 11.dp),
            decorationBox = { inner ->
                Box {
                    if (value.text.isEmpty()) Text("Search or type an address", Modifier.clearAndSetSemantics {}, color = c.onSurfaceVariant)
                    inner()
                }
            },
        )
        if (value.text.isNotEmpty()) BarButton(Icons.Outlined.Close, "Clear") { onChange(TextFieldValue("")) }
        else if (mic != null) BarButton(Icons.Outlined.Mic, "Voice search") { mic() }
    }
}

@Composable
fun SuggestionRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
    val s = b.store.settings
    val on = s.menuOn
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
                        Toggle(Icons.Outlined.DarkMode, "Dark", tab.host in b.store.darkSites, enabled = page) { b.toggleDark(tab) }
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
                        Toggle(Icons.Outlined.Translate, "Translate", tab.translated, enabled = page) { b.translate(tab); close() }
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
                if (MenuItem.ADD_TO in on) MenuRow(Icons.Outlined.Bookmarks, "Add page to…", enabled = page) { ui.overlay = Overlay.ADD_TO }
                if (MenuItem.FIND in on) MenuRow(Icons.Outlined.Search, "Find in page", enabled = page) { close(); ui.finding = true }
                if (MenuItem.READ_ALOUD in on) MenuRow(Icons.Outlined.RecordVoiceOver, "Read aloud", enabled = page) { close(); b.readAloud(tab) }
                if (MenuItem.SHARE in on) MenuRow(Icons.Outlined.Share, "Share", enabled = page) { close(); b.share(tab) }
                if (MenuItem.SITE in on) MenuRow(Icons.Outlined.Tune, "Website settings", enabled = page) { ui.overlay = Overlay.SITE }
                if (MenuItem.PDF in on) MenuRow(Icons.Outlined.PictureAsPdf, "Save as PDF", enabled = page) { close(); b.savePdf(tab) }
                if (MenuItem.PASSWORDS in on) MenuRow(Icons.Outlined.Password, "Passwords") { close(); openPasswords(b) }
                if (MenuItem.DOWNLOADS in on) MenuRow(Icons.Outlined.Download, "Downloads") { ui.settingsPage = "downloads"; ui.overlay = Overlay.SETTINGS }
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
fun MenuRow(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.35f
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        Spacer(Modifier.width(16.dp))
        Text(label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
    }
}
