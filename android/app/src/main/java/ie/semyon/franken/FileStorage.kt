package ie.semyon.franken

import android.app.DownloadManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private val illegalName = Regex("""[\p{Cc}\p{Cf}\\/:*?"<>|]""")

fun fileName(raw: String): String {
    val name = raw.replace(illegalName, "_").trim { it == '.' || it.isWhitespace() }.ifBlank { "download" }
    if (name.toByteArray().size <= 220) return name
    val suffix = name.substringAfterLast('.', "").takeIf { it.length in 1..16 }?.let { ".$it" }.orEmpty()
    return name.take(54).trimEnd { it.isHighSurrogate() } + suffix
}

private const val UNKNOWN = "application/octet-stream"

// types that servers and file providers send when they don't know, so the name or the bytes decide.
// application/mp4 and application/ogg are real but say nothing about audio or video
private val vague = setOf(
    UNKNOWN, "binary/octet-stream", "application/binary", "application/x-binary", "application/x-octet-stream",
    "application/unknown", "application/x-unknown", "application/download", "application/x-download",
    "application/force-download", "application/mp4", "application/ogg",
)

fun mimeOf(name: String, hint: String? = null): String {
    val type = hint?.substringBefore(';')?.trim()?.lowercase()?.takeIf { '/' in it && '*' !in it }
        ?.let { if (it == "application/x-zip-compressed" || it == "application/x-zip") "application/zip" else it }
    if (type != null && type !in vague) return type
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: UNKNOWN
}

val Download.location: Uri get() = Uri.parse(uri)
val Download.stem get() = name.substringBeforeLast('.', name)
fun Download.copyName(label: String, extension: String): String {
    val base = stem.replace(Regex("-${Regex.escape(label)}( \\(\\d+\\))?$"), "")
    return "$base-$label.$extension"
}
// history saved before this kept the server's vague type, so read past it here as well
val Download.type get() = mimeOf(name, mime)
val Download.isPdf get() = extension == "pdf" || type == "application/pdf"
val Download.isImage get() = type.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "bmp", "gif")
val Download.isZip get() = extension == "zip" || type == "application/zip"
val Download.isVideo get() = type.startsWith("video/")
val Download.isAudio get() = type.startsWith("audio/")

private const val APK = "application/vnd.android.package-archive"

// one installable app: an .apk name whose type is the package type, or a vague type that the name resolves to it.
// a ZIP, a bundle such as .apks or .xapk, or a file served as something else with an .apk name is not an app
internal val Download.isApk: Boolean
    get() = extension == "apk" && stem.isNotBlank() && type == APK && location.scheme == ContentResolver.SCHEME_CONTENT

// hands the file to Android's own package installer, which shows its confirmation and, if Franken isn't allowed to
// install apps yet, its prompt to allow it. only a system installer that answers the install action is used, by
// its component, so no file manager ever gets the file. the installer gets a read grant for this file only.
// a toast, because the result can land under the installer's dialog, and without the file name
internal fun Browser.installApk(file: Download) {
    val context = activity
    fun fail(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    if (!file.isApk) return fail("This file can’t be installed")
    // deprecated in API 29 in favour of PackageInstaller sessions, but it's still how an app hands a file to the
    // system installer on API 26 to 36, with the unknown-apps setting checked by the installer
    @Suppress("DEPRECATION") val action = Intent.ACTION_INSTALL_PACKAGE
    val intent = Intent(action).setDataAndType(file.location, APK).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val pm = context.packageManager
    val flags = PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY
    @Suppress("DEPRECATION") fun legacyQuery() = pm.queryIntentActivities(intent, flags)
    val installer = runCatching {
        if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        else legacyQuery()
    }.getOrNull()?.firstNotNullOfOrNull { match -> match.activityInfo?.takeIf { it.exported } }
        ?: return fail("Android’s app installer isn’t available")
    intent.setClassName(installer.packageName, installer.name)
    runCatching { context.startActivity(intent) }.onFailure { fail("Couldn’t open Android’s app installer") }
}

fun ContentResolver.describe(uri: Uri, fallback: String = "file", hint: String? = null): Download {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    var name = fallback
    var bytes = -1L
    query(uri, columns, null, null, null)?.use { c ->
        if (!c.moveToFirst()) throw FileNotFoundException()
        else {
            val label = c.getColumnIndex(columns[0])
            val length = c.getColumnIndex(columns[1])
            if (label >= 0 && !c.isNull(label)) name = c.getString(label)
            if (length >= 0 && !c.isNull(length)) bytes = c.getLong(length)
        }
    }
    val type = mimeOf(name, hint?.takeUnless { mimeOf("", it) == UNKNOWN } ?: getType(uri) ?: hint)
    return Download(fileName(name), uri.toString(), if (type == UNKNOWN) sniff(uri) ?: type else type, bytes)
}

// phone apps often share a clip as "VID_0042" with no type, and some servers send a video as
// octet-stream. a few header bytes tell media and PDFs apart. ZIP is left out because DOCX, APK
// and EPUB files are ZIPs too
private fun ContentResolver.sniff(uri: Uri): String? {
    val head = ByteArray(64)
    val n = runCatching {
        openInputStream(uri)?.use { input ->
            var read = 0
            while (read < head.size) {
                val r = input.read(head, read, head.size - read)
                if (r < 0) break
                read += r
            }
            read
        }
    }.getOrNull() ?: return null
    fun at(offset: Int, text: String) = n >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
    fun byte(i: Int) = if (i < n) head[i].toInt() and 0xff else -1
    return when {
        at(0, "%PDF-") -> "application/pdf"
        at(4, "ftyp") && n >= 12 -> isoMedia(String(head, 8, 4, Charsets.ISO_8859_1))
        byte(0) == 0x1a && byte(1) == 0x45 && byte(2) == 0xdf && byte(3) == 0xa3 ->
            if ("webm" in String(head, 0, n, Charsets.ISO_8859_1)) "video/webm" else "video/x-matroska"
        at(0, "OggS") -> "audio/ogg"
        at(0, "fLaC") -> "audio/flac"
        at(0, "ID3") -> "audio/mpeg"
        at(0, "RIFF") && at(8, "WAVE") -> "audio/wav"
        at(0, "RIFF") && at(8, "AVI ") -> "video/x-msvideo"
        at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
        byte(0) == 0xff && byte(1) == 0xd8 && byte(2) == 0xff -> "image/jpeg"
        byte(0) == 0x89 && at(1, "PNG") -> "image/png"
        at(0, "GIF8") -> "image/gif"
        else -> null
    }
}

// MP4, MOV, 3GP, M4A and HEIC share one container, told apart by the major brand
private fun isoMedia(brand: String) = when {
    brand == "qt  " -> "video/quicktime"
    brand in setOf("M4A ", "M4B ", "M4P ", "F4A ", "F4B ") -> "audio/mp4"
    brand in setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1") -> "image/heic"
    brand == "avif" || brand == "avis" -> "image/avif"
    brand.startsWith("3gp") -> "video/3gpp"
    brand.startsWith("3g2") -> "video/3gpp2"
    brand in setOf("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "dash", "M4V ", "M4VH", "M4VP",
        "f4v ", "mmp4", "MSNV", "XAVC") -> "video/mp4"
    else -> null
}

fun ContentResolver.read(file: Download): InputStream =
    openInputStream(file.location) ?: throw IOException("File unavailable")

fun ContentResolver.keepFolder(uri: Uri): String {
    require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri))
    takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    return uri.toString()
}

fun folderLabel(folder: String): String {
    if (folder.isBlank()) return "Downloads"
    val tree = Uri.parse(folder)
    val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull().orEmpty()
    if (tree.authority == "com.android.providers.downloads.documents" && id == "downloads") return "Downloads"
    return id.substringAfterLast(':').substringAfterLast('/').ifBlank { "Chosen folder" }
}

private fun folderRoot(tree: Uri) =
    DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

private fun ContentResolver.child(parent: Uri, name: String, directory: Boolean): Uri? {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
    query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
        while (c.moveToNext()) {
            if (name.equals(c.getString(1), true) && directory == (c.getString(2) == Document.MIME_TYPE_DIR)) {
                return DocumentsContract.buildDocumentUriUsingTree(parent, c.getString(0))
            }
        }
    }
    return null
}

fun ContentResolver.existingDownload(folder: String, name: String): Download? {
    val uri = if (folder.isNotEmpty()) child(folderRoot(Uri.parse(folder)), name, false)
    else if (Build.VERSION.SDK_INT >= 29) {
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        query(
            collection, arrayOf("_id"), "_display_name = ? AND relative_path = ? AND is_pending = 0",
            arrayOf(name, Environment.DIRECTORY_DOWNLOADS + "/"), null,
        )?.use { if (it.moveToFirst()) Uri.withAppendedPath(collection, it.getString(0)) else null }
    } else null
    return uri?.let { describe(it).copy(folder = folder) }
}

// only a new, pending MediaStore entry can be opened for random writes. providers chosen
// in the system picker may be pipes, so they receive a single sequential copy on completion
fun ContentResolver.newOutput(name: String, mime: String, folder: String, path: List<String> = emptyList()): Uri {
    val safeName = fileName(name)
    if (folder.isNotEmpty()) {
        var parent = folderRoot(Uri.parse(folder))
        for (dir in path.map(::fileName)) {
            parent = child(parent, dir, true)
                ?: DocumentsContract.createDocument(this, parent, Document.MIME_TYPE_DIR, dir)
                ?: throw IOException("Cannot create folder")
        }
        return DocumentsContract.createDocument(this, parent, mime, safeName) ?: throw IOException("Cannot create file")
    }
    if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Choose a folder first")
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
        put(MediaStore.Downloads.MIME_TYPE, mime)
        put(MediaStore.Downloads.RELATIVE_PATH, (listOf(Environment.DIRECTORY_DOWNLOADS) + path.map(::fileName)).joinToString("/", postfix = "/"))
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    return insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Cannot save to Downloads")
}

fun ContentResolver.pending(uri: Uri): Boolean {
    if (Build.VERSION.SDK_INT < 29 || uri.authority != MediaStore.AUTHORITY) return false
    return query(uri, arrayOf(MediaStore.Downloads.IS_PENDING), null, null, null)?.use { c ->
        c.moveToFirst() && c.getInt(0) == 1
    } == true
}

fun ContentResolver.publish(uri: Uri, name: String, mime: String, folder: String, bytes: Long = -1): Download {
    val file = describe(uri, name, mime)
    if (bytes >= 0 && file.size != bytes) {
        // some providers refresh their size column only after the pending flag clears, and others
        // have no size or descriptor at all. a stat that disagrees is a short copy, and so is a
        // provider size that disagrees when nothing can be stat'ed. a missing or zero size proves nothing
        val actual = runCatching { openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()?.takeIf { it >= 0 }
        val short = if (actual != null) actual != bytes else file.size > 0
        if (short) throw IOException("Incomplete copy")
    }
    if (Build.VERSION.SDK_INT >= 29 && folder.isEmpty()) {
        val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        if (update(uri, values, null, null) != 1) throw IOException("Cannot publish file")
    }
    val published = runCatching { describe(uri, file.name, file.mime) }.getOrDefault(file)
    return published.copy(folder = folder, size = if (bytes >= 0) bytes else published.size)
}

fun ContentResolver.removeFile(uri: Uri): Boolean = runCatching {
    if (DocumentsContract.isTreeUri(uri)) DocumentsContract.deleteDocument(this, uri)
    else delete(uri, null, null) == 1
}.getOrDefault(false)

fun ContentResolver.saveCopy(
    name: String,
    mime: String,
    folder: String,
    path: List<String> = emptyList(),
    write: (OutputStream) -> Long,
): Download {
    val uri = newOutput(name, mime, folder, path)
    try {
        val bytes = (openOutputStream(uri, "w") ?: throw IOException("Cannot write file")).buffered().use(write)
        return publish(uri, name, mime, folder, bytes)
    } catch (e: Throwable) {
        removeFile(uri)
        throw e
    }
}

fun ContentResolver.renameFile(file: Download, newName: String): Download {
    val name = fileName(newName)
    val uri = file.location
    val target = when {
        DocumentsContract.isTreeUri(uri) -> DocumentsContract.renameDocument(this, uri, name) ?: throw IOException()
        uri.authority == MediaStore.AUTHORITY -> {
            val values = ContentValues().apply { put(OpenableColumns.DISPLAY_NAME, name) }
            if (update(uri, values, null, null) != 1) throw IOException()
            uri
        }
        else -> throw IOException()
    }
    val renamed = describe(target, name, file.mime)
    return file.copy(name = renamed.name, uri = renamed.uri)
}

fun Store.record(download: Download) {
    downloads.removeAll { it.uri == download.uri }
    downloads.add(0, if (settings.clearOnExit) download.copy(source = "") else download)
    flush()
}

fun Browser.openDownload(file: Download, share: Boolean = false) {
    val intent = if (share) Intent(Intent.ACTION_SEND).setType(file.type).putExtra(Intent.EXTRA_STREAM, file.location)
    else Intent(Intent.ACTION_VIEW).setDataAndType(file.location, file.type)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { activity.startActivity(Intent.createChooser(intent, null)) }
        .onFailure { message = "Couldn’t open ${file.name}" }
}

fun Browser.showFolder(folder: String) {
    val intent = if (folder.isEmpty()) Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
    else Intent(Intent.ACTION_VIEW).setDataAndType(folderRoot(Uri.parse(folder)), Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { activity.startActivity(intent) }.onFailure { message = "Open ${folderLabel(folder)} in Files" }
}
