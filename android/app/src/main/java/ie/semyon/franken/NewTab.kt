package ie.semyon.franken

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import kotlinx.coroutines.launch

@Composable
fun NewTabPage(b: Browser, ui: Ui, bottomPad: Dp) {
    val store = b.store
    val tab = b.active ?: return
    var editing by remember { mutableStateOf<Int?>(null) }
    // every fresh new tab, including the one that replaces a closed last tab, eases in. under 300ms, ease-out,
    // opacity and a small scale only, and skipped when the system turns animations off
    val appear = remember(tab.id) { Animatable(if (b.activity.reduceMotion) 1f else 0f) }
    LaunchedEffect(tab.id) { appear.animateTo(1f, tween(220, easing = LinearOutSlowInEasing)) }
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
