package ie.semyon.franken

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

// scan sessions hold raw camera photos in temporary, which only the scan editor should show or hand on
data class FileSession(val files: List<Download>, val private: Boolean = false, val temporary: File? = null, val scan: Boolean = false)
class ToolError(message: String) : IOException(message)

fun Throwable.toolMessage(): String = when (this) {
    is ToolError -> message.orEmpty()
    is SecurityException -> "Access expired. Open the file again from Files."
    is FileTooLarge, is OutOfMemoryError -> "This file is too large to edit on this phone."
    is java.io.FileNotFoundException -> "File unavailable. It may have been moved or deleted."
    is java.util.zip.ZipException -> "The archive is damaged or contains an unsafe path. Nothing was extracted."
    else -> "Couldn’t read or save this file. The original is unchanged."
}

data class Export(val file: File, val mime: String)

class FileWork(val b: Browser, val session: FileSession, private val scope: CoroutineScope) {
    val context = b.activity.applicationContext
    val resolver = context.contentResolver
    val files = session.files
    val source = files.first()
    val dir = File(context.cacheDir, "tool-work/${UUID.randomUUID()}")
    var busy by mutableStateOf("")
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf("")
    var openFailed by mutableStateOf(false)
        private set
    var changed by mutableStateOf(false)
    var export by mutableStateOf<List<Export>>(emptyList())
    var allowCancel by mutableStateOf(true)
    private var task: Job? = null

    fun close() {
        b.fileSession = null
    }

    fun cancel() {
        if (allowCancel) task?.cancel()
    }

    fun dispose() {
        val active = task
        active?.cancel()
        val releaseInput = session.temporary != b.fileSession?.temporary || b.activity.isDestroyed || b.activity.isFinishing
        CoroutineScope(Dispatchers.IO).launch {
            active?.join()
            dir.deleteRecursively()
            if (releaseInput) session.temporary?.deleteRecursively()
        }
    }

    fun <T> run(label: String, cancellable: Boolean = true, opening: Boolean = false, operation: suspend () -> T, done: (T) -> Unit) {
        if (task?.isActive == true) return
        busy = label
        progress = null
        allowCancel = cancellable
        task = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    operation()
                }
                done(result)
            } catch (e: CancellationException) {
                if (opening && b.fileSession === session) close()
                throw e
            } catch (e: Exception) {
                error = e.toolMessage()
            } catch (e: OutOfMemoryError) {
                error = e.toolMessage()
            } finally {
                openFailed = opening && error.isNotEmpty()
                busy = ""
            }
        }
    }

    fun create(name: String, mime: String, write: suspend (File) -> Unit) {
        run("Preparing copy", operation = {
            val file = File(dir, fileName(name))
            file.delete()
            write(file)
            if (!file.isFile || file.length() == 0L) throw ToolError("The copy was empty. Try a different format.")
            listOf(Export(file, mime))
        }) { export = it }
    }

    fun save(name: String, folder: String) {
        val outputs = export
        run("Saving", cancellable = false, operation = {
            val copies = mutableListOf<Download>()
            try {
                for ((i, output) in outputs.withIndex()) {
                    val target = if (outputs.size == 1) fileName(name) else output.file.name
                    copies += resolver.saveCopy(target, output.mime, folder) { out ->
                        output.file.inputStream().use { it.copyTo(out, 96 * 1024) }
                    }
                    progress = (i + 1f) / outputs.size
                }
            } catch (e: Throwable) {
                copies.forEach { resolver.removeFile(it.location) }
                throw e
            }
            copies
        }) { copies -> saved(copies, folder) }
    }

    fun saved(copies: List<Download>, folder: String) {
        // only files this session just wrote reach here. an empty extract mustn't forget an earlier saved copy
        if (copies.isNotEmpty()) b.uploads.noteSaved(copies, session.private)
        if (!session.private) {
            b.store.downloads.addAll(0, copies)
            b.store.flush()
        }
        b.message = when {
            session.private -> "Files saved outside private browsing"
            copies.size == 1 -> "Saved ${copies.first().name}"
            else -> "Saved ${copies.size} files to ${folderLabel(folder)}"
        }
        close()
    }

    fun share(output: Export, name: String) {
        run("Preparing to share", operation = {
            val folder = File(context.cacheDir, "tool-shares/${UUID.randomUUID()}")
            check(folder.mkdirs())
            val file = output.file.copyTo(File(folder, fileName(name)))
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            Download(file.name, uri.toString(), output.mime, file.length())
        }) { b.openDownload(it, share = true) }
    }
}

@Composable
fun ToolButton(icon: ImageVector, label: String, selected: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    val c = MaterialTheme.colorScheme
    TextButton(onClick = action, enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (selected) c.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (selected) c.onPrimaryContainer else c.onSurface,
        )) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1)
    }
}

@Composable
fun ToolsRow(content: @Composable RowScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), content = content)
    }
}

@Composable
internal fun SaveCopyButton(save: () -> Unit) {
    BoxWithConstraints {
        val labelWidth = with(LocalDensity.current) { 72.sp.toDp() }
        if (maxWidth >= labelWidth + 32.dp) {
            Button(onClick = save, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { Text("Save copy") }
        } else {
            FilledIconButton(onClick = save) { Icon(Icons.Outlined.SaveAs, "Save copy") }
        }
    }
}

@Composable
fun RowScope.FileTool(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Button, onClick = action)
        .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Spacer(Modifier.height(4.dp))
        Text(label, color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun FileHint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun FileWorkspace(b: Browser, session: FileSession, locked: Boolean) = key(session) {
    val scope = rememberCoroutineScope()
    val work = remember { FileWork(b, session, scope) }
    val file = work.source
    var more by remember { mutableStateOf(false) }
    var zip by remember { mutableStateOf(false) }
    var checksums by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var discard by remember { mutableStateOf(false) }
    var shareOriginal by remember { mutableStateOf(false) }
    val scan = session.scan
    val single = work.files.size == 1
    val title = if (scan) "Scan document" else if (single) file.name else "${work.files.size} files"
    fun close() {
        when {
            work.busy.isNotEmpty() -> work.cancel()
            work.changed -> discard = true
            else -> work.close()
        }
    }
    DisposableEffect(work) { onDispose { work.dispose() } }
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            securePolicy = if (session.private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
    ) {
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.background.luminance() > .5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                val bars = WindowCompat.getInsetsController(window, view)
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
            }
        }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(Icons.Outlined.Close, "Close file", onClick = ::close)
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    if (single && !scan && file.size > 0) FileHint(size(file.size))
                }
                // after edits the original isn't what's on screen, so it's never shared without saying so
                if (single && !scan) BarButton(Icons.Outlined.Share, "Share original") {
                    if (work.changed) shareOriginal = true else b.openDownload(file, share = true)
                }
                if (!scan) BarButton(Icons.Outlined.MoreHoriz, "File options") { more = true }
            }
            when {
                scan -> DocumentScan(work)
                work.files.all { it.isPdf } -> PdfTools(work)
                single && file.isImage -> ImageTools(work)
                single && file.isZip -> ZipTools(work)
                single && file.isDocument -> DocumentTools(work)
                single && (file.isVideo || file.isAudio) -> MediaTools(work)
                single || work.files.all { it.isImage } -> FileSelection(work) { zip = true }
                else -> MixedFiles(work) { zip = true }
            }
        }
        if (more) FileSheet(title, { more = false }) {
            if (single) {
                // an APK's way out is the Install button, which goes to Android's own installer
                if (!file.isApk) SheetRow("Open with another app") { more = false; b.openDownload(file) }
                SheetRow("Checksums") {
                    more = false
                    work.run("Reading file", operation = { work.checksums() }) { checksums = it }
                }
            }
            SheetRow("Create ZIP") { more = false; zip = true }
        }
        if (zip) CreateZip(work) { zip = false }
        if (checksums.isNotEmpty()) FileSheet("Checksums", { checksums = emptyMap() }) {
            checksums.forEach { (algorithm, value) ->
                InfoRow(algorithm, value)
                TextButton(onClick = { copy(b.activity, value); checksums = emptyMap() }, modifier = Modifier.padding(start = 16.dp)) {
                    Text("Copy $algorithm")
                }
            }
        }
        if (shareOriginal) AlertDialog(onDismissRequest = { shareOriginal = false },
            title = { Text("Share the original?") },
            text = { Text("Your changes aren’t in the original. To share them, tap Save copy, then Share.") },
            confirmButton = { TextButton(onClick = { shareOriginal = false }) { Text("Keep editing") } },
            dismissButton = { TextButton(onClick = { shareOriginal = false; b.openDownload(file, share = true) }) { Text("Share original") } })
        if (discard) ConfirmFileAction(if (scan) "Discard scan?" else "Discard changes?",
            if (scan) "Unsaved pages will be lost. Photos you chose from your phone won’t change." else "The original file will stay as it is.", "Discard",
            { discard = false }) { work.close() }
        if (work.export.isNotEmpty()) ExportSheet(work)
        if (work.busy.isNotEmpty()) AlertDialog(
            onDismissRequest = work::cancel,
            title = { Text(work.busy) },
            text = {
                val progress = work.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { if (work.allowCancel) TextButton(onClick = work::cancel) { Text("Cancel") } },
        )
        if (work.error.isNotEmpty()) {
            fun dismiss() {
                if (work.openFailed) work.close() else work.error = ""
            }
            AlertDialog(onDismissRequest = ::dismiss, text = { Text(work.error) },
                confirmButton = { TextButton(onClick = ::dismiss) { Text(if (work.openFailed) "Close" else "OK") } },
                dismissButton = {
                    if (work.openFailed && single && !scan && !file.isZip) TextButton(onClick = { b.openDownload(file) }) { Text("Open with") }
                })
        }
        // keep unsaved edits alive while the file picker or another app has focus
        if (locked) Dialog(
            onDismissRequest = {},
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                securePolicy = SecureFlagPolicy.SecureOn),
        ) { PrivateLock(b, visible = true) }
    }
}

// a mixed pick, or several videos, opens one file in its own editor. ZIP is a separate choice, not the default
@Composable
private fun ColumnScope.MixedFiles(work: FileWork, zip: () -> Unit) {
    val b = work.b
    FileHint("Tap a file to open it in its editor.", Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
    LazyColumn(Modifier.weight(1f)) {
        items(work.files, key = { it.uri }) { file ->
            val editable = file.isPdf || file.isImage || file.isZip || file.isDocument || file.isVideo || file.isAudio
            // the same copied input and privacy, so the chosen file is released and protected like the set was
            val open: () -> Unit = {
                // an app goes to android's installer, and the set stays open so its copied input isn't released under it
                if (file.isApk) {
                    b.installApk(file)
                } else if (editable) {
                    b.fileSession = FileSession(listOf(file), work.session.private, work.session.temporary)
                } else {
                    b.openDownload(file)
                }
            }
            val label = if (file.isApk) "Install" else if (editable) "Edit" else "Open with"
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = label, onClick = open).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FileTitle(file, size(file.size), Modifier.weight(1f))
                TextButton(onClick = open) { Text(label) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        FileHint("Or put them all in one archive.", Modifier.weight(1f))
        OutlinedButton(onClick = zip) {
            Icon(Icons.Outlined.FolderZip, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Create ZIP")
        }
    }
}

@Composable
private fun ExportSheet(work: FileWork) {
    val outputs = work.export
    val single = outputs.size == 1
    val first = outputs.first()
    var name by remember(outputs) { mutableStateOf(first.file.name) }
    var folder by remember { mutableStateOf(work.b.transfers.folder) }
    val picker = folderPicker(work.b) { folder = it }
    val needsFolder = android.os.Build.VERSION.SDK_INT < 29 && folder.isEmpty()
    FileSheet(if (single) "Save or share a copy" else "Save ${outputs.size} files", { work.export = emptyList() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (single) PlainField(name, { name = it }, "File name", Modifier.fillMaxWidth())
            val bytes = outputs.sumOf { it.file.length() }
            FileHint(if (work.session.private) "${size(bytes)} · Saved files stay on your phone after private browsing."
                else if (single) "${size(bytes)} · Save and Share both use this copy with your changes. The original stays unchanged."
                else "${size(bytes)} · The original stays unchanged.")
            ToolButton(Icons.Outlined.FolderOpen, if (needsFolder) "Choose a folder" else folderLabel(folder), action = picker)
            if (folder.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 29) TextButton(onClick = { folder = "" }) { Text("Use Downloads") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                if (single) OutlinedButton(onClick = { work.share(first, name) }, enabled = name.isNotBlank()) { Text("Share") }
                Button(onClick = { work.save(name, folder) }, enabled = name.isNotBlank() && !needsFolder) { Text("Save") }
            }
        }
    }
}

private suspend fun FileWork.checksums(): Map<String, String> {
    val digests = listOf("SHA-256", "SHA-512").map { MessageDigest.getInstance(it) }
    resolver.read(source).use { input ->
        val buffer = ByteArray(96 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            digests.forEach { it.update(buffer, 0, n) }
        }
    }
    return digests.associate { digest -> digest.algorithm to digest.digest().joinToString("") { "%02x".format(it) } }
}
