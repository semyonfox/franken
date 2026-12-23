package ie.semyon.franken

import android.Manifest
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.*

private val WholePhoto = listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f))
private const val MaxPages = 40
// the copy kept per page for thumbnails and edge detection
private const val SmallEdge = 512
private const val DetectEdge = 400
// writeScanPdf reads text at 3000 px and shows the page at 2400, so more would only cost memory
private const val OutputEdge = 3000
private const val OutputPixels = 9_000_000L
private val thumbDispatcher = Dispatchers.Default.limitedParallelism(2)

// corners are TL, TR, BR, BL as fractions of the upright photo, so they hold at any decode size
internal class ScanPage(val source: Download, val small: Bitmap, val detected: List<Offset>?) {
    val id = UUID.randomUUID().toString()
    var corners by mutableStateOf(detected ?: WholePhoto)
    var rotation by mutableIntStateOf(0)
}

private class ScanSpec(val source: Download, val corners: List<Offset>, val rotation: Int)

// ---- entry point ------------------------------------------------------------------

@Composable
internal fun rememberDocumentScanner(b: Browser): () -> Unit {
    var choosing by remember { mutableStateOf(false) }
    // as in FileTaskHost, privacy is decided when the scan starts, since the tab can change while the camera is up
    var startedPrivate by rememberSaveable { mutableStateOf(false) }
    fun folder() = File(b.activity.cacheDir, "tool-input/scan-${UUID.randomUUID()}")
    fun open(pages: List<Download>, temporary: File) {
        val viewingPrivate = b.active?.private == true
        val current = b.fileSession
        when {
            startedPrivate && !viewingPrivate -> temporary.deleteRecursively()
            current == null -> b.fileSession = FileSession(pages, startedPrivate || viewingPrivate, temporary, scan = true)
            // a private editor behind a normal tab is out of composition, so it has nothing unsaved
            current.private && !viewingPrivate -> {
                b.fileSession = FileSession(pages, startedPrivate, temporary, scan = true)
                current.temporary?.let { input -> CoroutineScope(Dispatchers.IO).launch { input.deleteRecursively() } }
            }
            else -> {
                temporary.deleteRecursively()
                b.message = "Close the open file first"
            }
        }
    }
    val camera = rememberScanCamera(b, ::folder, { b.message = it }) { photo, file -> open(listOf(photo), file.parentFile ?: folder()) }
    // later camera pages land in the session folder, so picked scans get one as well
    val pick = filePicker(b, "image/*") { images -> open(images, folder()) }
    if (choosing) FileSheet("Scan a document", { choosing = false }) {
        SheetRow("Take photo") { choosing = false; camera() }
        SheetRow("Choose images") { choosing = false; pick() }
        FileHint("Works best with a light page on a darker surface. Scans stay on this phone.",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    }
    return {
        startedPrivate = b.active?.private == true
        choosing = true
    }
}

// the system camera writes straight into a FileProvider file under tool-input, so Franken
// needs no camera code of its own. CAMERA is declared for websites, which makes Android
// require the grant for ACTION_IMAGE_CAPTURE too
@Composable
private fun rememberScanCamera(b: Browser, folder: () -> File, notify: (String) -> Unit, taken: (Download, File) -> Unit): () -> Unit {
    val context = b.activity
    var pending by rememberSaveable { mutableStateOf("") }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = pending.takeIf { it.isNotEmpty() }?.let(::File) ?: return@rememberLauncherForActivityResult
        pending = ""
        // some camera apps report failure after saving, others success without writing
        if (file.length() > 0) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            taken(Download(file.name, uri.toString(), "image/jpeg", file.length()), file)
        } else {
            file.delete()
            file.parentFile?.takeIf { it.list().isNullOrEmpty() }?.delete()
            if (saved) notify("The camera app didn’t return a photo. Try again or choose an image.")
        }
    }
    return {
        context.requestAndroidPermissions(listOf(Manifest.permission.CAMERA)) { allowed ->
            if (!allowed) notify("Allow camera access for Franken in Android settings to take photos.")
            else {
                val dir = folder().apply { mkdirs() }
                val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
                pending = file.absolutePath
                try {
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                } catch (_: ActivityNotFoundException) {
                    pending = ""
                    notify("No camera app found. Choose images instead.")
                }
            }
        }
    }
}

// ---- workspace --------------------------------------------------------------------

@Composable
internal fun ColumnScope.DocumentScan(work: FileWork) {
    val b = work.b
    val pages = remember { mutableStateListOf<ScanPage>() }
    var selected by remember { mutableStateOf<ScanPage?>(null) }
    var editing by remember { mutableStateOf(false) }
    var clean by remember { mutableStateOf(true) }
    var searchable by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var arranging by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val captures = remember { work.session.temporary ?: File(work.context.cacheDir, "tool-input/scan-${UUID.randomUUID()}") }
    if (work.session.temporary == null) DisposableEffect(captures) { onDispose { captures.deleteRecursively() } }

    fun add(files: List<Download>, opening: Boolean = false) {
        val room = MaxPages - pages.size
        if (room <= 0) {
            notice = "A scan can have up to $MaxPages pages. Save this one and start another."
            return
        }
        work.run("Finding page edges", opening = opening, operation = { work.scanPages(files.take(room)) }) { (added, failed) ->
            pages.addAll(added)
            selected = added.first()
            work.changed = true
            val dropped = (files.size - room).coerceAtLeast(0)
            notice = listOfNotNull(
                if (failed == 1) "Skipped an image that couldn’t be opened." else if (failed > 1) "Skipped $failed images that couldn’t be opened." else null,
                if (dropped > 0) "A scan can have up to $MaxPages pages, so $dropped weren’t added." else null,
            ).joinToString(" ")
        }
    }
    val camera = rememberScanCamera(b, { captures }, { notice = it }) { photo, _ -> add(listOf(photo)) }
    val pick = filePicker(b, "image/*") { add(it) }
    LaunchedEffect(work) { add(work.files, opening = true) }
    BackHandler(enabled = editing) { editing = false }
    if (notice.isNotEmpty()) AlertDialog(onDismissRequest = { notice = "" }, text = { Text(notice) },
        confirmButton = { TextButton(onClick = { notice = "" }) { Text("OK") } })

    val page = selected ?: return
    val position = pages.indexOf(page)
    // the selected page gets a sharper photo, the small copy fills in until it decodes
    val decoded by produceState<Pair<ScanPage, Bitmap>?>(null, page) {
        value = withContext(Dispatchers.IO) { runCatching { page to work.resolver.decodePhoto(page.source, 1600) }.getOrNull() }
    }
    val base = decoded?.takeIf { it.first === page }?.second ?: page.small
    val preview by produceState<Bitmap?>(null, base, page.corners, page.rotation, clean) {
        withContext(Dispatchers.Default) { runCatching { straighten(base, page.corners, page.rotation, clean, 1600, 2_600_000L) }.getOrNull() }
            ?.let { value = it }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { arranging = true }, enabled = pages.size > 1, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(if (pages.size == 1) "1 page" else "Page ${position + 1} of ${pages.size}", maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        FilterChip(clean, { clean = !clean }, { Text("Clean up") },
            leadingIcon = if (clean) { { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) } } else null)
        Spacer(Modifier.width(8.dp))
        SaveCopyButton { editing = false; saving = true }
    }
    // a corner inside Android's back gesture area looks draggable but closes the editor
    val edges = if (editing) Modifier.windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal)) else Modifier
    Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant).then(edges).padding(12.dp),
        contentAlignment = Alignment.Center) {
        if (editing) {
            val image = remember(base) { base.asImageBitmap() }
            Box(Modifier.aspectRatio(base.width.toFloat() / base.height)) {
                Image(image, "Photo of page ${position + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                CornerEditor(page, image)
            }
        } else {
            val shown = preview
            if (shown == null) CircularProgressIndicator()
            else Box(Modifier.aspectRatio(shown.width.toFloat() / shown.height)) {
                Image(remember(shown) { shown.asImageBitmap() }, "Page ${position + 1}, straightened", Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds)
            }
        }
    }
    if (editing) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { page.corners = WholePhoto }) { Text("Whole photo") }
            page.detected?.let { found -> TextButton(onClick = { page.corners = found }) { Text("Auto") } }
            Spacer(Modifier.weight(1f))
            Button(onClick = { editing = false }) { Text("Done") }
        }
        FileHint("Drag each corner onto a corner of the page.", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    } else {
        if (page.detected == null && page.corners == WholePhoto) {
            FileHint("Couldn’t find the page edges. Use Edges to mark them.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        if (pages.size > 1) PageStrip(pages, page, clean) { selected = it }
        ToolsRow {
            FileTool(Icons.Outlined.PhotoCamera, "Add photo", enabled = pages.size < MaxPages, action = camera)
            FileTool(Icons.Outlined.AddPhotoAlternate, "Add image", enabled = pages.size < MaxPages, action = pick)
            FileTool(Icons.Outlined.Crop, "Edges") { editing = true }
            FileTool(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") { page.rotation = (page.rotation + 90) % 360 }
            FileTool(Icons.Outlined.Delete, "Remove", enabled = pages.size > 1) { removing = true }
        }
    }

    if (arranging) FileSheet("Page ${position + 1} of ${pages.size}", { arranging = false }) {
        if (position > 0) SheetRow("Move earlier") { pages.removeAt(position); pages.add(position - 1, page) }
        if (position < pages.lastIndex) SheetRow("Move later") { pages.removeAt(position); pages.add(position + 1, page) }
        if (pages.size > 1) SheetRow("Remove page", danger = true) { arranging = false; removing = true }
    }
    if (removing) ConfirmFileAction("Remove page ${position + 1}?", "It will be left out of the PDF.", "Remove", { removing = false }) {
        removing = false
        pages.removeAt(position)
        selected = pages[position.coerceAtMost(pages.lastIndex)]
    }
    if (saving) FileSheet("Save as PDF", { saving = false }) {
        SwitchRow("Searchable text", "Reads English on this phone. The page image stays as scanned, so check names and numbers against it.",
            searchable) { searchable = it }
        FileHint("${if (pages.size == 1) "1 page" else "${pages.size} pages"}, straightened${if (clean) " and cleaned up" else ""}. " +
            "Your photos stay unchanged.", Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Button(onClick = {
            saving = false
            val specs = pages.map { ScanSpec(it.source, it.corners, it.rotation) }
            val tidy = clean
            val text = searchable
            work.create(scanName(), "application/pdf") { output -> work.renderScan(specs, tidy, text, output) }
        }, modifier = Modifier.align(Alignment.End).padding(horizontal = 24.dp)) { Text("Prepare PDF") }
    }
}

private fun scanName() = "Scan ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))}.pdf"

@Composable
private fun PageStrip(pages: List<ScanPage>, current: ScanPage, clean: Boolean, select: (ScanPage) -> Unit) {
    val state = rememberLazyListState()
    val index = pages.indexOf(current)
    LaunchedEffect(index) { if (index >= 0) state.animateScrollToItem(index) }
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), state = state, contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(pages, key = { _, p -> p.id }) { i, p -> Thumb(p, i, p === current, clean) { select(p) } }
    }
}

@Composable
private fun Thumb(page: ScanPage, index: Int, current: Boolean, clean: Boolean, select: () -> Unit) {
    val image by produceState<Bitmap?>(null, page.corners, page.rotation, clean) {
        withContext(thumbDispatcher) { runCatching { straighten(page.small, page.corners, page.rotation, clean, 200, 60_000L) }.getOrNull() }
            ?.let { value = it }
    }
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(56.dp, 72.dp).clip(shape).background(c.surfaceVariant)
        .border(if (current) 2.dp else 1.dp, if (current) c.primary else c.outlineVariant, shape)
        .clickable(role = Role.Tab, onClick = select)
        .semantics { contentDescription = "Page ${index + 1}"; selected = current },
        contentAlignment = Alignment.Center) {
        image?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.padding(3.dp).fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun BoxScope.CornerEditor(page: ScanPage, image: ImageBitmap) {
    var active by remember(page) { mutableIntStateOf(-1) }
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.matchParentSize().semantics { contentDescription = "Page corners" }.pointerInput(page) {
        detectDragGestures(
            onDragStart = { at ->
                val points = page.corners.map { Offset(it.x * size.width, it.y * size.height) }
                val nearest = points.indices.minBy { (points[it] - at).getDistance() }
                active = if ((points[nearest] - at).getDistance() <= 44.dp.toPx()) nearest else -1
            },
            onDragEnd = {
                active = -1
                page.corners = page.corners.tidy()
            },
            onDragCancel = { active = -1 },
        ) { change, drag ->
            val i = active
            if (i < 0) return@detectDragGestures
            change.consume()
            val c = page.corners[i]
            page.corners = page.corners.toMutableList().also {
                it[i] = Offset((c.x + drag.x / size.width).coerceIn(0f, 1f), (c.y + drag.y / size.height).coerceIn(0f, 1f))
            }
        }
    }) {
        val points = page.corners.map { Offset(it.x * size.width, it.y * size.height) }
        val outline = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (p in points.drop(1)) lineTo(p.x, p.y)
            close()
        }
        val shade = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addPath(outline)
        }
        drawPath(shade, Color.Black.copy(alpha = .45f))
        drawPath(outline, accent, style = Stroke(2.dp.toPx()))
        points.forEachIndexed { i, p ->
            val r = (if (i == active) 12 else 10).dp.toPx()
            drawCircle(Color.White, r, p)
            drawCircle(accent, r, p, style = Stroke(2.5.dp.toPx()))
        }
        if (active >= 0) loupe(image, page.corners[active], accent)
    }
}

// a magnified view away from the finger, which otherwise covers the corner being placed
private fun DrawScope.loupe(image: ImageBitmap, corner: Offset, accent: Color) {
    val radius = 52.dp.toPx()
    val margin = 12.dp.toPx()
    val center = Offset(if (corner.x < .5f) size.width - radius - margin else radius + margin, radius + margin)
    val box = Rect(center, radius)
    val side = (radius * 2 / 3f * image.width / size.width).roundToInt().coerceIn(1, min(image.width, image.height))
    val left = (corner.x * image.width - side / 2f).roundToInt().coerceIn(0, image.width - side)
    val top = (corner.y * image.height - side / 2f).roundToInt().coerceIn(0, image.height - side)
    clipPath(Path().apply { addOval(box) }) {
        drawRect(Color.White, box.topLeft, box.size)
        drawImage(image, srcOffset = IntOffset(left, top), srcSize = IntSize(side, side),
            dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()), dstSize = IntSize(box.width.roundToInt(), box.height.roundToInt()))
        val mark = Offset(box.left + (corner.x * image.width - left) / side * box.width, box.top + (corner.y * image.height - top) / side * box.height)
        val arm = 10.dp.toPx()
        drawLine(accent, mark - Offset(arm, 0f), mark + Offset(arm, 0f), 2.dp.toPx())
        drawLine(accent, mark - Offset(0f, arm), mark + Offset(0f, arm), 2.dp.toPx())
    }
    drawCircle(Color.White, radius, center, style = Stroke(3.dp.toPx()))
}

// crossed corners would mirror the page, so put them back in order around their centre
private fun List<Offset>.tidy(): List<Offset> {
    val turns = indices.map { i ->
        val a = this[(i + 3) % 4]
        val b = this[i]
        val c = this[(i + 1) % 4]
        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
    }
    if (turns.all { it > 0 } || turns.all { it < 0 }) return this
    val cx = sumOf { it.x.toDouble() } / size
    val cy = sumOf { it.y.toDouble() } / size
    val sorted = sortedBy { atan2(it.y - cy, it.x - cx) }
    val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
    return List(4) { sorted[(start + it) % 4] }
}

// ---- loading and output -------------------------------------------------------------

private suspend fun FileWork.scanPages(files: List<Download>): Pair<List<ScanPage>, Int> {
    val pages = mutableListOf<ScanPage>()
    var failed = 0
    for ((i, file) in files.withIndex()) {
        currentCoroutineContext().ensureActive()
        try {
            pages += scanPage(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed++
        } catch (_: OutOfMemoryError) {
            failed++
        }
        progress = (i + 1f) / files.size
    }
    if (pages.isEmpty()) throw ToolError(if (files.size == 1) "Couldn’t open this image." else "Couldn’t open these images.")
    return pages to failed
}

private fun FileWork.scanPage(file: Download): ScanPage {
    val photo = resolver.decodePhoto(file, 640)
    val scale = min(1f, SmallEdge.toFloat() / max(photo.width, photo.height))
    val small = Bitmap.createBitmap(max(1, (photo.width * scale).roundToInt()), max(1, (photo.height * scale).roundToInt()), Bitmap.Config.RGB_565)
    android.graphics.Canvas(small).apply {
        drawColor(android.graphics.Color.WHITE)
        drawBitmap(photo, null, android.graphics.Rect(0, 0, small.width, small.height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    photo.recycle()
    return ScanPage(file, small, detectPage(small))
}

// one full-size page in memory at a time, written out as a JPEG before the next is decoded
private suspend fun FileWork.renderScan(specs: List<ScanSpec>, clean: Boolean, searchable: Boolean, output: File) {
    if (dir.usableSpace < specs.size * 4L * 1024 * 1024 + 64L * 1024 * 1024) throw ToolError("Not enough free space on this phone. Free some up and try again.")
    val folder = File(dir, "scan-pages-${UUID.randomUUID()}")
    check(folder.mkdirs())
    try {
        val files = specs.mapIndexed { i, spec ->
            currentCoroutineContext().ensureActive()
            val photo = resolver.decodePhoto(spec.source, 4096)
            val page = try {
                straighten(photo, spec.corners, spec.rotation, clean, OutputEdge, OutputPixels)
            } finally {
                photo.recycle()
            }
            val file = File(folder, "page-${i + 1}.jpg")
            try {
                file.outputStream().use { if (!page.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw ToolError("Couldn’t prepare page ${i + 1}.") }
            } finally {
                page.recycle()
            }
            progress = (i + 1f) / specs.size
            file
        }
        progress = null
        writeScanPdf(files, searchable, output)
    } finally {
        folder.deleteRecursively()
    }
}

// ---- straightening ------------------------------------------------------------------

// Matrix.setPolyToPoly with four points is a full perspective transform, so Skia does the
// warp and the filtering natively. rotation turns the page clockwise in 90° steps
internal fun straighten(photo: Bitmap, corners: List<Offset>, rotation: Int, clean: Boolean, maxEdge: Int, maxPixels: Long): Bitmap {
    val w = photo.width.toFloat()
    val h = photo.height.toFloat()
    val quad = corners.tidy().takeIf { abs(area(it)) > .005f } ?: WholePhoto
    val src = FloatArray(8)
    quad.forEachIndexed { i, c ->
        src[2 * i] = c.x * w
        src[2 * i + 1] = c.y * h
    }
    val (pw, ph) = pageSize(src, w, h)
    val scale = minOf(1.0, maxEdge / max(pw, ph).toDouble(), sqrt(maxPixels / (pw.toDouble() * ph)))
    val ow = max(1, (pw * scale).roundToInt())
    val oh = max(1, (ph * scale).roundToInt())
    val turned = rotation % 180 != 0
    val out = Bitmap.createBitmap(if (turned) oh else ow, if (turned) ow else oh, Bitmap.Config.ARGB_8888)
    val rect = floatArrayOf(0f, 0f, out.width.toFloat(), 0f, out.width.toFloat(), out.height.toFloat(), 0f, out.height.toFloat())
    val step = (rotation / 90).mod(4)
    val dst = FloatArray(8) { rect[(it / 2 + step) % 4 * 2 + it % 2] }
    val matrix = Matrix()
    if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) {
        out.recycle()
        if (quad == WholePhoto) throw ToolError("Couldn’t straighten this page.")
        return straighten(photo, WholePhoto, rotation, clean, maxEdge, maxPixels)
    }
    android.graphics.Canvas(out).apply {
        drawColor(android.graphics.Color.WHITE)
        drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }
    if (clean) out.cleanPaper()
    return out
}

private fun area(q: List<Offset>): Float {
    var sum = 0f
    for (i in q.indices) {
        val a = q[i]
        val b = q[(i + 1) % q.size]
        sum += a.x * b.y - b.x * a.y
    }
    return sum / 2
}

// p holds TL, TR, BR, BL in pixels. the sides of a photographed sheet give a skewed aspect
// ratio, so recover the real one from the perspective (Zhang and He, "Whiteboard scanning
// and image enhancement"). that assumes an uncropped photo centred on the lens, so the
// result is only trusted near the visible ratio, and snapped to A4 or Letter when close
private fun pageSize(p: FloatArray, width: Float, height: Float): Pair<Float, Float> {
    fun point(i: Int) = doubleArrayOf(p[2 * i].toDouble(), p[2 * i + 1].toDouble(), 1.0)
    fun length(a: DoubleArray, b: DoubleArray) = hypot(a[0] - b[0], a[1] - b[1])
    val tl = point(0)
    val tr = point(1)
    val br = point(2)
    val bl = point(3)
    val w = max(length(tl, tr), length(bl, br))
    val h = max(length(tl, bl), length(tr, br))
    if (w < 1 || h < 1) return width to height
    val visual = w / h
    var ratio = perspectiveRatio(tl, tr, bl, br, width / 2.0, height / 2.0, max(width, height).toDouble())
        ?.takeIf { it.isFinite() && it in visual / 1.4..visual * 1.4 } ?: visual
    for (paper in doubleArrayOf(sqrt(2.0), 11 / 8.5)) for (r in doubleArrayOf(paper, 1 / paper)) {
        if (abs(ratio / r - 1) < .025) ratio = r
    }
    return if (ratio < visual) w.toFloat() to (w / ratio).toFloat() else (h * ratio).toFloat() to h.toFloat()
}

private fun cross3(a: DoubleArray, b: DoubleArray) =
    doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

private fun dot3(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

private fun perspectiveRatio(m1: DoubleArray, m2: DoubleArray, m3: DoubleArray, m4: DoubleArray, u0: Double, v0: Double, edge: Double): Double? {
    val c14 = cross3(m1, m4)
    val d2 = dot3(cross3(m2, m4), m3)
    val d3 = dot3(cross3(m3, m4), m2)
    if (abs(d2) < 1e-9 || abs(d3) < 1e-9) return null
    val k2 = dot3(c14, m3) / d2
    val k3 = dot3(c14, m2) / d3
    val n2 = DoubleArray(3) { k2 * m2[it] - m1[it] }
    val n3 = DoubleArray(3) { k3 * m3[it] - m1[it] }
    val f2 = -((n2[0] * n3[0] - (n2[0] * n3[2] + n2[2] * n3[0]) * u0 + n2[2] * n3[2] * u0 * u0) +
        (n2[1] * n3[1] - (n2[1] * n3[2] + n2[2] * n3[1]) * v0 + n2[2] * n3[2] * v0 * v0)) / (n2[2] * n3[2])
    // a sheet square to the camera gives no focal length, and then the ratio barely depends on it
    val f = if (f2.isFinite() && f2 > 0) sqrt(f2).coerceIn(edge * .4, edge * 4) else edge * .9
    fun norm(n: DoubleArray): Double {
        val x = (n[0] - u0 * n[2]) / f
        val y = (n[1] - v0 * n[2]) / f
        return x * x + y * y + n[2] * n[2]
    }
    val bottom = norm(n3)
    if (bottom <= 0) return null
    return sqrt(norm(n2) / bottom)
}

private fun luma(p: Int) = ((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8

// divides out the paper's own brightness, estimated per cell from its brighter pixels, so
// shadows and grey paper turn white while ink keeps its colour. works a row at a time
private fun Bitmap.cleanPaper() {
    val cell = max(8, max(width, height) / 48)
    val gw = (width + cell - 1) / cell
    val gh = (height + cell - 1) / cell
    val hist = IntArray(gw * gh * 32)
    val row = IntArray(width)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        val base = y / cell * gw
        for (x in 0 until width) hist[(base + x / cell) * 32 + (luma(row[x]) shr 3)]++
    }
    // text rarely covers a fifth of a cell, so the 80th percentile is the paper
    val level = FloatArray(gw * gh) { c ->
        var total = 0
        for (bin in 0 until 32) total += hist[c * 32 + bin]
        var seen = 0
        var bin = 0
        while (bin < 31 && seen + hist[c * 32 + bin] < total * .8f) seen += hist[c * 32 + bin++]
        bin * 8 + 4f
    }
    val paper = level.sortedArray().let { it[(it.size * .9f).toInt().coerceAtMost(it.lastIndex)] }
    val floor = max(24f, paper * .6f)
    // a cell darker than half the paper is a picture, not shadow. borrow its neighbours' paper
    // level so the picture keeps its tone instead of being brightened into a washed-out blob
    var known = BooleanArray(level.size) { level[it] >= paper * .5f }
    while (!known.all { it }) {
        val nextKnown = known.copyOf()
        for (c in level.indices) {
            if (known[c]) continue
            val cx = c % gw
            val cy = c / gw
            var sum = 0f
            var count = 0
            for (y in max(0, cy - 1)..min(gh - 1, cy + 1)) for (x in max(0, cx - 1)..min(gw - 1, cx + 1)) {
                if (known[y * gw + x]) {
                    sum += level[y * gw + x]
                    count++
                }
            }
            if (count > 0) {
                level[c] = sum / count
                nextKnown[c] = true
            }
        }
        known = nextKnown
    }
    fun around(values: FloatArray, radius: Int, pick: (Float, Float) -> Float, start: Float) = FloatArray(values.size) { c ->
        val cx = c % gw
        val cy = c / gw
        var result = start
        for (dy in -radius..radius) for (dx in -radius..radius) {
            result = pick(result, values[(cy + dy).coerceIn(0, gh - 1) * gw + (cx + dx).coerceIn(0, gw - 1)])
        }
        result
    }
    // lift cells covered by headings or pictures, then smooth the steps between cells
    val lifted = around(level, 1, { a, b -> max(a, b) }, 0f)
    val n = 25f
    val background = around(lifted, 2, { a, b -> a + b / n }, 0f).also { for (i in it.indices) it[i] = max(it[i], floor) }
    val curve = IntArray(1024) { (255.0 * (it / 1023.0).pow(1.3)).roundToInt() }
    val x0 = IntArray(width)
    val x1 = IntArray(width)
    val fx = FloatArray(width)
    for (x in 0 until width) {
        val g = ((x + .5f) / cell - .5f).coerceIn(0f, gw - 1f)
        x0[x] = g.toInt()
        x1[x] = min(x0[x] + 1, gw - 1)
        fx[x] = g - x0[x]
    }
    val line = FloatArray(gw)
    for (y in 0 until height) {
        val g = ((y + .5f) / cell - .5f).coerceIn(0f, gh - 1f)
        val y0 = g.toInt()
        val y1 = min(y0 + 1, gh - 1)
        val fy = g - y0
        for (c in 0 until gw) line[c] = background[y0 * gw + c] * (1 - fy) + background[y1 * gw + c] * fy
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val bg = line[x0[x]] * (1 - fx[x]) + line[x1[x]] * fx[x]
            // 90% of the paper level counts as white
            val scale = 1023f / (bg * .9f)
            val p = row[x]
            val r = curve[min(1023, ((p shr 16 and 255) * scale).toInt())]
            val gr = curve[min(1023, ((p shr 8 and 255) * scale).toInt())]
            val b = curve[min(1023, ((p and 255) * scale).toInt())]
            row[x] = (0xFF shl 24) or (r shl 16) or (gr shl 8) or b
        }
        setPixels(row, 0, width, 0, y, width, 1)
    }
}

// ---- page detection -------------------------------------------------------------------

private class Pt(val x: Double, val y: Double)
private class Line(val x: Double, val y: Double, val dx: Double, val dy: Double)

private fun cross(o: Pt, a: Pt, b: Pt) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
private fun triangle(a: Pt, b: Pt, c: Pt) = abs(cross(a, b, c)) / 2
private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)

// finds a light sheet on a darker or more colourful surface: threshold the image, take the
// biggest bright region, fit the largest quadrilateral inside its convex hull, then snap
// each side to a line through the region's outline. returns null rather than a weak guess
internal fun detectPage(image: Bitmap): List<Offset>? {
    val scale = min(1f, DetectEdge.toFloat() / max(image.width, image.height))
    val w = max(16, (image.width * scale).roundToInt())
    val h = max(16, (image.height * scale).roundToInt())
    val small = if (w == image.width && h == image.height) image else Bitmap.createScaledBitmap(image, w, h, true)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== image) small.recycle()
    val lum = IntArray(pixels.size)
    val paper = IntArray(pixels.size)
    for (i in pixels.indices) {
        val p = pixels[i]
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        val l = (r * 299 + g * 587 + b * 114) / 1000
        lum[i] = l
        // paper is bright and grey, a wooden desk can be bright but is coloured
        paper[i] = (l - (maxOf(r, g, b) - minOf(r, g, b))).coerceAtLeast(0)
    }
    val stack = IntArray(pixels.size)
    var best: Pair<Double, List<Pt>>? = null
    for (feature in listOf(paper, lum)) {
        val values = blur3(feature, w, h)
        val first = otsu(values, -1)
        // on a light desk the first split separates ink from everything else, the second finds the sheet
        for (t in listOf(first, if (first >= 0) otsu(values, first) else -1)) {
            if (t < 0) continue
            val found = candidate(values, t, w, h, stack) ?: continue
            if (best == null || found.first > best.first) best = found
        }
    }
    return best?.second?.map { Offset((it.x / w).toFloat().coerceIn(0f, 1f), (it.y / h).toFloat().coerceIn(0f, 1f)) }
}

private fun blur3(v: IntArray, w: Int, h: Int): IntArray {
    val out = IntArray(v.size)
    for (y in 0 until h) for (x in 0 until w) {
        var sum = 0
        for (dy in -1..1) {
            val row = (y + dy).coerceIn(0, h - 1) * w
            for (dx in -1..1) sum += v[row + (x + dx).coerceIn(0, w - 1)]
        }
        out[y * w + x] = sum / 9
    }
    return out
}

// threshold over the values above `above`, or -1 when too few remain to split
private fun otsu(values: IntArray, above: Int): Int {
    val hist = IntArray(256)
    var total = 0
    for (v in values) if (v > above) {
        hist[v.coerceAtMost(255)]++
        total++
    }
    if (total < values.size / 20) return -1
    var sum = 0.0
    for (i in 0..255) sum += i.toDouble() * hist[i]
    var wb = 0.0
    var sb = 0.0
    var best = -1.0
    var threshold = -1
    for (i in 0..255) {
        wb += hist[i]
        if (wb == 0.0) continue
        val wf = total - wb
        if (wf == 0.0) break
        sb += i.toDouble() * hist[i]
        val mb = sb / wb
        val mf = (sum - sb) / wf
        val between = wb * wf * (mb - mf) * (mb - mf)
        if (between > best) {
            best = between
            threshold = i
        }
    }
    return threshold
}

private fun candidate(values: IntArray, threshold: Int, w: Int, h: Int, stack: IntArray): Pair<Double, List<Pt>>? {
    val n = w * h
    val label = IntArray(n)
    var next = 0
    var bestLabel = 0
    var bestArea = 0
    for (start in 0 until n) {
        if (values[start] <= threshold || label[start] != 0) continue
        next++
        var top = 0
        var area = 0
        stack[top++] = start
        label[start] = next
        while (top > 0) {
            val i = stack[--top]
            area++
            val x = i % w
            if (x > 0 && values[i - 1] > threshold && label[i - 1] == 0) { label[i - 1] = next; stack[top++] = i - 1 }
            if (x < w - 1 && values[i + 1] > threshold && label[i + 1] == 0) { label[i + 1] = next; stack[top++] = i + 1 }
            if (i >= w && values[i - w] > threshold && label[i - w] == 0) { label[i - w] = next; stack[top++] = i - w }
            if (i + w < n && values[i + w] > threshold && label[i + w] == 0) { label[i + w] = next; stack[top++] = i + w }
        }
        if (area > bestArea) {
            bestArea = area
            bestLabel = next
        }
    }
    if (bestArea < n * .08) return null
    val sheet = BooleanArray(n) { label[it] == bestLabel }

    // everything the sheet encloses counts as sheet, so ink and pictures don't leave holes
    val outside = BooleanArray(n)
    var top = 0
    fun reach(i: Int) {
        if (!sheet[i] && !outside[i]) {
            outside[i] = true
            stack[top++] = i
        }
    }
    for (x in 0 until w) { reach(x); reach(n - w + x) }
    for (y in 0 until h) { reach(y * w); reach(y * w + w - 1) }
    while (top > 0) {
        val i = stack[--top]
        val x = i % w
        if (x > 0) reach(i - 1)
        if (x < w - 1) reach(i + 1)
        if (i >= w) reach(i - w)
        if (i + w < n) reach(i + w)
    }

    // the outline seen from all four sides, which is all the hull and the side fits need
    val outline = ArrayList<Pt>()
    val marked = BooleanArray(n)
    fun mark(x: Int, y: Int) {
        if (!marked[y * w + x]) {
            marked[y * w + x] = true
            outline += Pt(x + .5, y + .5)
        }
    }
    for (y in 0 until h) {
        var first = -1
        var last = -1
        for (x in 0 until w) if (sheet[y * w + x]) { if (first < 0) first = x; last = x }
        if (first >= 0) { mark(first, y); mark(last, y) }
    }
    for (x in 0 until w) {
        var first = -1
        var last = -1
        for (y in 0 until h) if (sheet[y * w + x]) { if (first < 0) first = y; last = y }
        if (first >= 0) { mark(x, first); mark(x, last) }
    }
    val hull = simplify(hull(outline), 40)
    if (hull.size < 4) return null
    val quad = refine(ordered(largestQuad(hull)), outline, hypot(w.toDouble(), h.toDouble()))
    if (!plausible(quad)) return null
    var shoelace = 0.0
    for (i in 0..3) shoelace += quad[i].x * quad[(i + 1) % 4].y - quad[(i + 1) % 4].x * quad[i].y
    val share = abs(shoelace) / 2 / n
    // a quad covering nearly the whole frame means the threshold found no edge
    if (share !in .08..0.9) return null
    val left = quad.minOf { it.x }.toInt().coerceIn(0, w - 1)
    val right = quad.maxOf { it.x }.toInt().coerceIn(0, w - 1)
    val upper = quad.minOf { it.y }.toInt().coerceIn(0, h - 1)
    val lower = quad.maxOf { it.y }.toInt().coerceIn(0, h - 1)
    var inside = 0
    var solid = 0
    for (y in upper..lower) for (x in left..right) {
        if (contains(quad, x + .5, y + .5)) {
            inside++
            if (!outside[y * w + x]) solid++
        }
    }
    if (inside == 0) return null
    val fill = solid.toDouble() / inside
    if (fill < .8) return null
    return fill * sqrt(share) to quad
}

private fun hull(points: List<Pt>): List<Pt> {
    val sorted = points.sortedWith(compareBy<Pt>({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    val result = ArrayList<Pt>()
    for (pass in 0..1) {
        val start = result.size
        for (p in if (pass == 0) sorted else sorted.asReversed()) {
            while (result.size >= start + 2 && cross(result[result.size - 2], result[result.size - 1], p) <= 0) result.removeAt(result.size - 1)
            result += p
        }
        result.removeAt(result.size - 1)
    }
    return result
}

// drops the least significant vertex until `limit` remain, which keeps real corners
private fun simplify(points: List<Pt>, limit: Int): List<Pt> {
    val list = points.toMutableList()
    while (list.size > limit) {
        var weakest = 0
        var least = Double.MAX_VALUE
        for (i in list.indices) {
            val a = triangle(list[(i + list.size - 1) % list.size], list[i], list[(i + 1) % list.size])
            if (a < least) {
                least = a
                weakest = i
            }
        }
        list.removeAt(weakest)
    }
    return list
}

private fun largestQuad(p: List<Pt>): List<Pt> {
    val n = p.size
    var best = -1.0
    var quad = p.take(4)
    for (i in 0 until n) for (j in i + 2 until n) {
        var k = -1
        var ka = -1.0
        for (m in i + 1 until j) {
            val a = triangle(p[i], p[m], p[j])
            if (a > ka) { ka = a; k = m }
        }
        var l = -1
        var la = -1.0
        var m = (j + 1) % n
        while (m != i) {
            val a = triangle(p[j], p[m], p[i])
            if (a > la) { la = a; l = m }
            m = (m + 1) % n
        }
        if (k < 0 || l < 0) continue
        if (ka + la > best) {
            best = ka + la
            quad = listOf(p[i], p[k], p[j], p[l])
        }
    }
    return quad
}

// TL, TR, BR, BL: clockwise on screen, starting nearest the top left
private fun ordered(q: List<Pt>): List<Pt> {
    val cx = q.sumOf { it.x } / q.size
    val cy = q.sumOf { it.y } / q.size
    val sorted = q.sortedBy { atan2(it.y - cy, it.x - cx) }
    val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
    return List(4) { sorted[(start + it) % 4] }
}

private fun refine(q: List<Pt>, outline: List<Pt>, diagonal: Double): List<Pt> {
    val tolerance = max(2.0, diagonal * .015)
    val lines = List(4) { i ->
        val a = q[i]
        val b = q[(i + 1) % 4]
        val length = dist(a, b)
        if (length < 8) return@List null
        val dx = (b.x - a.x) / length
        val dy = (b.y - a.y) / length
        // the middle of each side only, rounded or folded corners would bend the fit
        val near = outline.filter { p ->
            val along = ((p.x - a.x) * dx + (p.y - a.y) * dy) / length
            along in .12..0.88 && abs((p.y - a.y) * dx - (p.x - a.x) * dy) <= tolerance
        }
        if (near.size < 12) null else fitLine(near)
    }
    return List(4) { i ->
        val before = lines[(i + 3) % 4]
        val after = lines[i]
        val p = if (before != null && after != null) intersect(before, after) else null
        if (p != null && dist(p, q[i]) < diagonal * .05) p else q[i]
    }
}

private fun fitLine(points: List<Pt>): Line {
    val mx = points.sumOf { it.x } / points.size
    val my = points.sumOf { it.y } / points.size
    var sxx = 0.0
    var sxy = 0.0
    var syy = 0.0
    for (p in points) {
        val x = p.x - mx
        val y = p.y - my
        sxx += x * x
        sxy += x * y
        syy += y * y
    }
    val angle = .5 * atan2(2 * sxy, sxx - syy)
    return Line(mx, my, cos(angle), sin(angle))
}

private fun intersect(a: Line, b: Line): Pt? {
    val det = a.dx * b.dy - a.dy * b.dx
    if (abs(det) < 1e-3) return null
    val s = ((b.x - a.x) * b.dy - (b.y - a.y) * b.dx) / det
    return Pt(a.x + s * a.dx, a.y + s * a.dy)
}

private fun plausible(q: List<Pt>): Boolean {
    var sign = 0
    for (i in 0..3) {
        val a = q[(i + 3) % 4]
        val b = q[i]
        val c = q[(i + 1) % 4]
        val turn = cross(a, b, c)
        val s = if (turn > 0) 1 else if (turn < 0) -1 else return false
        if (sign != 0 && s != sign) return false
        sign = s
        val cosine = ((a.x - b.x) * (c.x - b.x) + (a.y - b.y) * (c.y - b.y)) / (dist(a, b) * dist(c, b))
        // 30° to 150°, steeper than a phone held over a desk would give
        if (!(acos(cosine.coerceIn(-1.0, 1.0)) in .52..2.62)) return false
    }
    return true
}

private fun contains(q: List<Pt>, x: Double, y: Double): Boolean {
    for (i in 0..3) {
        val a = q[i]
        val b = q[(i + 1) % 4]
        if ((b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x) < 0) return false
    }
    return true
}
