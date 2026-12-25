package ie.semyon.franken

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun folderPicker(b: Browser, selected: (String) -> Unit): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { b.activity.contentResolver.keepFolder(uri) }
            .onSuccess(selected).onFailure { b.message = "Choose a writable folder" }
    }
    return { picker.launch(null) }
}

@Composable
fun filePicker(b: Browser, vararg types: String, selected: (List<Download>) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { b.describeFiles(uris)?.let(selected) }
    }
    return { picker.launch(types.toList().ifEmpty { listOf("*/*") }.toTypedArray()) }
}

private suspend fun Browser.describeFiles(uris: List<Uri>): List<Download>? {
    if (uris.size > 200) {
        message = "Select up to 200 files"
        return null
    }
    return runCatching { withContext(Dispatchers.IO) { uris.distinct().map { activity.contentResolver.describe(it) } } }
        .onFailure { message = "Couldn’t open the selected files" }.getOrNull()
}

private enum class FileTask(val label: String, val icon: ImageVector, private val kind: String) {
    // the grid shows Open files as its header and the rest as tiles, in this order
    OPEN_FILES("Open files", Icons.Outlined.FolderOpen, ""),
    EDIT_PDF("Edit PDF", Icons.Outlined.PictureAsPdf, "PDF"),
    MERGE_PDFS("Merge PDFs", Icons.AutoMirrored.Outlined.CallMerge, "PDF"),
    SCAN_DOCUMENT("Scan document", Icons.Outlined.DocumentScanner, "PDF"),
    PHOTOS_TO_PDF("Photos to PDF", Icons.Outlined.PhotoLibrary, "photo"),
    EDIT_PHOTO("Edit photo", Icons.Outlined.Crop, "photo"),
    TRIM_VIDEO("Trim video", Icons.Outlined.ContentCut, "video");

    fun accepts(file: Download) = when (this) {
        EDIT_PDF, MERGE_PDFS, SCAN_DOCUMENT -> file.isPdf
        PHOTOS_TO_PDF, EDIT_PHOTO -> file.isImage
        TRIM_VIDEO -> file.isVideo
        OPEN_FILES -> true
    }

    fun wrongKind(skipped: Int, total: Int) = when {
        skipped == total -> "Choose a $kind"
        skipped == 1 -> "Left out 1 file that isn’t a $kind"
        else -> "Left out $skipped files that aren’t ${kind}s"
    }
}

// the system photo picker names items by media id, like 1000000036.jpg, which means nothing as a title or a
// saved copy's name. only its own URIs whose name is exactly that id are renamed, so real file names stay
private fun Download.pickerId(): Boolean {
    val uri = location
    return uri.authority == MediaStore.AUTHORITY && uri.pathSegments.firstOrNull()?.startsWith("picker") == true &&
        stem.isNotEmpty() && stem.all(Char::isDigit) && stem == uri.lastPathSegment
}

// named like scans, Photo 2026-12-20 0056.jpg, and numbered from the second so a multi-select never collides
private fun List<Download>.withPickerNames(): List<Download> {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))
    var renamed = 0
    return map { file ->
        val kind = when {
            !file.pickerId() -> return@map file
            file.isVideo -> "Video"
            file.isImage -> "Photo"
            else -> return@map file
        }
        renamed++
        val extension = file.extension.ifEmpty { MimeTypeMap.getSingleton().getExtensionFromMimeType(file.type).orEmpty() }
        val number = if (renamed > 1) " ($renamed)" else ""
        file.copy(name = fileName("$kind $stamp$number" + if (extension.isEmpty()) "" else ".$extension"))
    }
}

// matches the limit in pdfPages, so the host says it before the workspace fails to open
private const val MERGE_LIMIT = 24

// owns the pickers so a caller can ask for a task and then go away, like a menu that closes on tap.
// keep it composed until the picker returns, then it opens the right file workspace
@Composable
private fun FileTaskHost(b: Browser, request: FileTask?, handled: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<FileTask?>(null) }
    // the tab can change while a picker is up, so privacy is decided when the task starts
    var pendingPrivate by rememberSaveable { mutableStateOf(false) }
    // a single PDF picked for Merge PDFs waits here for the rest. ordering is done in the editor's Combined PDF sheet
    var held by remember { mutableStateOf<List<Download>>(emptyList()) }
    var heldPrivate by remember { mutableStateOf(false) }
    val viewingPrivate = b.active?.private == true
    val locked = viewingPrivate && b.store.settings.lockPrivate && !b.activity.privateUnlocked
    val scan = rememberDocumentScanner(b)
    fun open(files: List<Download>, private: Boolean) {
        val current = b.fileSession
        when {
            current == null -> b.fileSession = FileSession(files, private)
            // a private editor behind a normal tab is out of composition, so it has nothing unsaved. its copied
            // input would otherwise be left behind, the same as when another app hands over a file
            current.private && !viewingPrivate -> {
                b.fileSession = FileSession(files, private)
                current.temporary?.let { input -> CoroutineScope(Dispatchers.IO).launch { input.deleteRecursively() } }
            }
            // an editor that's showing may have unsaved changes, and only it can ask about them
            else -> b.message = "Close the open file first"
        }
    }
    fun picked(uris: List<Uri>, visual: Boolean = false) {
        val task = pending ?: return
        val startedPrivate = pendingPrivate
        pending = null
        if (uris.isEmpty()) return
        scope.launch {
            val files = (b.describeFiles(uris) ?: return@launch).let { if (visual) it.withPickerNames() else it }
            val now = b.active?.private == true
            // files picked for a private tab that has since been left or closed are dropped rather than opened outside it
            if (startedPrivate && !now) return@launch
            val private = startedPrivate || now
            val usable = files.filter(task::accepts)
            if (usable.size < files.size) b.message = task.wrongKind(files.size - usable.size, files.size)
            if (usable.isEmpty()) return@launch
            if (task != FileTask.MERGE_PDFS) {
                open(usable, private)
                return@launch
            }
            val chosen = (held + usable).distinctBy { it.uri }
            when {
                chosen.size > MERGE_LIMIT -> b.message = "Merge up to $MERGE_LIMIT PDFs at a time"
                chosen.size < 2 -> {
                    held = chosen
                    heldPrivate = private
                }
                else -> {
                    held = emptyList()
                    open(chosen, private || heldPrivate)
                }
            }
        }
    }
    // single pickers for one-file tools, so a stray multi-select can't turn a trim into a ZIP
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked(listOfNotNull(it)) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked(it) }
    val media = rememberLauncherForActivityResult(PickVisualMedia()) { picked(listOfNotNull(it), visual = true) }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { picked(it, visual = true) }
    fun visual(type: PickVisualMedia.VisualMediaType, ordered: Boolean = false) =
        PickVisualMediaRequest.Builder().setMediaType(type).setOrderedSelection(ordered).build()
    fun start(task: FileTask) {
        pending = task
        pendingPrivate = b.active?.private == true
        try {
            when (task) {
                FileTask.EDIT_PDF -> document.launch(arrayOf("application/pdf"))
                FileTask.MERGE_PDFS -> documents.launch(arrayOf("application/pdf"))
                FileTask.SCAN_DOCUMENT -> {
                    // the scanner opens its own result
                    pending = null
                    scan()
                }
                // numbered selection in the photo picker, so tap order becomes page order
                FileTask.PHOTOS_TO_PDF -> album.launch(visual(PickVisualMedia.ImageOnly, ordered = true))
                FileTask.EDIT_PHOTO -> media.launch(visual(PickVisualMedia.ImageOnly))
                FileTask.TRIM_VIDEO -> media.launch(visual(PickVisualMedia.VideoOnly))
                FileTask.OPEN_FILES -> documents.launch(arrayOf("*/*"))
            }
        } catch (_: ActivityNotFoundException) {
            pending = null
            b.message = if (task == FileTask.SCAN_DOCUMENT) "No document scanner on this phone" else "No file picker on this phone"
        }
    }
    LaunchedEffect(request) {
        if (request != null) {
            start(request)
            handled()
        }
    }
    // leaving private browsing forgets a private file that was waiting for a second PDF
    LaunchedEffect(viewingPrivate) { if (heldPrivate && !viewingPrivate) held = emptyList() }
    val waiting = held.singleOrNull()
    if (waiting != null && (!heldPrivate || viewingPrivate && !locked)) {
        AddPdfsSheet(waiting, heldPrivate, add = { start(FileTask.MERGE_PDFS) },
            edit = { held = emptyList(); open(listOf(waiting), heldPrivate || viewingPrivate) }) { held = emptyList() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPdfsSheet(file: Download, private: Boolean, add: () -> Unit, edit: () -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        properties = ModalBottomSheetProperties(securePolicy = if (private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Text("Merge PDFs", Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            FileTitle(file, size(file.size), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            FileHint("Add at least one more PDF to merge with this one. In the file picker, long-press a file to choose several at once.",
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = edit) { Text("Edit this PDF") }
                Button(onClick = add) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add PDFs")
                }
            }
        }
    }
}

@Composable
private fun FileTaskGrid(start: (FileTask) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // six tasks fit three across on ordinary phones and two across on narrow screens or with large text
        val columns = if (maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val open = FileTask.OPEN_FILES
            Surface(onClick = { start(open) }, modifier = Modifier.fillMaxWidth().semantics { role = Role.Button },
                shape = RoundedCornerShape(18.dp), color = c.surfaceContainerHigh) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(open.icon, null, Modifier.size(20.dp), tint = c.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(open.label, style = MaterialTheme.typography.labelLarge)
                        Text("Any file, or several at once", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            FileTask.entries.filter { it != open }.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { task -> FileTaskTile(task, Modifier.weight(1f).fillMaxHeight()) { start(task) } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun FileTaskTile(task: FileTask, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.semantics { role = Role.Button }, shape = RoundedCornerShape(18.dp),
        color = c.surfaceContainerHigh) {
        Column(Modifier.heightIn(min = 84.dp).padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(36.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(task.icon, null, Modifier.size(20.dp), tint = c.onPrimaryContainer)
            }
            Spacer(Modifier.height(8.dp))
            Text(task.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun DownloadConfirmation(b: Browser, prompt: DownloadPrompt) = key(prompt) {
    val queue = b.transfers
    val item = prompt.item
    var name by remember { mutableStateOf(item.name) }
    var folder by remember { mutableStateOf(item.folder) }
    val choose = folderPicker(b) { folder = it }
    val collision = (prompt.collision || prompt.duplicate != null) && fileName(name) == item.name && folder == item.folder
    val chooseFirst = Build.VERSION.SDK_INT < 29 && folder.isEmpty()
    val cancel = { queue.decline(prompt) }
    val canReplace = collision && prompt.duplicate != null && !item.private && !prompt.collision
    AlertDialog(
        onDismissRequest = cancel,
        properties = DialogProperties(securePolicy = if (item.private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
        title = { Text(if (collision) "File already exists" else if (item.private) "Save outside private browsing?" else "Save as") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (item.private) Text("This file will stay on your phone after you close private tabs. Franken won’t keep it in download history.")
                if (collision) Text("Change the name or keep both files.")
                PlainField(name, { name = it }, "File name", Modifier.fillMaxWidth())
                // pulled back by the button's own padding so the icon lines up with the field
                TextButton(onClick = choose, Modifier.offset(x = (-12).dp)) {
                    Icon(Icons.Outlined.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (chooseFirst) "Choose a folder" else folderLabel(folder))
                }
                if (folder.isNotEmpty() && Build.VERSION.SDK_INT >= 29) TextButton(onClick = { folder = "" }, Modifier.offset(x = (-12).dp)) { Text("Use Downloads") }
            }
        },
        confirmButton = {
            val keep = @Composable {
                TextButton(onClick = { queue.accept(prompt, name, folder, replace = false) }, enabled = name.isNotBlank() && !chooseFirst) {
                    Text(if (collision) "Keep both" else "Save")
                }
            }
            // three choices don't fit one line at large font sizes, so they stack, right-aligned, main choice first
            if (canReplace) Column(horizontalAlignment = Alignment.End) {
                keep()
                TextButton(onClick = { queue.accept(prompt, name, folder, replace = true) }) {
                    Text("Replace", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = cancel) { Text("Cancel") }
            } else keep()
        },
        dismissButton = if (canReplace) null else ({ TextButton(onClick = cancel) { Text("Cancel") } }),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            content()
        }
    }
}

@Composable
private fun FileBadge(icon: ImageVector) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.size(42.dp).background(c.primaryContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = c.onPrimaryContainer, modifier = Modifier.size(22.dp))
    }
}

val Download.icon: ImageVector get() = when {
    isApk -> Icons.Outlined.Android
    isPdf -> Icons.Outlined.PictureAsPdf
    isImage -> Icons.Outlined.Image
    isZip -> Icons.Outlined.FolderZip
    isVideo -> Icons.Outlined.Movie
    isAudio -> Icons.Outlined.MusicNote
    else -> Icons.Outlined.Description
}

@Composable
fun FileTitle(file: Download, detail: String = "${size(file.size)} · ${ago(file.time)}", modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        FileBadge(file.icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun DownloadsPage(b: Browser, modifier: Modifier, onBack: () -> Unit) {
    val queue = b.transfers
    val c = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var options by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Download?>(null) }
    var transfer by remember { mutableStateOf<Transfer?>(null) }
    var task by remember { mutableStateOf<FileTask?>(null) }
    FileTaskHost(b, task) { task = null }
    // android owns this and doesn't say when it changes. its dialog and settings pages both end in a resume
    var notifications by remember { mutableStateOf(b.activity.downloadNotificationsOn()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notifications = b.activity.downloadNotificationsOn() }
    val files = b.store.downloads.filter { it.name.contains(filter, true) }
    val active = queue.items.filter { !it.private || b.active?.private == true && (!b.store.settings.lockPrivate || b.activity.privateUnlocked) }
    val empty = active.isEmpty() && b.store.downloads.isEmpty()
    val tools = !search
    val savedHeading = files.isNotEmpty() && (active.isNotEmpty() || tools)
    val list = rememberLazyListState()
    // a first transfer inserts a heading as well as a row, and searching hides the tools and saved heading
    val rows = files.size + active.size + (if (active.isEmpty()) 0 else 1) + (if (tools) 1 else 0) + (if (savedHeading) 1 else 0)
    var previousCount by remember { mutableIntStateOf(rows) }
    LaunchedEffect(files.firstOrNull()?.uri, active.firstOrNull()?.id, filter, rows) {
        val inserted = (rows - previousCount).coerceAtLeast(1)
        if (list.firstVisibleItemIndex <= inserted || filter.isNotEmpty()) list.scrollToItem(0)
        previousCount = rows
    }
    fun endSearch() {
        focusManager.clearFocus()
        filter = ""
        search = false
    }
    fun back() = if (search) endSearch() else onBack()
    // composed after the settings screen's own handler, so while searching Back clears the search first
    BackHandler(enabled = search, onBack = ::endSearch)
    Column(modifier.fillMaxWidth().imePadding()) {
        // the page's only header, laid out like the settings screen's so the two read as one app
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = ::back)
            if (search) {
                val focus = remember { FocusRequester() }
                PlainField(filter, { filter = it }, "Search files", Modifier.weight(1f).padding(horizontal = 4.dp).focusRequester(focus),
                    onGo = { focusManager.clearFocus() })
                LaunchedEffect(focus) { focus.requestFocus() }
            } else {
                Text("Files", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!empty) BarButton(Icons.Outlined.Search, "Search files") { search = true }
            }
            BarButton(Icons.Outlined.Tune, "Download settings") { options = true }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (active.isNotEmpty()) {
                item(key = "in-progress") {
                    Column {
                        Row(Modifier.padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("In progress", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                            val canPause = active.any {
                                it.state == TransferState.ACTIVE && it.canResume || it.state == TransferState.QUEUED ||
                                    it.state == TransferState.WAITING || it.state == TransferState.RETRY
                            }
                            if (canPause || active.any { it.state == TransferState.PAUSED }) {
                                TextButton(onClick = { if (canPause) queue.pauseAll(active) else queue.resumeAll(active) }) {
                                    Text(if (canPause) "Pause all" else "Resume all")
                                }
                            }
                        }
                        // goes with the transfer. private browsing never brings it up
                        val transferring = active.any { !it.private && (it.state == TransferState.ACTIVE || it.state == TransferState.RETRY) }
                        if (!notifications && transferring && b.active?.private != true) {
                            TextButton(onClick = { b.changeDownloadNotifications {} }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Icon(Icons.Outlined.Notifications, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Turn on download notifications")
                            }
                        }
                    }
                }
                items(active, key = { it.id }) { item -> TransferRow(queue, item) { transfer = item } }
            }
            if (tools) item(key = "tools") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (active.isEmpty()) 0.dp else 18.dp, bottom = 6.dp)) {
                    Text("Tools", Modifier.padding(start = 4.dp, bottom = 10.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                    FileTaskGrid({ task = it })
                }
            }
            if (savedHeading) item(key = "saved") {
                Text("Saved files", Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall)
            }
            if (empty) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(28.dp), tint = c.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Text("No files yet", style = MaterialTheme.typography.titleMedium)
                    Text("Files you download and edits you save show up here.", Modifier.padding(top = 4.dp), color = c.onSurfaceVariant,
                        textAlign = TextAlign.Center)
                }
            }
            if (search && files.isEmpty()) item { Text("No matching files", Modifier.padding(20.dp), color = c.onSurfaceVariant) }
            items(files, key = { it.uri }) { file ->
                Row(Modifier.fillMaxWidth().clickable { b.fileSession = FileSession(listOf(file), b.active?.private == true) }
                    .padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileTitle(file, modifier = Modifier.weight(1f))
                    BarButton(Icons.Outlined.MoreHoriz, "Options for ${file.name}") { selected = file }
                }
            }
        }
    }
    if (options) DownloadOptions(b, notifications) { options = false }
    transfer?.takeIf { it in active }?.let { TransferSheet(queue, it) { transfer = null } }
    selected?.let { DownloadActions(b, it) { selected = null } }
}

// progress and completion share one channel, which android can switch off while the app itself stays allowed.
// it doesn't exist until the first download, and starts switched on
private fun MainActivity.downloadNotificationsOn(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(DOWNLOAD_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

// only ever from a tap. android's own dialog while it will still show one, otherwise the settings page with the switch.
// failed runs when no settings page opens, so a sheet can get out of the way of the message
private fun Browser.changeDownloadNotifications(failed: () -> Unit) {
    val permission = Manifest.permission.POST_NOTIFICATIONS
    if (Build.VERSION.SDK_INT < 33 || activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
        return openNotificationSettings(failed)
    }
    val declinedOnce = activity.shouldShowRequestPermissionRationale(permission)
    activity.requestAndroidPermissions(listOf(permission)) { allowed ->
        // also answered when the activity is going away
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@requestAndroidPermissions
        // android only reports a rationale between the first refusal and the last. none on either side means it
        // refused without asking, so settings is the only way left. anything else was an answer to the dialog
        val refusedSilently = !allowed && !declinedOnce && !activity.shouldShowRequestPermissionRationale(permission)
        if (refusedSilently || allowed && !activity.downloadNotificationsOn()) openNotificationSettings(failed)
    }
}

private fun Browser.openNotificationSettings(failed: () -> Unit) {
    val manager = activity.getSystemService(NotificationManager::class.java)
    // the channel's page can't switch it on while the whole app is off, and closes itself when there's no channel yet
    val channel = manager.areNotificationsEnabled() && manager.getNotificationChannel(DOWNLOAD_CHANNEL) != null
    val pages = listOfNotNull(
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, DOWNLOAD_CHANNEL).takeIf { channel },
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
    )
    if (pages.none { runCatching { activity.startActivity(it) }.isSuccess }) {
        failed()
        message = "Couldn’t open Android’s notification settings"
    }
}

@Composable
private fun DownloadOptions(b: Browser, notifications: Boolean, close: () -> Unit) {
    val queue = b.transfers
    val pick = folderPicker(b, queue::setDestination)
    FileSheet("Download settings", close) {
        Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(end = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { InfoRow("Save to", if (queue.needsFolder) "Choose a folder" else folderLabel(queue.folder)) }
            Icon(Icons.Outlined.FolderOpen, null)
        }
        if (queue.folder.isNotEmpty() && Build.VERSION.SDK_INT >= 29) SheetRow("Use normal Downloads") { queue.setDestination("") }
        SwitchRow("Ask where to save", "Choose a name and folder each time", queue.ask, queue::setAskEachTime)
        SwitchRow("Wi-Fi only", "Wait for Wi-Fi before transferring files", queue.wifiOnly, queue::setWifi)
        // android has the switch, so this shows the state and leads there
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (notifications) "open Android settings" else "turn on", role = Role.Button) {
                b.changeDownloadNotifications(failed = close)
            }.padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Download notifications", fontSize = 15.sp)
                Text("Progress and completion", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Text(if (notifications) "On" else "Off", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SheetRow("Show in Files") { b.showFolder(queue.folder); close() }
    }
}

@Composable
private fun TransferRow(queue: Transfers, item: Transfer, details: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(20.dp))
        .clickable(onClick = details), shape = RoundedCornerShape(20.dp), color = c.surfaceContainer) {
        Column(Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (item.private) "Private download" else item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.statusLabel(), fontSize = 12.sp, color = c.onSurfaceVariant)
                }
                when {
                    item.state == TransferState.ACTIVE && item.canResume -> BarButton(Icons.Outlined.Pause, "Pause") { queue.pause(item) }
                    item.state == TransferState.PAUSED -> BarButton(Icons.Outlined.PlayArrow, "Resume") { queue.resume(item) }
                    else -> BarButton(Icons.Outlined.MoreHoriz, "Download options", onClick = details)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (item.total > 0) LinearProgressIndicator(progress = { (item.received.toFloat() / item.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(end = 6.dp))
            else if (item.state == TransferState.ACTIVE) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TransferSheet(queue: Transfers, item: Transfer, close: () -> Unit) {
    var link by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    val restart = item.state == TransferState.RESTART || !item.canResume
    val idle = item.state in listOf(TransferState.LINK, TransferState.RESTART, TransferState.PAUSED, TransferState.FAILED)
    FileSheet(if (item.private) "Private download" else item.name, close) {
        if (item.state == TransferState.SAVING) {
            InfoRow("Saving", folderLabel(item.folder))
            return@FileSheet
        }
        InfoRow(item.statusLabel(), when {
            item.complete -> "The transfer finished. The file still needs to be saved."
            item.reason.isNotBlank() && item.reason != item.statusLabel() -> item.reason
            item.canResume && item.connections > 1 -> "Resumable · ${item.connections} parts"
            item.canResume -> "Resumable"
            item.url.isEmpty() -> "One-time file. Return to the page if it stops."
            else -> "Restart only. This server doesn’t offer a safe resume."
        })
        if (editing) {
            PlainField(link, { link = it }, "New download link", Modifier.fillMaxWidth().padding(horizontal = 20.dp), KeyboardType.Uri)
            TextButton(onClick = { queue.resume(item, restart, link); close() }, enabled = downloadLink(link).isNotBlank(),
                modifier = Modifier.padding(start = 18.dp)) { Text(if (restart) "Start again" else "Verify and resume") }
        } else {
            if (idle) {
                if (item.state == TransferState.PAUSED || item.complete || !restart && item.state == TransferState.FAILED) {
                    SheetRow(if (item.state == TransferState.PAUSED) "Resume" else "Try again") { queue.resume(item); close() }
                }
                if (item.url.isNotBlank() && !item.complete) {
                    SheetRow("Refresh link") { editing = true }
                    SheetRow("Restart from the beginning") { queue.resume(item, restart = true); close() }
                }
            } else if (item.state != TransferState.STOPPING) {
                if (item.state != TransferState.ACTIVE || item.canResume) SheetRow("Pause") { queue.pause(item); close() }
                if (queue.items.size > 1) {
                    SheetRow("Move to front") { queue.prioritise(item, true); close() }
                    SheetRow("Move to end") { queue.prioritise(item, false); close() }
                }
            }
            SheetRow("Cancel download", danger = true) { queue.cancel(item); close() }
        }
    }
}

@Composable
private fun FileNameDialog(title: String, initial: String, close: () -> Unit, done: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close, title = { Text(title) },
        text = { PlainField(name, { name = it }, "File name", Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { done(fileName(name)) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmFileAction(title: String, description: String, label: String, close: () -> Unit, done: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton(onClick = done) { Text(label, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun DownloadActions(b: Browser, file: Download, close: () -> Unit) {
    val resolver = b.activity.contentResolver
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    fun forget() {
        b.store.downloads.remove(file)
        b.store.flush()
    }
    fun move(folder: String) {
        saving = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val copy = resolver.saveCopy(file.name, file.mime, folder) { out ->
                        resolver.read(file).use { it.copyTo(out, 96 * 1024) }.also { bytes ->
                            if (file.size >= 0 && file.size != bytes) throw IOException()
                        }
                    }
                    val removed = moving && copy.uri != file.uri && resolver.removeFile(file.location)
                    copy.copy(source = file.source, anonymous = file.anonymous) to removed
                }
            }
            result.onSuccess { (copy, removed) ->
                if (removed) forget()
                b.store.record(copy)
                b.message = when {
                    removed -> "Moved to ${folderLabel(folder)}"
                    moving -> "Saved a copy. Couldn’t remove the original"
                    else -> "Saved ${copy.name}"
                }
            }.onFailure { b.message = "Couldn’t copy the file. The original is unchanged." }
            close()
        }
    }
    val choose = folderPicker(b, ::move)
    if (renaming) return FileNameDialog("Rename", file.name, close) { name ->
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { resolver.renameFile(file, name) } }
                .onSuccess { renamed ->
                    val index = b.store.downloads.indexOf(file)
                    if (index >= 0) b.store.downloads[index] = renamed
                    b.store.flush()
                }
                .onFailure { b.message = "Couldn’t rename this file" }
            close()
        }
    }
    if (deleting) return ConfirmFileAction("Delete file?", "${file.name} will be deleted from your phone.", "Delete", close) {
        scope.launch {
            if (withContext(Dispatchers.IO) { resolver.removeFile(file.location) }) forget()
            else b.message = "Couldn’t delete this file. You can still remove it from history."
            close()
        }
    }
    FileSheet(file.name, { if (!saving) close() }) {
        if (saving) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(24.dp))
            return@FileSheet
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            val padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            // never when a download finishes, only from a tap here or on the row
            if (file.isApk) TextButton(onClick = { b.installApk(file); close() }, contentPadding = padding) { Text("Install") }
            else TextButton(onClick = { b.openDownload(file); close() }, contentPadding = padding) { Text("Open with") }
            TextButton(onClick = { b.openDownload(file, share = true); close() }, contentPadding = padding) { Text("Share") }
            if (file.source.isNotEmpty()) TextButton(onClick = { b.transfers.redownload(file, b.active?.private == true); close() }, contentPadding = padding) {
                Text("Redownload")
            }
        }
        HorizontalDivider()
        SheetRow("Rename") { renaming = true }
        SheetRow("Move to folder") { moving = true; choose() }
        if (file.folder.isNotEmpty() && Build.VERSION.SDK_INT >= 29) SheetRow("Move to Downloads") { moving = true; move("") }
        SheetRow("Save a copy to…") { moving = false; choose() }
        SheetRow("Show in folder") { b.showFolder(file.folder); close() }
        HorizontalDivider()
        SheetRow("Remove from history") { forget(); b.message = "File kept on your phone"; close() }
        SheetRow("Delete file", danger = true) { deleting = true }
    }
}
