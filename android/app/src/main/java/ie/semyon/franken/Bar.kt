package ie.semyon.franken

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Shield as FilledShield
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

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
