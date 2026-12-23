package ie.semyon.franken

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val ZIP_LIMIT = 1024L * 1024 * 1024
private const val MAX_ENTRIES = 1000

private data class ZipItem(val key: String, val path: List<String>, val bytes: Long, val crc: Long)

private fun ZipFile.contents(): List<ZipItem> {
    if (size() > MAX_ENTRIES) throw ToolError("This ZIP has more than 1,000 entries.")
    var bytes = 0L
    val paths = hashSetOf<String>()
    return entries().asSequence().filterNot { it.isDirectory }.map { entry ->
        val path = entry.name.split('/')
        if (path.size > 16 || path.any { it.isBlank() || it == "." || it == ".." || '\\' in it || ':' in it || it.any(Char::isISOControl) }) {
            throw ToolError("A file in this ZIP has an unsafe path. Nothing was extracted.")
        }
        val safe = path.map(::fileName)
        if (!paths.add(safe.joinToString("/").lowercase())) throw ToolError("This ZIP contains conflicting file names.")
        if (entry.size < 0 || entry.size > ZIP_LIMIT - bytes || entry.crc < 0) throw FileTooLarge()
        bytes += entry.size
        ZipItem(entry.name, safe, entry.size, entry.crc)
    }.toList().also { if (it.isEmpty()) throw ToolError("This ZIP contains no files.") }
}

private suspend fun FileWork.extract(archive: File, entries: List<ZipItem>, folder: String): List<Download> {
    val result = mutableListOf<Download>()
    val root = fileName(source.stem)
    try {
        ZipFile(archive).use { zip ->
            entries.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                val entry = zip.getEntry(item.key) ?: throw ToolError("The ZIP has changed.")
                val name = item.path.last()
                val path = listOf(root) + item.path.dropLast(1)
                result += resolver.saveCopy(name, mimeOf(name), folder, path) { out ->
                    CheckedInputStream(zip.getInputStream(entry), CRC32()).use { input ->
                        val bytes = input.copyBounded(out, item.bytes)
                        if (bytes != item.bytes || input.checksum.value != item.crc) throw ToolError("Damaged ZIP. Extraction stopped.")
                        bytes
                    }
                }
                progress = (index + 1f) / entries.size
            }
        }
        return result
    } catch (e: Throwable) {
        result.forEach { resolver.removeFile(it.location) }
        throw e
    }
}

private suspend fun FileWork.makeZip(sources: List<Download>, dest: File) {
    val used = hashSetOf<String>()
    var remaining = ZIP_LIMIT
    ZipOutputStream(dest.outputStream().buffered()).use { zip ->
        for ((i, file) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            var name = fileName(file.name)
            var counter = 1
            while (!used.add(name.lowercase())) name = fileName("(${counter++}) ${file.name}")
            zip.putNextEntry(ZipEntry(name))
            resolver.read(file).use { remaining -= it.copyBounded(zip, remaining) }
            zip.closeEntry()
            progress = (i + 1f) / sources.size
        }
    }
}

@Composable
internal fun ColumnScope.ZipTools(work: FileWork) {
    var archive by remember { mutableStateOf<File?>(null) }
    var entries by remember { mutableStateOf<List<ZipItem>>(emptyList()) }
    val chosen = remember { mutableStateListOf<ZipItem>() }
    var folder by remember { mutableStateOf(work.b.transfers.folder) }
    val picker = folderPicker(work.b) { folder = it }
    val needsFolder = Build.VERSION.SDK_INT < 29 && folder.isEmpty()
    LaunchedEffect(work) {
        work.run("Reading ZIP", opening = true, operation = {
            val file = work.stage(work.source, ".zip", ZIP_LIMIT)
            file to ZipFile(file).use { it.contents() }
        }) { (file, list) ->
            archive = file
            entries = list
        }
    }
    val file = archive ?: return
    FileHint("${entries.size} files · ${size(entries.sumOf { it.bytes })} unpacked", Modifier.padding(18.dp))
    LazyColumn(Modifier.weight(1f)) {
        itemsIndexed(entries, key = { _, e -> e.key }) { _, entry ->
            fun toggle() { if (!chosen.remove(entry)) chosen.add(entry) }
            Row(Modifier.fillMaxWidth().clickable { toggle() }.padding(vertical = 6.dp, horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(entry in chosen, { toggle() }, Modifier.semantics { contentDescription = "Select ${entry.key}" })
                Column(Modifier.weight(1f)) {
                    Text(entry.path.last(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    FileHint(listOf(entry.path.dropLast(1).joinToString("/"), size(entry.bytes)).filter { it.isNotEmpty() }.joinToString(" · "))
                }
            }
        }
    }
    if (work.session.private) FileHint("Extracted files stay on your phone after private browsing.", Modifier.padding(horizontal = 16.dp))
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { ToolButton(Icons.Outlined.FolderOpen, if (needsFolder) "Choose folder" else folderLabel(folder), action = picker) }
        Button(onClick = {
            val selected = chosen.toList().ifEmpty { entries }
            work.run("Extracting files", operation = { work.extract(file, selected, folder) }) { work.saved(it, folder) }
        }, enabled = !needsFolder) { Text(if (chosen.isEmpty()) "Extract all" else "Extract ${chosen.size}") }
    }
}

@Composable
internal fun CreateZip(work: FileWork, dismiss: () -> Unit) {
    val files = remember { work.files.toMutableStateList() }
    val picker = filePicker(work.b) { picked ->
        files.addAll(picked.filter { f -> files.none { it.uri == f.uri } })
    }
    FileSheet("Create ZIP", dismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            files.forEach { file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FileTitle(file, size(file.size), Modifier.weight(1f))
                    BarButton(Icons.Outlined.Close, "Remove ${file.name}", enabled = files.size > 1) { files.remove(file) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = picker) { Text("Add files") }
                Button(onClick = {
                    val chosen = files.toList()
                    dismiss()
                    work.create("${chosen.first().stem}.zip", "application/zip") { work.makeZip(chosen, it) }
                }) { Text("Create ZIP") }
            }
        }
    }
}

private val thumbDispatcher = Dispatchers.IO.limitedParallelism(2)

// the photo picker names files by media id, like 1000000040.png, which says nothing in a saved PDF's name
private fun photoPdfName(first: Download): String =
    if (first.stem.isNotEmpty() && first.stem.all(Char::isDigit)) "Photos-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}.pdf"
    else "${first.stem}.pdf"

// a small thumbnail with its page number, since picker names are often just numbers. the generic badge stays
// while it decodes and if the photo can't be read
@Composable
private fun PhotoTitle(work: FileWork, file: Download, index: Int, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val thumb by produceState<Bitmap?>(null, file.uri) {
        value = withContext(thumbDispatcher) { runCatching { work.resolver.decodePhoto(file, 128) }.getOrNull() }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            val image = thumb
            if (image != null) Image(remember(image) { image.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(file.icon, null, tint = c.onPrimaryContainer, modifier = Modifier.size(22.dp))
            Text("${index + 1}", Modifier.align(Alignment.BottomEnd).background(c.surface.copy(alpha = .85f), RoundedCornerShape(topStart = 6.dp))
                .padding(horizontal = 4.dp).clearAndSetSemantics {}, color = c.onSurface, fontSize = 11.sp, maxLines = 1)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Page ${index + 1} · ${size(file.size)}", color = c.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ColumnScope.FileSelection(work: FileWork, zip: () -> Unit) {
    val files = remember { work.files.toMutableStateList() }
    val photos = files.all { it.isImage }
    val add = filePicker(work.b, "image/*") { picked ->
        files.addAll(picked.filter { f -> files.none { it.uri == f.uri } })
    }
    if (photos) FileHint("One photo per page. Move photos into the order you want.", Modifier.padding(18.dp))
    LazyColumn(Modifier.weight(1f)) {
        itemsIndexed(files, key = { _, file -> file.uri }) { i, file ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (photos) PhotoTitle(work, file, i, Modifier.weight(1f)) else FileTitle(file, size(file.size), Modifier.weight(1f))
                if (photos) {
                    BarButton(Icons.Outlined.KeyboardArrowUp, "Move photo ${i + 1} up", enabled = i > 0) { files.add(i - 1, files.removeAt(i)) }
                    BarButton(Icons.Outlined.KeyboardArrowDown, "Move photo ${i + 1} down", enabled = i < files.lastIndex) { files.add(i + 1, files.removeAt(i)) }
                    BarButton(Icons.Outlined.Close, "Remove ${file.name}", enabled = files.size > 1) { files.remove(file) }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
        if (photos) {
            TextButton(onClick = add) { Text("Add photos") }
            Button(onClick = {
                val rows = files.toList()
                work.create(photoPdfName(rows.first()), "application/pdf") { work.photosToPdf(rows, it) }
            }) { Text("Make PDF") }
        } else {
            if (files.size == 1) OutlinedButton(onClick = { work.b.openDownload(files.first()) }) { Text("Open with") }
            Button(onClick = zip) { Text("Create ZIP") }
        }
    }
}
