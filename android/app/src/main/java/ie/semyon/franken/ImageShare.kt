package ie.semyon.franken

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import android.util.Base64
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID

private const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
private const val IMAGE_TIMEOUT_MS = 120_000L
private const val STALL_TIMEOUT_MS = 10_000L

// only the latest request counts, otherwise a slow image could replace one copied after it. main thread only
private var imageJob: Job? = null

// copies or shares the image itself, never its address. the file sits in tool-shares, which Transfers clears once
// it's a day old, so another app can still read it after franken moves on
fun Browser.shareImage(tab: Tab, src: String, copy: Boolean) {
    val failed = if (copy) "Couldn’t copy the image" else "Couldn’t share the image"
    val left = "Image not ${if (copy) "copied" else "shared"} because you left the page"
    val data = src.startsWith("data:", ignoreCase = true)
    val address = if (data || src.startsWith("blob:", ignoreCase = true)) src else downloadLink(src)
    if (address.isEmpty()) {
        message = failed
        return
    }
    // same choice as downloadUrl: the executor can't use a group's container, so a group gets no cookies at all
    // rather than the default tab's. read now, the tab can change group while the image loads
    val flags = when {
        tab.private -> GeckoWebExecutor.FETCH_FLAGS_PRIVATE
        tab.group != null -> GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS
        else -> GeckoWebExecutor.FETCH_FLAGS_NONE
    }
    // a session belongs to one container, so a move to another group shows up as a new one. a changed #fragment is
    // still the same page
    val session = tab.session
    val group = tab.group
    val page = tab.url.substringBefore('#')
    fun onPage() = active === tab && tab.session === session && tab.group == group &&
        tab.url.substringBefore('#') == page &&
        !(tab.private && store.settings.lockPrivate && !activity.privateUnlocked)
    imageJob?.cancel()
    message = "Getting the image"
    val job = activity.lifecycleScope.launch {
        val folder = File(activity.cacheDir, "tool-shares/${UUID.randomUUID()}")
        val raw = File(folder, "image")
        var handedOver = false
        try {
            withTimeout(IMAGE_TIMEOUT_MS) {
                withContext(Dispatchers.IO) {
                    if (!folder.mkdirs()) throw IOException()
                    if (data) raw.writeBytes(decodeDataUri(address))
                }
                if (!data) fetchImage(address, flags, raw)
            }
            val (uri, type) = withContext(Dispatchers.IO) {
                val type = imageType(raw)
                    ?: throw ToolError("This image format can’t be ${if (copy) "copied" else "shared"}")
                val suffix = type.substringAfter('/').replace("jpeg", "jpg")
                val file = File(folder, "image-${System.currentTimeMillis() / 1000}.$suffix")
                if (!raw.renameTo(file)) throw IOException()
                FileProvider.getUriForFile(activity, "${activity.packageName}.files", file) to type
            }
            // with the type spelled out, since older androids can't tell avif from the file name
            val clip = ClipData(ClipDescription("Image", arrayOf(type)), ClipData.Item(uri))
            // nothing suspends between here and the handover, so this can't go stale. resumed also rules out the
            // background and picture in picture
            if (!onPage() || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) throw ToolError(left)
            if (copy) {
                // android 13 shows what was copied, which would put a private tab's image on screen
                if (tab.private) clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
                activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                message = "Image copied"
            } else {
                val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // the chooser only passes the read grant on for uris in the clip data
                send.clipData = clip
                activity.startActivity(Intent.createChooser(send, null))
            }
            handedOver = true
            // below, ensureActive keeps a request that was replaced or left behind from reporting its own failure
        } catch (_: TimeoutCancellationException) {
            ensureActive()
            message = "The image took too long to load"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            message = when (e) {
                is ToolError -> e.message
                is FileTooLarge -> "This image is too large"
                else -> failed
            }
        } catch (_: OutOfMemoryError) {
            ensureActive()
            message = "This image is too large"
        } finally {
            if (!handedOver) withContext(NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
        }
    }
    imageJob = job
    // leaving drops the request straight away, so coming back to the page doesn't revive it
    val watch = activity.lifecycleScope.launch {
        snapshotFlow { onPage() }.first { still -> !still }
        // closing the tab is its own answer, and a replaced request may still be stopping
        if (job.isActive && tab in store.tabs) message = left
        job.cancel()
    }
    job.invokeOnCompletion { watch.cancel() }
}

// called on the main thread, where gecko delivers the reply, so body and done need no locking
private suspend fun Browser.fetchImage(address: String, flags: Int, file: File) {
    val reply = CompletableDeferred<WebResponse>()
    var body: InputStream? = null
    var done = false
    val request = WebRequest.Builder(address).cacheMode(WebRequest.CACHE_MODE_NO_STORE).build()
    GeckoWebExecutor(runtime).fetch(request, flags).accept({ response ->
        if (response == null) {
            reply.completeExceptionally(IOException())
        } else if (done) {
            // gecko has no way to cancel a fetch, so a late reply is closed here
            runCatching { response.body?.close() }
        } else {
            body = response.body
            reply.complete(response)
        }
    }, { error -> reply.completeExceptionally(error ?: IOException()) })
    try {
        val response = reply.await()
        val status = response.statusCode
        // blob addresses have no status
        if (status !in 200..299 && status != 0 || status == 206) throw IOException("HTTP $status")
        // the length describes the compressed bytes when there's an encoding, and gecko hands over decoded ones
        val encoding = response.header("Content-Encoding")
        val length = if (encoding.isNullOrBlank() || encoding.equals("identity", true)) {
            response.header("Content-Length")?.toLongOrNull() ?: -1L
        } else -1L
        if (length > MAX_IMAGE_BYTES) throw FileTooLarge()
        val input = response.body ?: throw IOException()
        // nothing can interrupt a blocked read, not even closing the stream. it only ends when data arrives or
        // this runs out, and cancelling has to wait for that
        response.setReadTimeoutMillis(STALL_TIMEOUT_MS)
        withContext(Dispatchers.IO) {
            val saved = input.saveImage(file)
            if (length >= 0 && saved != length) throw EOFException()
        }
    } finally {
        done = true
        runCatching { body?.close() }
    }
}

// copyBounded, but it stops between reads when the request is cancelled
private suspend fun InputStream.saveImage(file: File): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    file.outputStream().use { out ->
        var count = read(buffer)
        while (count >= 0) {
            currentCoroutineContext().ensureActive()
            total += count
            if (total > MAX_IMAGE_BYTES) throw FileTooLarge()
            out.write(buffer, 0, count)
            count = read(buffer)
        }
    }
    return total
}

// Uri.decode reads the result as UTF-8, which ruins an image that isn't base64
private fun decodeDataUri(src: String): ByteArray {
    if (src.length > MAX_IMAGE_BYTES) throw FileTooLarge()
    val comma = src.indexOf(',')
    if (comma < 0) throw IOException()
    val bytes = ByteArray(src.length - comma - 1)
    var size = 0
    var i = comma + 1
    while (i < src.length) {
        val escaped = src[i] == '%' && i + 2 < src.length
        val high = if (escaped) Character.digit(src[i + 1], 16) else -1
        val low = if (escaped) Character.digit(src[i + 2], 16) else -1
        if (high >= 0 && low >= 0) {
            bytes[size++] = (high * 16 + low).toByte()
            i += 3
        } else bytes[size++] = src[i++].code.toByte()
    }
    val base64 = src.substring(0, comma).trimEnd().endsWith(";base64", ignoreCase = true)
    return if (base64) Base64.decode(bytes, 0, size, Base64.DEFAULT) else bytes.copyOf(size)
}

// goes by the bytes, because servers mislabel images and answer with sign-in pages. SVG is left out on
// purpose: it's a document that can carry scripts and links, and most apps can't paste it
private fun imageType(file: File): String? {
    val bytes = ByteArray(64)
    val count = file.inputStream().use { it.read(bytes) }.coerceAtLeast(0)
    val head = String(bytes, 0, count, Charsets.ISO_8859_1)
    return when {
        head.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
        head.startsWith("\u0089PNG\r\n\u001a\n") -> "image/png"
        head.startsWith("GIF87a") || head.startsWith("GIF89a") -> "image/gif"
        head.startsWith("RIFF") && head.startsWith("WEBP", 8) -> "image/webp"
        head.startsWith("BM") && head.startsWith("\u0000\u0000\u0000\u0000", 6) -> "image/bmp"
        // AVIF and HEIC share MP4's container, and the brand that names them isn't always the first one listed
        head.startsWith("ftyp", 4) -> {
            val brands = head.substring(8, ByteBuffer.wrap(bytes).int.coerceIn(8, count)).chunked(4)
            when {
                "avif" in brands || "avis" in brands -> "image/avif"
                brands.any { it in setOf("heic", "heix", "hevc", "hevx") } -> "image/heic"
                else -> null
            }
        }
        else -> null
    }
}
