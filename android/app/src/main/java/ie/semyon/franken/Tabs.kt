package ie.semyon.franken

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs

private val PAGES = listOf("Closed", "Saved", "Private", "Tabs")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabsScreen(b: Browser, ui: Ui) {
    val s = b.store.settings
    val pager = rememberPagerState(initialPage = ui.tabsPage) { PAGES.size }
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf(false) }
    val selecting = remember { mutableStateListOf<Long>() }
    var selectMode by remember { mutableStateOf(false) }
    // null while search is closed, so nothing is filtered until it opens
    var query by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = selectMode) { selectMode = false }
    BackHandler(enabled = query != null) { query = null }
    LaunchedEffect(pager.currentPage) { ui.tabsPage = pager.currentPage; selectMode = false; selecting.clear(); query = null }
    fun close() { ui.overlay = Overlay.NONE }
    fun open(t: Tab) { b.select(t); close() }
    val privatePage = pager.currentPage == 2
    val locked = privatePage && s.lockPrivate && !b.activity.privateUnlocked
    DisposableEffect(privatePage) {
        b.activity.privateListShown = privatePage
        onDispose { b.activity.privateListShown = false }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val q = query
            if (q != null) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                NoKeyboardLearning({ privatePage }) {
                    PlainField(q, { query = it }, if (privatePage) "Search private tabs" else "Search tabs", Modifier.weight(1f).focusRequester(focus))
                }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { query = null }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Close, "Close search")
                }
            } else {
                Text(PAGES[pager.currentPage], style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                if (pager.currentPage >= 2 && !locked && !selectMode) {
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { query = "" }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Search, "Search tabs")
                    }
                }
            }
            if (selectMode) {
                val n = selecting.size
                // polite so the running count is read after the card's own checked or unchecked
                TextButton(modifier = Modifier.semantics {
                    contentDescription = "Close $n selected ${if (n == 1) "tab" else "tabs"}"
                    liveRegion = LiveRegionMode.Polite
                }, enabled = selecting.isNotEmpty(), onClick = {
                    b.closeMany(b.store.tabs.filter { it.id in selecting })
                    selectMode = false; selecting.clear()
                }) { Text("Close ${selecting.size}") }
                TextButton(modifier = Modifier.semantics { contentDescription = "Move selected tabs to saved" }, onClick = {
                    b.store.tabs.filter { it.id in selecting }.forEach { b.moveToSaved(it) }
                    selectMode = false; selecting.clear()
                }) { Text("Save") }
            }
            TextButton(onClick = { close() }) { Text("Done") }
        }

        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f),
            // by default cards swipe to close and the context row switches pages, the setting flips them
            userScrollEnabled = s.swapSwipe,
            beyondViewportPageCount = 0,
        ) { page ->
            when (page) {
                0 -> ClosedList(b) { close() }
                1 -> SavedList(b) { close() }
                else -> {
                    val private = page == 2
                    if (private && s.lockPrivate && !b.activity.privateUnlocked) {
                        LockedCard(b)
                    } else {
                        val q = query
                        // the pager composes neighbours mid-swipe, only the page the search belongs to filters
                        if (q != null && q.isNotBlank() && page == pager.currentPage) TabSearchResults(b, private, q.trim(), ::open)
                        else TabCards(b, private, selectMode, selecting, ::open)
                    }
                }
            }
        }

        // pinned tabs as big chips above the context row
        val pinned = b.store.tabs.filter { it.pinned && it.private == privatePage }
        if (pager.currentPage >= 2 && pinned.isNotEmpty() && !locked) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pinned, key = { it.id }) { t ->
                    val title = t.title.ifBlank { t.host.ifBlank { "New tab" } }
                    Surface(
                        onClick = { open(t) },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = listOfNotNull("Pinned tab", title, t.host.takeIf { it.isNotBlank() && it != title }, if (b.active === t) "current tab" else null).joinToString(", ")
                            selected = b.active === t
                            customActions = listOf(
                                CustomAccessibilityAction("Unpin") { t.pinned = false; b.store.save(); true },
                                CustomAccessibilityAction("Close tab") { b.close(t); true },
                            )
                        },
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Monogram(t.title.ifBlank { t.host }, t.host, 22.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(t.title.ifBlank { t.host }.take(18), fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // the switcher covers the browser screen, so close-tab undo has to show here too
        Toasts(b)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ContextRow(
                pager.currentPage,
                counts = listOf(b.store.closed.size, b.store.saved.size, b.tabsIn(true).size, b.tabsIn(false).size),
                swipeable = !s.swapSwipe,
                modifier = Modifier.weight(1f),
            ) { scope.launch { pager.animateScrollToPage(it) } }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (privatePage) PrivateTint else MaterialTheme.colorScheme.primary)
                    .clickable(role = Role.Button) { b.newTab(private = privatePage); close() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, if (privatePage) "New private tab" else "New tab", tint = if (privatePage) Color.White else MaterialTheme.colorScheme.onPrimary) }
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { options = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.MoreHoriz, "Tab options")
            }
        }
    }

    if (options) {
        TabOptionsSheet(b, pager.currentPage, onSelect = { selectMode = true; options = false }) { options = false }
    }
}

@Composable
fun ContextRow(page: Int, counts: List<Int>, swipeable: Boolean, modifier: Modifier, go: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    var drag by remember { mutableStateOf(0f) }
    Row(
        modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.surfaceVariant).padding(4.dp)
            .pointerInput(swipeable, page) {
                if (!swipeable) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onHorizontalDrag = { ch, d -> ch.consume(); drag += d },
                    onDragEnd = {
                        if (abs(drag) > 60) go((page + if (drag < 0) 1 else -1).coerceIn(0, PAGES.lastIndex))
                    },
                )
            }
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PAGES.forEachIndexed { i, label ->
            val selected = i == page
            Box(
                Modifier.weight(if (i == 3) 1.25f else 1f).height(40.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (selected) (if (i == 2) PrivateTint else c.surface) else Color.Transparent)
                    // 40dp tall inside the 48dp pill, compose stretches the hit area to 48
                    .selectable(selected = selected, role = Role.Tab) { go(i) }
                    .clearAndSetSemantics { contentDescription = if (i == 3) "$label, ${counts[3]} open" else label },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (i == 3) "$label ${counts[3]}" else label,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected && i == 2) Color.White else c.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
// no automatic prompt here: the pager composes this page off-screen next to the normal tabs, so it would
// ask for the password every time the switcher opens
fun LockedCard(b: Browser) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = PrivateTint)
        Spacer(Modifier.height(12.dp))
        Text("Private tabs are locked", Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Button(onClick = { b.activity.unlockPrivate() }) { Text("Unlock") }
    }
}

@Composable
fun PrivateLock(b: Browser, visible: Boolean) {
    Column(
        // eats taps so they don't reach the page behind, without the full-screen unlabelled button clickable would expose
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) { detectTapGestures {} },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // only prompt when the lock is what's on screen, not while the switcher covers it. the widget asks again when
        // a cancelled prompt left the lock up
        LaunchedEffect(visible, b.activity.privateSearchRequest) { if (visible) b.activity.unlockPrivate() }
        Icon(Icons.Outlined.Lock, null, Modifier.size(44.dp), tint = PrivateTint)
        Spacer(Modifier.height(12.dp))
        Text("Private tabs are locked", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(16.dp))
        Button(onClick = { b.activity.unlockPrivate() }) { Text("Unlock") }
        TextButton(onClick = {
            val normal = b.tabsIn(false).maxByOrNull { it.lastUsed }
            b.select(normal ?: b.newTab(private = false, select = false))
        }) { Text("Go to normal tabs") }
    }
}

@Composable
private fun TabSearchResults(b: Browser, private: Boolean, query: String, open: (Tab) -> Unit) {
    // url covers the host, pinned and inactive tabs are included since the point is finding anything
    val matches by remember(private, query) {
        derivedStateOf {
            b.tabsIn(private).filter { it.title.contains(query, ignoreCase = true) || it.url.contains(query, ignoreCase = true) }
        }
    }
    var groupFor by remember { mutableStateOf<Tab?>(null) }
    Column(Modifier.fillMaxSize()) {
        val n = matches.size
        Text(
            when (n) { 0 -> "No tabs match"; 1 -> "1 tab matches"; else -> "$n tabs match" },
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (n == 0) Empty("Try part of a title or address")
        else LazyColumn(
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(matches, key = { _, t -> t.id }) { i, t ->
                ListCard(b, t, false, false, open, { groupFor = it }, i + 1, n)
            }
        }
    }
    groupFor?.let { t -> TabActionsDialog(b, t) { groupFor = null } }
}

private data class Section(val title: String?, val color: Color?, val tabs: List<Tab>)

@Composable
fun TabCards(b: Browser, private: Boolean, selectMode: Boolean, selecting: MutableList<Long>, open: (Tab) -> Unit) {
    val s = b.store.settings
    val all = b.tabsIn(private).filter { !it.pinned }
    // like firefox's inactive tabs: anything untouched for two weeks folds into one row at the bottom so the
    // tabs in use stay on screen. private tabs don't live that long
    val cutoff = System.currentTimeMillis() - INACTIVE_MS
    val inactive = if (private || selectMode) emptyList() else all.filter { it !== b.active && it.lastUsed < cutoff }
    val tabs = if (inactive.isEmpty()) all else all - inactive.toSet()
    var showInactive by remember { mutableStateOf(false) }
    var groupFor by remember { mutableStateOf<Tab?>(null) }
    if (all.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(if (private) "No private tabs" else "No tabs", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val sections = when {
        s.groupBySite -> tabs.groupBy { it.host.ifBlank { "New tab" } }.map { (h, l) -> Section(h, null, l) }
        tabs.any { it.group != null } -> {
            val (loose, grouped) = tabs.groupBy { it.group }.entries.partition { it.key == null }
            grouped.map { (g, l) -> Section(g, b.store.groups.find { it.name == g }?.let { Color(it.color) }, l) } +
                loose.map { Section("Other", null, it.value) }
        }
        else -> listOf(Section(null, null, tabs))
    }
    // spoken as "tab 3 of 10" in on-screen order, which sections can reorder
    val pos = (sections.flatMap { it.tabs } + inactive).withIndex().associate { (i, t) -> t.id to i + 1 }
    val count = pos.size
    val onTap: (Tab) -> Unit = { t -> if (selectMode) { if (t.id in selecting) selecting.remove(t.id) else selecting.add(t.id) } else open(t) }
    val onLong: (Tab) -> Unit = { groupFor = it }

    when (s.tabView) {
        TabView.GRID -> LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            sections.forEach { sec ->
                if (sec.title != null) item(span = { GridItemSpan(2) }) { SectionHeader(sec) }
                items(sec.tabs, key = { it.id }) { t ->
                    Dismissable(b, t, enabled = !s.swapSwipe && !selectMode) {
                        GridCard(b, t, selectMode, t.id in selecting, onTap, onLong, pos.getValue(t.id), count)
                    }
                }
            }
            if (inactive.isNotEmpty()) {
                item(span = { GridItemSpan(2) }, key = "inactive") { InactiveRow(b, inactive, showInactive) { showInactive = !showInactive } }
                if (showInactive) items(inactive, key = { it.id }) { t ->
                    Dismissable(b, t, enabled = !s.swapSwipe) { GridCard(b, t, false, false, onTap, onLong, pos.getValue(t.id), count) }
                }
            }
        }
        TabView.LIST, TabView.STACK -> LazyColumn(
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(if (s.tabView == TabView.STACK) (-110).dp else 6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            sections.forEach { sec ->
                if (sec.title != null) item { SectionHeader(sec) }
                items(sec.tabs, key = { it.id }) { t ->
                    Dismissable(b, t, enabled = !s.swapSwipe && !selectMode) {
                        if (s.tabView == TabView.STACK) StackCard(b, t, selectMode, t.id in selecting, onTap, onLong, pos.getValue(t.id), count)
                        else ListCard(b, t, selectMode, t.id in selecting, onTap, onLong, pos.getValue(t.id), count)
                    }
                }
            }
            if (inactive.isNotEmpty()) {
                item(key = "inactive") { InactiveRow(b, inactive, showInactive) { showInactive = !showInactive } }
                if (showInactive) items(inactive, key = { it.id }) { t ->
                    Dismissable(b, t, enabled = !s.swapSwipe) { ListCard(b, t, false, false, onTap, onLong, pos.getValue(t.id), count) }
                }
            }
        }
    }
    groupFor?.let { t -> TabActionsDialog(b, t) { groupFor = null } }
}

private const val INACTIVE_MS = 14 * 86_400_000L

@Composable
private fun InactiveRow(b: Browser, tabs: List<Tab>, open: Boolean, toggle: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val n = tabs.size
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(c.surfaceVariant.copy(alpha = 0.6f))
            .clickable(onClickLabel = if (open) "Hide inactive tabs" else "Show inactive tabs", role = Role.Button, onClick = toggle)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .padding(start = 14.dp, end = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text("Inactive tabs · $n", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.semantics { heading() })
            Text("Not opened in two weeks", fontSize = 12.sp, color = c.onSurfaceVariant)
        }
        TextButton(onClick = { b.closeMany(tabs) }) { Text("Close all") }
        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.padding(end = 8.dp))
    }
}

@Composable
private fun SectionHeader(sec: Section) {
    val n = sec.tabs.size
    Row(
        Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp).clearAndSetSemantics {
            heading(); contentDescription = "${sec.title}, $n ${if (n == 1) "tab" else "tabs"}"
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sec.color?.let { Box(Modifier.size(10.dp).clip(CircleShape).background(it)); Spacer(Modifier.width(8.dp)) }
        Text("${sec.title} · ${sec.tabs.size}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Dismissable(b: Browser, t: Tab, enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) b.close(t)
    }
    SwipeToDismissBox(state = state, backgroundContent = {}) { content() }
}

// one TalkBack node per card: the close button and swipe are folded into custom actions
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.tabCard(
    b: Browser, t: Tab, selectMode: Boolean, selected: Boolean, index: Int, count: Int,
    onTap: (Tab) -> Unit, onLong: (Tab) -> Unit,
): Modifier {
    val title = t.title.ifBlank { t.host.ifBlank { "New tab" } }
    val active = b.active === t
    val desc = listOfNotNull(
        if (count > 0) "Tab $index of $count" else null,
        title,
        t.host.takeIf { it.isNotBlank() && it != title },
        t.group?.let { "group $it" },
        if (active) "current tab" else null,
    ).joinToString(", ")
    return combinedClickable(
        role = if (selectMode) Role.Checkbox else Role.Button,
        onClickLabel = if (selectMode) null else "open",
        onLongClickLabel = "show tab options",
        onClick = { onTap(t) },
        onLongClick = { onLong(t) },
    ).clearAndSetSemantics {
        contentDescription = desc
        if (selectMode) toggleableState = ToggleableState(selected) else this.selected = active
        if (!selectMode) customActions = listOf(
            CustomAccessibilityAction("Close tab") { b.close(t); true },
            CustomAccessibilityAction("Pin") { t.pinned = true; b.store.save(); true },
            CustomAccessibilityAction("Move to saved") { b.moveToSaved(t); true },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GridCard(b: Browser, t: Tab, selectMode: Boolean, selected: Boolean, onTap: (Tab) -> Unit, onLong: (Tab) -> Unit, index: Int = 0, count: Int = 0) {
    val c = MaterialTheme.colorScheme
    val isActive = b.active === t
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(c.surface)
            .border(if (isActive) 2.dp else 1.dp, if (isActive) (if (t.private) PrivateTint else c.primary) else c.outlineVariant, RoundedCornerShape(16.dp))
            .tabCard(b, t, selectMode, selected, index, count, onTap, onLong),
    ) {
        Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            t.group?.let { g -> b.store.groups.find { it.name == g }?.let { Box(Modifier.size(8.dp).clip(CircleShape).background(Color(it.color))); Spacer(Modifier.width(6.dp)) } }
            Text(t.title.ifBlank { t.host.ifBlank { "New tab" } }, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selectMode) {
                Icon(if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, Modifier.padding(14.dp).size(20.dp), tint = c.primary)
            } else {
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { b.close(t) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Close, "Close tab", Modifier.size(16.dp))
                }
            }
        }
        Thumb(t, Modifier.fillMaxWidth().aspectRatio(0.82f))
    }
}

@Composable
fun Thumb(t: Tab, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Box(modifier.background(c.surfaceVariant), contentAlignment = Alignment.Center) {
        val img = t.thumb
        if (img != null) {
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        } else if (t.isBlank) {
            Text("New tab", color = c.onSurfaceVariant, fontSize = 12.sp)
        } else {
            Monogram(t.title.ifBlank { t.host }, t.host, 44.dp)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListCard(b: Browser, t: Tab, selectMode: Boolean, selected: Boolean, onTap: (Tab) -> Unit, onLong: (Tab) -> Unit, index: Int = 0, count: Int = 0) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (b.active === t) c.primaryContainer.copy(alpha = 0.5f) else c.surface)
            .tabCard(b, t, selectMode, selected, index, count, onTap, onLong).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Monogram(t.title.ifBlank { t.host.ifBlank { "+" } }, t.host, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title.ifBlank { t.host.ifBlank { "New tab" } }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.host, fontSize = 12.sp, color = c.onSurfaceVariant, maxLines = 1)
        }
        if (selectMode) Icon(if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, Modifier.padding(12.dp), tint = c.primary)
        else Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { b.close(t) }, contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Close, "Close tab", Modifier.size(18.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StackCard(b: Browser, t: Tab, selectMode: Boolean, selected: Boolean, onTap: (Tab) -> Unit, onLong: (Tab) -> Unit, index: Int = 0, count: Int = 0) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).border(1.dp, c.outlineVariant, RoundedCornerShape(18.dp))
            .tabCard(b, t, selectMode, selected, index, count, onTap, onLong),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.title.ifBlank { t.host.ifBlank { "New tab" } }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (selectMode) Icon(if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, Modifier.padding(12.dp), tint = c.primary)
            else Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { b.close(t) }, contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Close, "Close tab", Modifier.size(18.dp)) }
        }
        Thumb(t, Modifier.fillMaxWidth().height(200.dp))
    }
}

@Composable
fun ClosedList(b: Browser, close: () -> Unit) {
    val list = b.store.closed
    if (list.isEmpty()) return Empty("Tabs you close show up here")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        // closeMany can close two tabs with the same url in the same millisecond, so the index keeps keys unique
        itemsIndexed(list.toList(), key = { i, c -> "$i ${c.time} ${c.url}" }) { _, c ->
            LinkRow(c.title.ifBlank { hostOf(c.url) }, c.url, ago(c.time), trailingLabel = "closed ${spokenAgo(c.time)}", clickLabel = "restore") { b.restoreClosed(c); close() }
        }
        item {
            TextButton(onClick = { b.store.closed.clear(); b.store.save() }, modifier = Modifier.padding(12.dp)) { Text("Clear closed tabs") }
        }
    }
}

@Composable
fun SavedList(b: Browser, close: () -> Unit) {
    val list = b.store.saved
    if (list.isEmpty()) return Empty("Star a page, or move a tab here to read it later")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(list.toList(), key = { it.url }) { l ->
            val state = rememberSwipeToDismissBoxState()
            LaunchedEffect(state.currentValue) {
                if (state.currentValue != SwipeToDismissBoxValue.Settled) { b.store.removeSaved(l.url) }
            }
            SwipeToDismissBox(state = state, backgroundContent = {}) {
                // swipe removes, so TalkBack and switch access get the same as an action
                LinkRow(
                    l.title.ifBlank { hostOf(l.url) }, hostOf(l.url), if (b.store.offline.size(l.url) != null) "Offline" else null,
                    trailingLabel = if (b.store.offline.size(l.url) != null) "has an offline copy" else null,
                    clickLabel = "open in new tab",
                    actions = listOf(CustomAccessibilityAction("Remove from saved") { b.store.removeSaved(l.url); true }),
                ) { b.newTab(l.url, private = false); close() }
            }
        }
    }
}

@Composable
fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun LinkRow(
    title: String,
    sub: String,
    trailing: String?,
    trailingLabel: String? = trailing,
    clickLabel: String? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull(title, sub.removePrefix("https://"), trailingLabel).joinToString(", ")
                if (actions.isNotEmpty()) customActions = actions
            }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Monogram(title, hostOf(sub).ifBlank { sub }, 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub.removePrefix("https://"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// "5m" reads as "5 metres" in TalkBack
private fun spokenAgo(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60000
    fun unit(n: Long, s: String) = "$n $s${if (n == 1L) "" else "s"} ago"
    return when {
        m < 1 -> "just now"
        m < 60 -> unit(m, "minute")
        m < 1440 -> unit(m / 60, "hour")
        else -> unit(m / 1440, "day")
    }
}

fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60000
    return when {
        m < 1 -> "now"
        m < 60 -> "${m}m"
        m < 1440 -> "${m / 60}h"
        else -> "${m / 1440}d"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabOptionsSheet(b: Browser, page: Int, onSelect: () -> Unit, dismiss: () -> Unit) {
    val s = b.store.settings
    val private = page == 2
    val tabs = b.tabsIn(private)
    // only a site from the tabs on this page, or the row would name a private tab's site here or behind the lock
    val host = b.active?.takeIf { it.private == private && !(private && s.lockPrivate && !b.activity.privateUnlocked) }?.host.orEmpty()
    var tools by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf(false) }
    if (tools) {
        TabToolsSheet(b, dismiss, private)
        return
    }
    if (groups) {
        GroupsSheet(b, private, dismiss)
        return
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SheetRow("Select tabs") { onSelect() }
            SheetRow("Manage tab groups") { groups = true }
            SheetRow("Share, open or tidy tabs") { tools = true }
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(s.groupBySite, role = Role.Switch) { s.groupBySite = it; b.store.save() }
                    .padding(horizontal = 24.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Group by site", Modifier.weight(1f))
                Switch(s.groupBySite, null)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("View", Modifier.weight(1f))
                TabView.entries.forEach { v ->
                    TextButton(modifier = Modifier.semantics { selected = s.tabView == v }, onClick = { s.tabView = v; b.store.save() }) {
                        Text(v.name.lowercase().replaceFirstChar { it.uppercase() }, fontWeight = if (s.tabView == v) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            if (host.isNotBlank()) SheetRow("Close tabs from $host") { b.closeMany(tabs.filter { it.host == host }); dismiss() }
            SheetRow("Close tabs older than a day") {
                b.closeMany(tabs.filter { it.lastUsed < System.currentTimeMillis() - 86_400_000 && it !== b.active }); dismiss()
            }
            SheetRow("Close tabs older than a week") {
                b.closeMany(tabs.filter { it.lastUsed < System.currentTimeMillis() - 7 * 86_400_000L && it !== b.active }); dismiss()
            }
            if (!private) SheetRow("Close tabs automatically: ${s.autoClose.label.lowercase()}") {
                dismiss(); b.ui.settingsPage = "look"; b.ui.overlay = Overlay.SETTINGS
            }
            SheetRow("Burn everything", danger = true) { b.burn(); dismiss() }
            // close all is always the last row
            SheetRow("Close all ${if (private) "private " else ""}tabs (${tabs.size})", danger = true) { b.closeMany(tabs); dismiss() }
        }
    }
}

@Composable
fun SheetRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 15.dp),
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        fontSize = 16.sp,
    )
}

// ---- tab groups ---------------------------------------------------------------------

private val GROUP_COLORS = listOf(0xFF1F8A5B, 0xFF2D6CDF, 0xFFB5462F, 0xFF8E44AD, 0xFFC27C0E, 0xFF0E8C8C)
private val GROUP_COLOR_NAMES = listOf("Green", "Blue", "Red", "Purple", "Amber", "Teal")
private val SPACES = Regex("\\s+")
private const val NAME_TAKEN = "You already have a group with this name"

private fun groupName(typed: String) = typed.trim().replace(SPACES, " ")

// names that differ only in capitals look the same in the switcher. a group keeping its own name is always fine,
// so two that already clash can still change colour
private fun Store.groupNameTaken(name: String, current: Group? = null) =
    name != current?.name && groups.any { it.name != current?.name && it.name.equals(name, ignoreCase = true) }

/** every group, with or without tabs */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupsSheet(b: Browser, private: Boolean, dismiss: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val groups = b.store.groups
    var editing by remember { mutableStateOf<Group?>(null) }
    var creating by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.semantics { paneTitle = "Tab groups" }.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Tab groups", Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                (if (groups.isEmpty()) "No groups yet. " else "") +
                    "Each group keeps its own logins and cookies. Private tabs can join a group but never use them.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 13.sp, color = c.onSurfaceVariant,
            )
            groups.forEach { g ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(onClickLabel = "edit group", role = Role.Button) { editing = g }
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(16.dp).clip(CircleShape).background(Color(g.color)))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(g.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        // never counts private tabs, this sheet opens without unlocking them
                        if (!private) {
                            val n = b.tabsIn(false).count { it.group == g.name }
                            Text(when (n) { 0 -> "No tabs"; 1 -> "1 tab"; else -> "$n tabs" }, fontSize = 13.sp, color = c.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(Icons.Outlined.Edit, null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
                }
            }
            SheetRow("New group") { creating = true }
        }
    }
    if (creating) GroupDialog(b, null, private) { creating = false }
    editing?.let { g -> GroupDialog(b, g, private) { editing = null } }
}

/** makes a group when there's none to edit. back or cancel runs cancel, a finished change runs done */
@Composable
private fun GroupDialog(b: Browser, group: Group?, private: Boolean, done: (() -> Unit)? = null, cancel: () -> Unit) {
    val finish = done ?: cancel
    var typed by remember { mutableStateOf(group?.name.orEmpty()) }
    var color by remember { mutableStateOf(group?.color ?: GROUP_COLORS.first()) }
    var deleting by remember { mutableStateOf(false) }
    if (group != null && deleting) {
        // backing out returns to the edit, with whatever was typed still there
        DeleteGroupDialog(group.name, { deleting = false }) { b.deleteGroup(group); finish() }
        return
    }
    // the browser can still turn a name down, say when a tab is left over from a lost group called that
    var refused by remember { mutableStateOf<String?>(null) }
    val name = groupName(typed)
    val problem = when {
        b.store.groupNameTaken(name, group) -> NAME_TAKEN
        name == refused -> "Couldn’t save this name, try another"
        else -> null
    }
    val valid = name.isNotEmpty() && problem == null
    fun save() {
        if (!valid) return
        if (group == null) {
            b.store.groups += Group(name, color)
            b.store.save()
        } else if ((name != group.name || color != group.color) && !b.editGroup(group, name, color)) {
            refused = name
            return
        }
        finish()
    }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (group == null) "New group" else "Edit group") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GroupNameField(typed, { typed = it }, "Group name", problem, private, ::save)
                GroupColors(color) { color = it }
                if (group != null) TextButton(onClick = { deleting = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Delete group", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = ::save) { Text(if (group == null) "Create group" else "Save") } },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
private fun DeleteGroupDialog(name: String, cancel: () -> Unit, delete: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Delete “$name”?", maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This deletes the group’s logins, cookies and site data, so you’ll be signed out of every site you used in it. You can’t undo this.")
                Text("Its tabs stay open without a group. All except private tabs reload with your ordinary cookies, losing their back history and anything unsaved.")
            }
        },
        confirmButton = { TextButton(onClick = delete) { Text("Delete group", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
private fun GroupNameField(value: String, onChange: (String) -> Unit, label: String, problem: String?, private: Boolean, submit: () -> Unit) {
    // a group outlives the private tabs in it, so say the name is kept
    val note = problem ?: if (private) "Group names are saved, even from private tabs" else null
    NoKeyboardLearning({ private }) {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth().semantics { if (problem != null) error(problem) },
            label = { Text(label) }, singleLine = true, isError = problem != null,
            supportingText = note?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
    }
}

@Composable
private fun GroupColors(color: Long, pick: (Long) -> Unit) {
    // 48dp targets don't fit six across a narrow dialog, so the row scrolls
    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()).selectableGroup()) {
        GROUP_COLORS.forEachIndexed { i, c ->
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .selectable(selected = c == color, role = Role.RadioButton) { pick(c) }
                    .semantics { contentDescription = "${GROUP_COLOR_NAMES[i]} group colour" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                        .border(if (c == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
                )
            }
        }
    }
}

@Composable
fun TabActionsDialog(b: Browser, t: Tab, dismiss: () -> Unit) {
    var newGroup by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(GROUP_COLORS.first()) }
    var editing by remember { mutableStateOf<Group?>(null) }
    editing?.let { g ->
        GroupDialog(b, g, t.private, done = dismiss) { editing = null }
        return
    }
    val name = groupName(newGroup)
    val taken = b.store.groupNameTaken(name)
    fun create() {
        if (name.isEmpty() || taken) return
        b.store.groups += Group(name, color)
        b.setGroup(t, name)
        b.store.save()
        dismiss()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(t.title.ifBlank { t.host.ifBlank { "New tab" } }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SheetRow(if (t.pinned) "Unpin" else "Pin") { t.pinned = !t.pinned; b.store.save(); dismiss() }
                SheetRow("Move to saved") { b.moveToSaved(t); dismiss() }
                b.store.groups.find { it.name == t.group }?.let { g -> SheetRow("Edit group ${g.name}") { editing = g } }
                // covers every move below, new group included. a private tab or an empty one has nothing to lose
                if (!t.private && !t.isBlank) Text(
                    "Moving this tab in or out of a group reloads it. You’ll lose its back history and anything unsaved on the page.",
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (t.group != null) SheetRow("Remove from group ${t.group}") { b.setGroup(t, null); dismiss() }
                b.store.groups.forEach { g ->
                    if (g.name != t.group) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { b.setGroup(t, g.name); dismiss() }.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(g.color)))
                            Spacer(Modifier.width(10.dp))
                            Text("Add to ${g.name}")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                GroupNameField(newGroup, { newGroup = it }, "New group", if (taken) NAME_TAKEN else null, t.private, ::create)
                GroupColors(color) { color = it }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotEmpty() && !taken, onClick = ::create) { Text("Create group") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}
