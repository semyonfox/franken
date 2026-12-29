package ie.semyon.franken

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.min

private enum class PdfPanel { PAGES, TEXT, FORM, SIGN, COMPRESS, SPLIT, MORE }
private val previewDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
private fun previewOf(page: PdfPage, edge: Int, failure: () -> Unit): Bitmap? {
    val rotation = page.rotation
    val input = page.input.preview
    // the last render stays up while a new form preview draws, so applying a form doesn't blank the page
    var shown by remember(page) { mutableStateOf<Pair<Int, Bitmap>?>(null) }
    LaunchedEffect(page, input, rotation) {
        try {
            shown = rotation to withContext(previewDispatcher) { page.render(edge, rotation) }
        } catch (_: Exception) {
            ensureActive()
            // an older form preview is deleted once a newer one replaces it
            if (page.input.preview == input) failure()
        }
    }
    return shown?.takeIf { it.first == rotation }?.second
}

private fun sourceLetter(n: Int) = if (n in 0..25) ('A' + n).toString() else "${n + 1}"

@Composable
private fun SourceBadge(n: Int) {
    val c = MaterialTheme.colorScheme
    val (fill, ink) = when (n.mod(3)) {
        0 -> c.primaryContainer to c.onPrimaryContainer
        1 -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.secondaryContainer to c.onSecondaryContainer
    }
    Box(Modifier.size(22.dp).background(fill, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(sourceLetter(n), color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
internal fun ColumnScope.PdfTools(work: FileWork) {
    val pages = remember { mutableStateListOf<PdfPage>() }
    // every PDF in the order it was opened, so a file keeps its letter when its pages move
    val opened = remember { mutableStateListOf<PdfSource>() }
    val names = remember { mutableStateMapOf<PdfSource, String>() }
    // answers typed into the form sheet that aren't on the page yet
    val drafts = remember { mutableStateMapOf<PdfSource, SnapshotStateList<String>>() }
    val sources by remember { derivedStateOf { pages.map { it.input }.distinct() } }
    var selected by remember { mutableStateOf<PdfPage?>(null) }
    var panel by remember { mutableStateOf<PdfPanel?>(null) }
    var form by remember { mutableStateOf<PdfSource?>(null) }
    var notice by remember { mutableStateOf("") }
    fun add(inputs: List<Download>) {
        val existing = pages.size
        work.run("Opening PDF", opening = existing == 0, operation = { work.pdfPages(inputs, existing) }) { added ->
            // pdfPages returns one source per input, in input order
            added.map { it.input }.distinct().forEachIndexed { i, source -> names[source] = inputs.getOrNull(i)?.name ?: "PDF" }
            opened.addAll(added.map { it.input }.distinct())
            pages.addAll(added)
            selected = added.first()
            if (opened.size > 1) {
                work.changed = true
                panel = PdfPanel.PAGES
            }
        }
    }
    LaunchedEffect(work) { add(work.files) }
    val page = selected ?: return
    val position = pages.indexOf(page)
    val merged = sources.size > 1
    val preview = previewOf(page, 1800) { work.error = "Couldn’t display this page." }
    var pen by remember(page) { mutableStateOf(Pen.MOVE) }
    var selection by remember(page) { mutableIntStateOf(-1) }
    val mark = page.marks.getOrNull(selection)
    val picker = filePicker(work.b, "application/pdf") { add(it) }
    val stem = work.source.stem
    val c = MaterialTheme.colorScheme
    fun nameOf(source: PdfSource) = names[source] ?: "PDF"
    fun addPdf() {
        panel = null
        picker()
    }
    fun place(bitmap: Bitmap, width: Float) {
        panel = null
        val ratio = (preview?.let { it.width.toFloat() / it.height } ?: .7f) * bitmap.height / bitmap.width
        val w = min(width, .65f / ratio)
        val h = w * ratio
        page.marks.add(Stamp(bitmap, (1f - w) / 2f, (1f - h) / 2f, w, h))
        pen = Pen.MOVE
        selection = page.marks.lastIndex
        work.changed = true
    }
    fun savePages(rows: List<PdfPage>, suffix: String) {
        panel = null
        work.create(work.source.copyName(suffix, "pdf"), "application/pdf") { output -> work.writePdf(rows, output) }
    }
    fun saveAll() {
        notice = ""
        savePages(pages.toList(), if (merged) "merged" else "edited")
    }
    fun split(groups: List<List<PdfPage>>) {
        panel = null
        work.run("Splitting pages", operation = {
            groups.mapIndexed { i, group ->
                val output = File(work.dir, fileName("$stem-${i + 1}.pdf"))
                work.writePdf(group, output)
                work.progress = (i + 1f) / groups.size
                Export(output, "application/pdf")
            }
        }) { work.export = it }
    }
    fun openForm() {
        val source = page.input.takeIf { it.fields.isNotEmpty() } ?: sources.firstOrNull { it.fields.isNotEmpty() } ?: return
        // show the page the answers land on, as far as a source can tell
        if (source !== page.input) selected = pages.first { it.input === source }
        if (source !in drafts) drafts[source] = source.fields.map { it.value }.toMutableStateList()
        form = source
        panel = PdfPanel.FORM
    }
    fun cancelForm(source: PdfSource) {
        drafts.remove(source)
        panel = null
    }
    fun unapplied(source: PdfSource): Boolean {
        val draft = drafts[source] ?: return false
        return source.fields.indices.any { draft[it] != source.fields[it].value }
    }
    // swiping the sheet away must not fill the form, and must not lose what was typed either
    fun closeForm(source: PdfSource) {
        if (!unapplied(source)) return cancelForm(source)
        // so leaving the PDF asks first
        work.changed = true
        panel = null
    }
    fun applyForm(source: PdfSource) {
        if (work.busy.isNotEmpty()) return
        val answers = drafts[source]?.toList()
        val before = source.fields.map { it.value }
        panel = null
        if (answers == null || answers == before) {
            drafts.remove(source)
            return
        }
        source.fields.forEachIndexed { i, field -> field.value = answers[i] }
        work.run("Filling form", operation = {
            try {
                work.formPreview(source)
            } catch (e: Throwable) {
                // saving reads the field values, so they go back to what the page shows. the answers stay in the sheet to retry
                withContext(NonCancellable + Dispatchers.Main) {
                    source.fields.forEachIndexed { i, field -> field.value = before[i] }
                    form = source
                    panel = PdfPanel.FORM
                }
                throw e
            }
        }) { file ->
            val previous = source.preview
            source.preview = file
            if (previous != source.file) previous.delete()
            drafts.remove(source)
            work.changed = true
            notice = "Answers applied. You can edit them until you save a copy."
        }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton(Icons.Outlined.ChevronLeft, "Previous page", enabled = position > 0) { selected = pages[position - 1] }
        TextButton(onClick = { panel = PdfPanel.PAGES }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(if (pages.size > 99) "${position + 1}/${pages.size}" else "${position + 1} of ${pages.size}", maxLines = 1)
        }
        BarButton(Icons.Outlined.ChevronRight, "Next page", enabled = position < pages.lastIndex) { selected = pages[position + 1] }
        Spacer(Modifier.weight(1f))
        BarButton(Icons.AutoMirrored.Outlined.Undo, "Undo annotation", enabled = page.marks.isNotEmpty()) {
            page.marks.removeAt(page.marks.lastIndex)
            selection = -1
        }
        SaveCopyButton(::saveAll)
    }
    if (merged) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceBadge(opened.indexOf(page.input))
        Text("${nameOf(page.input)} · page ${page.index + 1} of ${page.input.count}", Modifier.weight(1f).padding(start = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = { panel = PdfPanel.PAGES }) { Text("Arrange") }
    }
    // the toolbar's Save copy is the one save button, this only says what happened
    if (panel != PdfPanel.FORM && sources.any(::unapplied)) {
        FileHint("Your form answers aren’t filled in yet. Open Fill form to carry on.", Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
    } else if (notice.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = c.primary)
        Text(notice, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
    if (page.input.signed) FileHint("Edits produce a copy without certificate signatures.", Modifier.padding(horizontal = 18.dp))
    Box(Modifier.fillMaxWidth().weight(1f).background(c.surfaceVariant).padding(10.dp),
        contentAlignment = Alignment.Center) {
        if (preview == null) CircularProgressIndicator()
        else PageCanvas(page, preview, pen, selection, { selection = it }) { work.changed = true }
    }
    if (mark != null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FileHint("Drag to move")
            Slider(mark.width.coerceIn(.02f, .98f), { page.marks[selection] = mark.resize(it); work.changed = true },
                Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = "Annotation size" }, valueRange = .02f.. .98f)
            BarButton(Icons.Outlined.DeleteOutline, "Delete annotation") { page.marks.removeAt(selection); selection = -1 }
            TextButton(onClick = { selection = -1 }) { Text("Done") }
        }
    } else if (pen != Pen.MOVE) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            FileHint(if (pen == Pen.HIGHLIGHT) "Drag over the text to highlight it" else "Draw anywhere on the page", Modifier.weight(1f))
            TextButton(onClick = { pen = Pen.MOVE }) { Text("Done") }
        }
    }
    ToolsRow {
        FileTool(Icons.Outlined.Draw, "Sign", enabled = preview != null) { panel = PdfPanel.SIGN }
        if (sources.any { it.fields.isNotEmpty() }) FileTool(Icons.AutoMirrored.Outlined.Assignment, "Fill form", action = ::openForm)
        FileTool(Icons.Outlined.TextFields, "Text") { panel = PdfPanel.TEXT }
        FileTool(Icons.Outlined.Layers, "Pages") { panel = PdfPanel.PAGES }
        FileTool(Icons.Outlined.MoreHoriz, "More") { panel = PdfPanel.MORE }
    }
    when (panel) {
        PdfPanel.MORE -> FileSheet("PDF tools", { panel = null }) {
            SheetRow("Add tick") { place(textMark("✓", false), .066f) }
            SheetRow("Add date") { place(textMark(LocalDate.now().format(DateTimeFormatter.ofPattern("dd MMM yyyy")), false), .26f) }
            SheetRow("Highlight") { selection = -1; pen = Pen.HIGHLIGHT; panel = null }
            SheetRow("Draw") { selection = -1; pen = Pen.DRAW; panel = null }
            HorizontalDivider()
            SheetRow("Merge with another PDF", onClick = ::addPdf)
            SheetRow("Compress PDF") { panel = PdfPanel.COMPRESS }
        }
        PdfPanel.SIGN -> SignatureDialog(work, { panel = null }) { place(it, .35f) }
        PdfPanel.TEXT -> {
            var text by remember { mutableStateOf("") }
            AlertDialog(onDismissRequest = { panel = null }, title = { Text("Add text") },
                text = { PlainField(text, { text = it.take(300) }, "Text to place", Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = {
                    place(textMark(text, false), (.023f * text.length).coerceIn(.1f, .85f))
                }) { Text("Place") } },
                dismissButton = { TextButton(onClick = { panel = null }) { Text("Cancel") } })
        }
        PdfPanel.FORM -> {
            val source = form
            val draft = source?.let { drafts[it] }
            if (source != null && draft != null) {
                // mirrors writePdf: only a whole, unsigned single PDF keeps its untouched fields fillable
                val whole = !merged && pages.size == source.count && !source.signed
                FormSheet(source, if (merged) nameOf(source) else null, whole, draft,
                    { applyForm(source) }, { cancelForm(source) }) { closeForm(source) }
            }
        }
        PdfPanel.PAGES -> PagesSheet(work, pages, sources, page, { opened.indexOf(it) }, ::nameOf, { selected = it },
            { panel = null }, ::addPdf, { panel = PdfPanel.SPLIT }, { savePages(it, "pages") }, ::saveAll)
        PdfPanel.SPLIT -> FileSheet("Split PDF", { panel = null }) {
            if (position < pages.lastIndex) SheetRow("Split after page ${position + 1}") {
                split(listOf(pages.take(position + 1), pages.drop(position + 1)))
            }
            if (pages.size <= 100) SheetRow("One file per page") { split(pages.map { listOf(it) }) }
            else FileHint("Choose up to 100 pages to split individually.", Modifier.padding(24.dp))
        }
        PdfPanel.COMPRESS -> {
            var limit by remember { mutableStateOf("2") }
            val mb = limit.replace(',', '.').toDoubleOrNull()?.takeIf { it in .1..100.0 }
            AlertDialog(onDismissRequest = { panel = null }, title = { Text("Compress PDF") }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Make a copy smaller than this many MB.")
                    PlainField(limit, { limit = it }, "Size in MB", Modifier.fillMaxWidth(), KeyboardType.Decimal)
                    FileHint("If needed, pages become images. Text selection, links and editable fields will be lost on the copy.")
                }
            }, confirmButton = {
                TextButton(enabled = mb != null, onClick = {
                    val limitBytes = ((mb ?: return@TextButton) * 1_000_000).toLong() - 1
                    panel = null
                    val rows = pages.toList()
                    work.create(work.source.copyName("small", "pdf"), "application/pdf") {
                        work.compressPdf(rows, it, limitBytes)
                    }
                }) { Text("Compress") }
            }, dismissButton = { TextButton(onClick = { panel = null }) { Text("Cancel") } })
        }
        null -> Unit
    }
}

// generated forms often only have names like form1[0].page1[0].surname[0]
private val FormEntry.title get() =
    if (label != key) label else key.substringAfterLast('.').replace(Regex("""\[\d+]"""), "").ifBlank { key }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormSheet(
    source: PdfSource, name: String?, whole: Boolean, draft: SnapshotStateList<String>,
    apply: () -> Unit, cancel: () -> Unit, close: () -> Unit,
) {
    val fields = source.fields
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var find by remember { mutableStateOf("") }
    val query = find.trim()
    val shown = fields.indices.filter { query.isEmpty() || fields[it].title.contains(query, ignoreCase = true) }
    val changes = fields.indices.count { draft[it] != fields[it].value }
    val lastText = shown.lastOrNull { !fields[it].check && fields[it].options.isEmpty() }
    // only Apply fills the form. the default sheet insets include the keyboard, so the scrolling field list
    // shrinks above it while the Apply header stays on screen
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Fill form", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    val count = when (changes) {
                        0 -> "No changes yet"
                        1 -> "1 change"
                        else -> "$changes changes"
                    }
                    Text(listOfNotNull(name, count).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = cancel) { Text("Cancel") }
                Button(onClick = apply, enabled = changes > 0) { Text("Apply") }
            }
            FileHint(if (whole) "Saving a copy locks in your answers. Fields you leave alone stay fillable."
                else "Saving a copy locks in every field.",
                Modifier.padding(horizontal = 22.dp, vertical = 4.dp))
            if (fields.size > 12) {
                PlainField(find, { find = it }, "Find a field", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    onGo = { focus.clearFocus() })
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (i in shown) key(i) {
                    val field = fields[i]
                    val tint = if (draft[i] != field.value) c.primary else c.onSurface
                    when {
                        field.check -> Row(Modifier.fillMaxWidth().toggleable(draft[i] == "true", role = Role.Checkbox) {
                            draft[i] = it.toString()
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(draft[i] == "true", null)
                            Text(field.title, Modifier.padding(start = 8.dp), color = tint)
                        }
                        field.options.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(field.title, style = MaterialTheme.typography.labelLarge, color = tint)
                            var show by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { show = true }) {
                                    Text(draft[i].ifEmpty { "Choose" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                                    field.options.forEach { option ->
                                        DropdownMenuItem(text = { Text(option) }, onClick = { draft[i] = option; show = false })
                                    }
                                }
                            }
                        }
                        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // an empty field shows the same name as its placeholder, so the label only appears once there's an
                            // answer. it keeps its space so fields don't jump, and TalkBack reads the field's own description
                            Text(field.title, Modifier.alpha(if (draft[i].isEmpty()) 0f else 1f).clearAndSetSemantics {},
                                style = MaterialTheme.typography.labelLarge, color = tint)
                            PlainField(draft[i], { draft[i] = it }, field.title, Modifier.fillMaxWidth(),
                                onGo = { if (i == lastText) apply() else focus.moveFocus(FocusDirection.Next) })
                        }
                    }
                }
                if (shown.isEmpty()) FileHint("No fields match “$query”.")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PagesSheet(
    work: FileWork,
    pages: SnapshotStateList<PdfPage>,
    sources: List<PdfSource>,
    current: PdfPage,
    letter: (PdfSource) -> Int,
    name: (PdfSource) -> String,
    select: (PdfPage) -> Unit,
    close: () -> Unit,
    add: () -> Unit,
    split: () -> Unit,
    extract: (List<PdfPage>) -> Unit,
    saveAll: () -> Unit,
) {
    val chosen = remember { mutableStateListOf<PdfPage>() }
    val merged = sources.size > 1
    val start = pages.indexOf(current).coerceAtLeast(0)
    // merged sheets open on the file list unless the current page is further down. one row per file plus the pages label
    val state = rememberLazyListState(initialFirstVisibleItemIndex = if (start == 0) 0 else start + if (merged) sources.size + 1 else 0)
    val c = MaterialTheme.colorScheme
    fun move(page: PdfPage, by: Int) {
        val from = pages.indexOf(page)
        if (from < 0 || from + by !in pages.indices) return
        pages.add(from + by, pages.removeAt(from))
        work.changed = true
    }
    fun moveFile(source: PdfSource, by: Int) {
        val order = sources.toMutableList()
        val from = order.indexOf(source)
        if (from < 0 || from + by !in order.indices) return
        order.add(from + by, order.removeAt(from))
        // pages of each file stay in the order they had, gathered behind one another
        val grouped = order.flatMap { file -> pages.filter { it.input === file } }
        pages.clear()
        pages.addAll(grouped)
        work.changed = true
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (merged) "Combined PDF" else "Pages", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    FileHint(if (merged) "${pages.size} pages from ${sources.size} files" else if (pages.size == 1) "1 page" else "${pages.size} pages")
                }
                TextButton(onClick = close) { Text("Done") }
            }
            FileHint(if (merged) "Saved as one PDF in this order. Use the arrows or drag a handle to move pages or whole files."
                else "Drag the handle to reorder. Select pages to extract them. Add PDF puts another file’s pages after these.",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f), state = state) {
                if (merged) {
                    itemsIndexed(sources, key = { _, file -> "file:${file.file.name}" }) { i, file ->
                        val label = name(file)
                        val count = pages.count { it.input === file }
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            SourceBadge(letter(file))
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                FileHint(if (count == 1) "1 page" else "$count pages")
                            }
                            BarButton(Icons.Outlined.KeyboardArrowUp, "Move $label earlier", enabled = i > 0) { moveFile(file, -1) }
                            BarButton(Icons.Outlined.KeyboardArrowDown, "Move $label later", enabled = i < sources.lastIndex) { moveFile(file, 1) }
                        }
                    }
                    item(key = "pages") {
                        Text("Pages", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                            style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
                    }
                }
                itemsIndexed(pages, key = { _, row -> row.id }) { i, row ->
                    val thumb = previewOf(row, 200) {}
                    val from = if (merged) ", ${name(row.input)} page ${row.index + 1}" else ""
                    Row(Modifier.fillMaxWidth().height(92.dp).background(if (row === current) c.surfaceVariant else c.surface)
                        .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(row in chosen, { if (it) chosen.add(row) else chosen.remove(row) },
                            Modifier.semantics { contentDescription = "Select page ${i + 1}" })
                        Row(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "Show") { select(row) }
                            .semantics { contentDescription = "Page ${i + 1}$from" }, verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(50.dp).height(72.dp), contentAlignment = Alignment.Center) {
                                if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize())
                            }
                            Column(Modifier.padding(start = 10.dp).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${i + 1}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (merged) Row(verticalAlignment = Alignment.CenterVertically) {
                                    SourceBadge(letter(row.input))
                                    Text("p. ${row.index + 1}", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall,
                                        color = c.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        BarButton(Icons.Outlined.KeyboardArrowUp, "Move page ${i + 1} up", enabled = i > 0) { move(row, -1) }
                        BarButton(Icons.Outlined.KeyboardArrowDown, "Move page ${i + 1} down", enabled = i < pages.lastIndex) { move(row, 1) }
                        Box(Modifier.width(48.dp).fillMaxHeight().pointerInput(row) {
                            var dy = 0f
                            detectDragGestures(onDragStart = { dy = 0f }) { change, amount ->
                                change.consume()
                                dy += amount.y
                                if (abs(dy) > size.height * .6f) {
                                    val by = if (dy > 0) 1 else -1
                                    val target = pages.indexOf(row) + by
                                    if (target in pages.indices) {
                                        move(row, by)
                                        val item = target + if (merged) sources.size + 1 else 0
                                        if (state.layoutInfo.visibleItemsInfo.none { it.index == item }) state.requestScrollToItem(item)
                                        dy -= by * size.height
                                    }
                                }
                            }
                        }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.DragHandle, "Drag page ${i + 1}")
                        }
                    }
                }
            }
            if (merged) Button(onClick = saveAll, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text("Save as one PDF")
            }
            val targets = if (chosen.isEmpty()) listOf(current) else pages.filter { it in chosen }
            ToolsRow {
                FileTool(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") { targets.forEach { it.rotate() }; work.changed = true }
                FileTool(Icons.Outlined.DeleteOutline, "Delete", enabled = pages.size > targets.size) {
                    val remaining = pages.first { it !in targets }
                    if (current in targets) select(remaining)
                    pages.removeAll(targets.toSet())
                    chosen.clear()
                    work.changed = true
                }
                FileTool(Icons.Outlined.FileCopy, "Extract") { extract(targets) }
                FileTool(Icons.AutoMirrored.Outlined.CallSplit, "Split", enabled = pages.size > 1, action = split)
                FileTool(Icons.Outlined.Add, "Add PDF", action = add)
            }
        }
    }
}
