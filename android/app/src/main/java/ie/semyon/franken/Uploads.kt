package ie.semyon.franken

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptInstanceDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class FileTooLarge : IOException()

// document providers need not report a size, so enforce the limit while reading
fun InputStream.copyBounded(out: OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = read(buffer)
        if (n < 0) return total
        total += n
        if (total > limit) throw FileTooLarge()
        out.write(buffer, 0, n)
    }
}

private fun ContentResolver.displayName(uri: Uri): String {
    val column = OpenableColumns.DISPLAY_NAME
    val name = query(uri, arrayOf(column), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(column)) else null
    }?.takeIf { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' || c.isISOControl() } }
        ?: "upload"
    if (name.substringAfterLast('.', "").isNotEmpty()) return name
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(getType(uri))
    return if (extension.isNullOrBlank()) name else "$name.$extension"
}

// GeckoView's file prompt resolves content URIs to filesystem paths. scoped storage and cloud providers only
// grant the stream, so Gecko gets a readable private copy in the tab's folder, which goes with its session
private class Batch(val dir: File, var remaining: Long)

private fun newBatch(tabDir: File): Batch {
    tabDir.mkdirs()
    val dir = Files.createTempDirectory(tabDir.toPath(), "pick-").toFile()
    // leave half the available space free, and cap the total staged for one session
    val used = tabDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    return Batch(dir, minOf(tabDir.usableSpace / 2, 1024L * 1024 * 1024 - used))
}

private fun ContentResolver.stage(batch: Batch, index: Int, uri: Uri, digest: MessageDigest? = null): File {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    // separate folders preserve names even if two providers return the same one
    val folder = File(batch.dir, index.toString())
    check(folder.mkdir())
    val dest = File(folder, displayName(uri))
    checkNotNull(openInputStream(uri)).use { input ->
        dest.outputStream().use { file ->
            val out = if (digest == null) file else DigestOutputStream(file, digest)
            batch.remaining -= input.copyBounded(out, batch.remaining)
        }
    }
    return dest
}

private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

private fun InputStream.sha(): ByteArray {
    val digest = sha256()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return digest.digest()
        digest.update(buffer, 0, n)
    }
}

private fun mimeOfExtension(extension: String): String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)

internal enum class PhotoOut(val mime: String, val extension: String, val qualities: List<Int>) {
    JPEG("image/jpeg", "jpg", listOf(85, 72, 60)),
    WEBP("image/webp", "webp", listOf(85, 72, 60)),
    // lossless, so only the dimensions can come down
    PNG("image/png", "png", listOf(100)),
}

// the accept attribute as gecko passes it on android: raw tokens, either mime types or .extensions
internal class Accept(raw: Array<String>?) {
    private val tokens = raw.orEmpty().flatMap { it.split(',') }
        .map { it.substringBefore(';').trim().lowercase() }
        .filter { it.isNotEmpty() }
        .map { if (it == "image/jpg") "image/jpeg" else it }
    private val any = tokens.isEmpty() || tokens.any { it == "*" || it == "*/*" }

    fun allows(mime: String, extension: String): Boolean = any || tokens.any { t ->
        when {
            t.startsWith('.') -> t.drop(1) == extension || mimeOfExtension(t.drop(1)) == mime
            t.endsWith("/*") -> mime.startsWith(t.dropLast(1))
            else -> t == mime
        }
    }

    fun allows(file: Download) = allows(file.mime.lowercase(), file.extension)

    // what the system picker can filter by. one extension android can't map means any file may be right
    val pickerTypes: List<String> = if (any) emptyList() else {
        val types = tokens.map { if (it.startsWith('.')) mimeOfExtension(it.drop(1)) else it }
        if (null in types) emptyList() else types.filterNotNull().distinct()
    }

    // a smaller copy is written in a format the field takes, whatever the original was
    val pdf = allows("application/pdf", "pdf")
    val photo = PhotoOut.entries.firstOrNull { allows(it.mime, it.extension) }
    val shrinkTypes = listOfNotNull("application/pdf".takeIf { pdf }, "image/*".takeIf { photo != null })

    // a field that takes only PDFs or images, the kind that tends to come with a size limit. generic fields never do
    val documentOrPhoto = (pdf || photo != null) && pickerTypes.isNotEmpty() &&
        pickerTypes.all { it == "application/pdf" || it.startsWith("image/") }
}

// whose cookies and logins a page has. id is the group's gecko context id, never its name, which can be changed or
// used again. a null id is ordinary or private browsing
internal data class Container(val private: Boolean, val id: String?)

// fixed when gecko opened the session, whatever has happened to the group since
private val GeckoSession.container get() = Container(settings.usePrivateMode, settings.contextId)

// null when the tab's group is gone or its page is still in another container. that must never pass for ordinary browsing
private fun Browser.containerOf(tab: Tab): Container? {
    val id = if (tab.private) null else tab.group?.let { name ->
        store.groups.find { it.name == name }?.contextId ?: return null
    }
    return Container(tab.private, id).takeIf { it == (tab.session?.container ?: it) }
}

// what a prompt was asked from. anything here that changes before the page gets a file cancels the prompt
private fun pageOf(url: String) = url.substringBefore('#')

class UploadRequest internal constructor(
    val tab: Tab,
    internal val session: GeckoSession,
    internal val prompt: FilePrompt,
    internal val result: GeckoResult<PromptResponse>,
) {
    internal val accept = Accept(prompt.mimeTypes)
    internal val container = session.container
    internal val page = pageOf(tab.url)
    val multiple = prompt.type == FilePrompt.Type.MULTIPLE
    internal val folder = prompt.type == FilePrompt.Type.FOLDER

    // checked after every picker, provider read and copy, and again right before confirming
    internal fun live(b: Browser) = !prompt.isComplete && b.active === tab && tab.session === session &&
        b.containerOf(tab) == container && pageOf(tab.url) == page && b.store.tabs.any { it === tab }

    internal fun dismiss() {
        if (!prompt.isComplete) result.complete(prompt.dismiss())
    }
}

// a copy saved from Franken's file tools, offered only in the container it was saved from
internal class Saved(val file: Download, val container: Container, val at: Long) {
    var sha: ByteArray? = null
}

internal class Prepared(val file: File, val note: String, val ok: Boolean) {
    val bytes = file.length()
}

sealed interface UploadStep {
    data object Choose : UploadStep
    data object Fit : UploadStep
    // the system picker is open, so the sheet steps aside
    data object Picking : UploadStep
    // back is where cancelling returns to
    class Working(val label: String, val back: UploadStep, val work: FileWork? = null) : UploadStep
    class Ready internal constructor(internal val items: List<Prepared>, val limit: Long) : UploadStep
}

class UploadOffer internal constructor(internal val req: UploadRequest, internal val source: Saved?, val saved: Download?) {
    val tab get() = req.tab
    val multiple get() = req.multiple
    internal val accept get() = req.accept
    var step by mutableStateOf<UploadStep>(UploadStep.Choose)
    var error by mutableStateOf("")
    internal var job: Job? = null
    internal var batch: File? = null
}

// web pages ask for files through gecko's file prompt. generic fields go straight to the system picker. a sheet
// comes first only when it has something to offer: a field that takes only PDFs or images, where a smaller copy
// can be made before anything is sent, a copy saved from Franken's file tools in the last hour in this same
// container, or the same page asking again after it got a file, which is usually a rejected upload.
// html gives the browser no size limit to read, so the user types the one the form states
class Uploads(private val b: Browser, private val root: File) {
    private val scope = MainScope()
    private val resolver get() = b.activity.contentResolver
    private var saved: Saved? = null
    // the page a session last delivered files to, so asking again there offers a smaller copy
    private val delivered = WeakHashMap<GeckoSession, String>()

    var offer by mutableStateOf<UploadOffer?>(null)
        private set
    var limit by mutableStateOf("2")

    // under the decimal megabytes typed, which is also under the same number of MiB
    val limitBytes: Long? get() = limit.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.02..100.0 }
        ?.let { (it * 1_000_000).toLong() - 1 }

    // FileWork.saved calls this. the tab the file tools were opened over is the source container
    fun noteSaved(copies: List<Download>, private: Boolean) {
        if (private) return
        val tab = b.active
        val copy = copies.singleOrNull()
        val container = tab?.let { b.containerOf(it) }
        if (container == null || container.private || copy == null) {
            saved = null
            return
        }
        val s = Saved(copy, container, SystemClock.elapsedRealtime())
        saved = s
        // a fingerprint of what was saved, so content changed since is never sent on the strength of this offer
        scope.launch {
            val sha = background { resolver.read(copy).use { it.sha() } }
            if (saved === s) sha.onSuccess { s.sha = it }.onFailure { saved = null }
        }
    }

    // clearSessions calls this, which covers burn and clear on exit
    fun forget() {
        offer?.let(::cancel)
        saved = null
        delivered.clear()
    }

    // a saved copy expires after an hour, when its group goes, or when it's removed from Downloads
    private fun current(): Saved? {
        val s = saved ?: return null
        val fresh = SystemClock.elapsedRealtime() - s.at < RECENT_MS &&
            (s.container.id == null || b.store.groups.any { it.contextId == s.container.id }) &&
            b.store.downloads.any { it.uri == s.file.uri }
        if (!fresh) saved = null
        return saved
    }

    private fun savedFor(req: UploadRequest) = current()?.takeIf { it.sha != null && it.container == req.container && !req.folder }

    private fun sheetFirst(req: UploadRequest) =
        req.accept.documentOrPhoto || req.accept.shrinkTypes.isNotEmpty() && delivered[req.session] == req.page

    fun ask(tab: Tab, session: GeckoSession, prompt: FilePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val req = UploadRequest(tab, session, prompt, r)
        prompt.delegate = object : PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: BasePrompt) {
                offer?.takeIf { it.req.prompt === prompt }?.let(::end)
                if (!prompt.isComplete) r.complete(prompt.dismiss())
            }
        }
        offer?.let(::cancel)
        // a page opens a picker from a tap, so a tab nobody is looking at gets nothing
        if (!req.live(b)) return r.also { req.dismiss() }
        if (req.folder) return r.also { pick(req) }
        val s = savedFor(req)
        if (s == null) {
            if (sheetFirst(req)) offer = UploadOffer(req, null, null) else pick(req)
            return r
        }
        scope.launch {
            // name, type and size straight from the provider. the type recorded at save time isn't trusted
            val now = background { resolver.describe(s.file.location) }.getOrNull()
            if ((now == null || now.size != s.file.size) && saved === s) saved = null
            val usable = now?.takeIf { it.size == s.file.size && req.accept.allows(it) }
            if (!req.live(b)) return@launch req.dismiss()
            when {
                usable != null -> offer = UploadOffer(req, s, usable)
                sheetFirst(req) -> offer = UploadOffer(req, null, null)
                else -> pick(req)
            }
        }
        return r
    }

    // Browser calls these when the active tab changes, a session is released and private tabs are cleared
    fun dismiss(where: (Tab) -> Boolean) {
        offer?.takeIf { where(it.tab) }?.let(::cancel)
    }

    fun release(tab: Tab) {
        dismiss { it === tab }
        tab.session?.let { delivered.remove(it) }
    }

    fun cancel(o: UploadOffer) {
        end(o)
        o.req.dismiss()
    }

    private fun end(o: UploadOffer) {
        if (offer === o) offer = null
        o.job?.cancel()
        discard(o)
    }

    // copies nobody uploaded. waits for a cancelled job, whose blocking copy may still be writing
    private fun discard(o: UploadOffer) {
        val dir = o.batch ?: return
        o.batch = null
        val job = o.job
        scope.launch(Dispatchers.IO) {
            job?.join()
            dir.deleteRecursively()
        }
    }

    private fun dirFor(tab: Tab) = tab.uploadDir ?: File(root, tab.id.toString()).also { tab.uploadDir = it }

    private fun pick(req: UploadRequest) {
        b.activity.pickFiles(req.accept.pickerTypes, req.multiple, req.folder) { uris ->
            if (req.prompt.isComplete) return@pickFiles
            if (uris.isEmpty() || !req.live(b)) return@pickFiles req.dismiss()
            if (req.folder) return@pickFiles req.result.complete(req.prompt.confirm(b.activity, uris.first()))
            val dir = dirFor(req.tab)
            scope.launch {
                var batch: Batch? = null
                val staged = background {
                    val into = newBatch(dir).also { batch = it }
                    Array(uris.size) { Uri.fromFile(resolver.stage(into, it, uris[it])) }
                }
                val files = staged.getOrNull()
                if (files != null && deliver(req, files)) return@launch
                batch?.dir?.let { d -> launch(Dispatchers.IO) { d.deleteRecursively() } }
                if (files == null && req.live(b)) b.message = if (staged.exceptionOrNull() is FileTooLarge) {
                    "Not enough upload space. Try a smaller file or a new tab."
                } else "Couldn't read the selected files"
                req.dismiss()
            }
        }
    }

    private fun deliver(req: UploadRequest, files: Array<Uri>): Boolean {
        if (!req.live(b)) return false
        delivered[req.session] = req.page
        req.result.complete(req.prompt.confirm(b.activity, files))
        return true
    }

    // ---- sheet actions --------------------------------------------------------

    fun choose(o: UploadOffer) {
        if (offer !== o) return
        offer = null
        if (o.req.live(b)) pick(o.req) else o.req.dismiss()
    }

    fun useSaved(o: UploadOffer) {
        val file = o.saved ?: return
        val source = o.source ?: return
        if (current() !== source) return gone(o)
        o.error = ""
        o.step = UploadStep.Working("Preparing ${file.name}", UploadStep.Choose)
        val dir = dirFor(o.tab)
        o.job = scope.launch {
            val batch = background { newBatch(dir) }.getOrElse { return@launch failed(o, it, UploadStep.Choose) }
            o.batch = batch.dir
            val digest = sha256()
            val files = background { arrayOf(Uri.fromFile(resolver.stage(batch, 0, file.location, digest))) }
                .getOrElse { return@launch failed(o, it, UploadStep.Choose) }
            if (!digest.digest().contentEquals(source.sha)) return@launch gone(o)
            if (saved === source) saved = null
            upload(o, files)
        }
    }

    // the saved copy changed or went after it was offered. it's sent only if the user picks it again
    private fun gone(o: UploadOffer) {
        if (saved === o.source) saved = null
        discard(o)
        if (offer !== o) return
        offer = UploadOffer(o.req, null, null).also {
            it.error = "That copy changed or was removed after you saved it. Choose it again if you still want it."
        }
    }

    fun shrinkSaved(o: UploadOffer) {
        val file = o.saved ?: return
        val source = o.source ?: return
        val limit = limitBytes ?: return
        if (current() !== source) return gone(o)
        prepare(o, listOf(file.location), limit, source.sha)
    }

    fun pickToShrink(o: UploadOffer) {
        val limit = limitBytes ?: return
        o.error = ""
        o.step = UploadStep.Picking
        b.activity.pickFiles(o.accept.shrinkTypes, o.multiple, false) { uris ->
            if (offer !== o || o.req.prompt.isComplete) return@pickFiles
            when {
                !o.req.live(b) -> cancel(o)
                uris.isEmpty() -> o.step = UploadStep.Fit
                else -> prepare(o, uris, limit, null)
            }
        }
    }

    fun stopWork(o: UploadOffer) {
        o.job?.cancel()
        discard(o)
        o.step = (o.step as? UploadStep.Working)?.back ?: UploadStep.Fit
    }

    fun uploadPrepared(o: UploadOffer) {
        val ready = o.step as? UploadStep.Ready ?: return
        upload(o, ready.items.map { Uri.fromFile(it.file) }.toTypedArray())
    }

    private fun upload(o: UploadOffer, files: Array<Uri>) {
        if (offer !== o) return
        offer = null
        // once delivered, the tab's upload folder owns these copies and removes them with the session
        if (deliver(o.req, files)) o.batch = null
        else {
            discard(o)
            o.req.dismiss()
        }
    }

    private fun failed(o: UploadOffer, e: Throwable, back: UploadStep) {
        discard(o)
        o.error = if (e is FileTooLarge) "Not enough upload space. Try a smaller file or a new tab." else e.toolMessage()
        o.step = back
    }

    // expect is the saved copy's fingerprint, when shrinking that rather than a file picked just now
    private fun prepare(o: UploadOffer, uris: List<Uri>, limit: Long, expect: ByteArray?) {
        o.error = ""
        o.step = UploadStep.Working(if (uris.size == 1) "Preparing copy" else "Preparing ${uris.size} files", UploadStep.Fit)
        val dir = dirFor(o.tab)
        o.job = scope.launch {
            val batch = background { newBatch(dir) }.getOrElse { return@launch failed(o, it, UploadStep.Fit) }
            o.batch = batch.dir
            val items = ArrayList<Prepared>()
            for ((i, uri) in uris.withIndex()) {
                if (!o.req.live(b)) return@launch cancel(o)
                val label = if (uris.size == 1) "Preparing copy" else "Preparing ${i + 1} of ${uris.size}"
                o.step = UploadStep.Working(label, UploadStep.Fit)
                // the original is read once into this tab's private folder. it is never written to
                val digest = expect?.let { sha256() }
                val (local, original) = background {
                    val file = resolver.stage(batch, i, uri, digest)
                    file to Download(file.name, Uri.fromFile(file).toString(), mimeOf(file.name, resolver.getType(uri)), file.length())
                }.getOrElse { return@launch failed(o, it, UploadStep.Fit) }
                if (digest != null && !digest.digest().contentEquals(expect)) return@launch gone(o)
                val accepted = o.accept.allows(original)
                items += when {
                    original.size <= limit -> Prepared(local,
                        if (accepted) "Already under the limit, unchanged" else "This field doesn’t list this file type", accepted)
                    original.isPdf && o.accept.pdf -> {
                        val work = FileWork(b, FileSession(listOf(original), o.tab.private), scope)
                        o.step = UploadStep.Working(label, UploadStep.Fit, work)
                        val out = File(batch.dir, "$i-small/${original.copyName("small", "pdf")}")
                        try {
                            shrunk(local, out, original, limit) {
                                val pages = work.pdfPages(listOf(original), 0)
                                work.compressPdf(pages, out, limit)
                            }
                        } finally {
                            withContext(NonCancellable + Dispatchers.IO) { work.dir.deleteRecursively() }
                        }
                    }
                    original.isImage && o.accept.photo != null -> {
                        val format = checkNotNull(o.accept.photo)
                        val out = File(batch.dir, "$i-small/${original.copyName("small", format.extension)}")
                        shrunk(local, out, original, limit) { shrinkPhoto(original, out, limit, format) }
                    }
                    else -> Prepared(local,
                        if (original.isPdf || original.isImage) "This field doesn’t take a format Franken can shrink to"
                        else "Franken can only make PDFs and photos smaller", false)
                }
            }
            if (!o.req.live(b)) return@launch cancel(o)
            o.step = UploadStep.Ready(items, limit)
        }
    }

    // a copy that can't fit falls back to the original, marked so the user decides
    private suspend fun shrunk(local: File, out: File, original: Download, limit: Long, write: suspend () -> Unit): Prepared =
        background {
            check(out.parentFile?.mkdirs() == true)
            write()
            if (!out.isFile || out.length() == 0L || out.length() > limit) throw ToolError("Couldn’t make a copy under the limit.")
            local.delete()
            Prepared(out, "Smaller copy, was ${megabytes(original.size)}", true)
        }.getOrElse { e ->
            out.delete()
            Prepared(local, e.toolMessage(), false)
        }

    private suspend fun shrinkPhoto(source: Download, dest: File, limit: Long, format: PhotoOut) {
        val decoded = resolver.decodePhoto(source, 4096)
        val image = if (format == PhotoOut.JPEG) decoded.onWhite().also { if (it !== decoded) decoded.recycle() } else decoded
        try {
            var scale = 1.0
            while (true) {
                val width = max(1, (image.width * scale).roundToInt())
                val height = max(1, (image.height * scale).roundToInt())
                if (max(width, height) < 480) throw ToolError("${source.name} won’t fit at a readable size. Try a higher limit.")
                val frame = if (scale < 1.0) Bitmap.createScaledBitmap(image, width, height, true) else image
                var smallest = Long.MAX_VALUE
                try {
                    for (quality in format.qualities) {
                        currentCoroutineContext().ensureActive()
                        val bytes = frame.encode(format, quality)
                        if (bytes.size <= limit) return dest.writeBytes(bytes)
                        smallest = min(smallest, bytes.size.toLong())
                    }
                } finally {
                    if (frame !== image) frame.recycle()
                }
                // encoded size grows with pixel count, so scale each side by the square root of the overshoot
                scale *= min(0.9, sqrt(limit.toDouble() / smallest) * 0.95)
            }
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val RECENT_MS = 60 * 60 * 1000L
    }
}

private fun Bitmap.encode(format: PhotoOut, quality: Int): ByteArray {
    @Suppress("DEPRECATION")
    val type = when (format) {
        PhotoOut.JPEG -> Bitmap.CompressFormat.JPEG
        PhotoOut.PNG -> Bitmap.CompressFormat.PNG
        PhotoOut.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    }
    val out = ByteArrayOutputStream()
    if (!compress(type, quality, out)) throw ToolError("Couldn’t convert the image.")
    return out.toByteArray()
}

// runCatching would also swallow cancellation and keep a cancelled job going
private suspend fun <T> background(block: suspend CoroutineScope.() -> T): Result<T> = try {
    Result.success(withContext(Dispatchers.IO, block))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
} catch (e: OutOfMemoryError) {
    Result.failure(e)
}

// decimal, to match the limit a form states and the number typed
private fun megabytes(bytes: Long) = "%.2f MB".format(bytes / 1_000_000.0)
private fun exactly(bytes: Long) = "%,d bytes".format(bytes)

@Composable
private fun ChoiceRow(title: String, sub: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp)) {
        Text(title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun UploadSheet(b: Browser) {
    val uploads = b.uploads
    val o = uploads.offer ?: return
    if (b.active !== o.tab) return
    val step = o.step
    if (step == UploadStep.Picking) return
    val site = o.tab.host.ifBlank { "this page" }
    val files = if (o.multiple) "files" else "a file"
    FileSheet(if (step is UploadStep.Ready) "Ready to upload to $site" else "Upload to $site", { uploads.cancel(o) }) {
        val pad = Modifier.padding(horizontal = 24.dp)
        if (o.error.isNotEmpty()) Text(o.error, pad.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.error)
        when (step) {
            UploadStep.Choose -> {
                o.saved?.let { file ->
                    ChoiceRow("Upload ${file.name}",
                        listOfNotNull(file.size.takeIf { it > 0 }?.let { size(it) }, "copy you just saved").joinToString(" · ")) {
                        uploads.useSaved(o)
                    }
                }
                SheetRow("Choose $files") { uploads.choose(o) }
                if (o.accept.shrinkTypes.isNotEmpty()) SheetRow("Make a smaller copy first") { o.error = ""; o.step = UploadStep.Fit }
                FileHint("The page only gets the file you pick.", pad.padding(top = 8.dp))
            }
            UploadStep.Fit -> {
                val bytes = uploads.limitBytes
                Column(pad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Make a copy smaller than this many MB")
                    PlainField(uploads.limit, { uploads.limit = it.take(6) }, "Size in MB", Modifier.fillMaxWidth(), KeyboardType.Decimal)
                    FileHint(if (bytes == null) "Enter a size from 0.02 to 100 MB. 500 KB is 0.5."
                        else "Websites don’t tell the browser their limit, so use the one the form states. " +
                            "Copies stay at or under ${exactly(bytes)}, which fits both MB and MiB limits.")
                    if (o.accept.pdf) FileHint("PDF pages may become images. Text selection, links and editable form fields are lost on the copy.")
                    o.accept.photo?.let { FileHint("Photos are re-saved as ${it.extension.uppercase()} without location or camera details.") }
                }
                val saved = o.saved
                if (bytes != null) {
                    if (saved != null && (saved.isPdf && o.accept.pdf || saved.isImage && o.accept.photo != null)) {
                        SheetRow("Shrink ${saved.name}") { uploads.shrinkSaved(o) }
                    }
                    SheetRow("Choose $files to shrink") { uploads.pickToShrink(o) }
                }
                TextButton(onClick = { o.error = ""; o.step = UploadStep.Choose }, modifier = pad) { Text("Back") }
            }
            is UploadStep.Working -> Column(pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(step.label)
                val progress = step.work?.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { uploads.stopWork(o) }, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
            }
            is UploadStep.Ready -> {
                val problems = step.items.count { !it.ok }
                step.items.forEach { item ->
                    Column(pad.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(item.file.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        FileHint("${megabytes(item.bytes)} · ${exactly(item.bytes)}")
                        FileHint(item.note)
                        if (item.bytes > step.limit) Text("Over ${megabytes(step.limit + 1)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                FileHint(if (problems > 0) "${if (problems == 1) "One file doesn’t" else "$problems files don’t"} meet the limit or type. " +
                    "The site may refuse ${if (problems == 1) "it" else "them"}."
                    else "Your originals are unchanged. These copies are deleted when the tab closes.", pad.padding(vertical = 6.dp))
                Row(pad.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    OutlinedButton(onClick = { uploads.stopWork(o) }) { Text("Back") }
                    Button(onClick = { uploads.uploadPrepared(o) }) { Text(if (problems > 0) "Upload anyway" else "Upload") }
                }
            }
            UploadStep.Picking -> Unit
        }
    }
}
