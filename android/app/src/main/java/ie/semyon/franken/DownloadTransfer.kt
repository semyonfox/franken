package ie.semyon.franken

import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class TransferState { QUEUED, ACTIVE, PAUSED, WAITING, RETRY, LINK, RESTART, FAILED, SAVING, STOPPING }

internal class TransferProblem(val state: TransferState, message: String) : IOException(message)

fun downloadLink(value: String): String {
    val link = value.trim().substringBefore('#')
    val parsed = Uri.parse(link)
    return link.takeIf {
        isHttp(it) && it.length <= 16384 && !parsed.host.isNullOrBlank() &&
            parsed.userInfo == null && it.none { c -> c.isISOControl() || c == '\\' }
    }.orEmpty()
}

internal fun WebResponse.header(name: String): String? =
    headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.trim()

private fun WebResponse.identity() = header("Content-Encoding").let { it.isNullOrBlank() || it.equals("identity", true) }
private fun String.httpTime() = ZonedDateTime.parse(this, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()

// If-Range needs a strong validator. a modification date is only safe if the
// server clock was at least a minute ahead of it when the response was sent
private fun WebResponse.validator(): String {
    val tag = header("ETag")
    if (tag != null) return tag.takeIf { it.length in 2..512 && it.startsWith('"') && it.endsWith('"') && it.none(Char::isISOControl) }.orEmpty()
    val modified = header("Last-Modified") ?: return ""
    val date = header("Date") ?: return ""
    return runCatching { modified.takeIf { date.httpTime() - it.httpTime() >= 60 } }.getOrNull().orEmpty()
}

internal class Part(val start: Long, val end: Long, saved: Long = start) {
    @Volatile var next = saved
    @Volatile var synced = saved
    fun json() = JSONObject().put("start", start).put("end", end).put("next", synced)
}

class Transfer(
    val name: String,
    val mime: String,
    var url: String,
    val anonymous: Boolean,
    val private: Boolean,
    val folder: String,
    val id: String = UUID.randomUUID().toString(),
) {
    var state by mutableStateOf(TransferState.QUEUED)
    var reason by mutableStateOf("")
    var total by mutableLongStateOf(-1L)
    var received by mutableLongStateOf(0L)
    var speed by mutableLongStateOf(0L)
    var connections by mutableStateOf(1)
    var validator by mutableStateOf("")
    val canResume get() = url.isNotBlank() && validator.isNotBlank() && total > 0
    val needsNetwork get() = url.isNotEmpty() && !complete
    var replacement: Download? = null
    var incoming: InputStream? = null
    var pending = ""
    var complete = false
    var refresh = ""
    var restarting = false
    @Volatile internal var parts = listOf<Part>()
    internal var attempts = 0

    fun attach(response: WebResponse) {
        incoming = response.body
        total = if (response.identity()) response.header("Content-Length")?.toLongOrNull() ?: -1 else -1
        val accepts = response.header("Accept-Ranges")
        validator = if (total > 0 && !accepts.equals("none", true)) response.validator() else ""
        connections = if (canResume && total >= 8L * 1024 * 1024 && accepts.equals("bytes", true)) 3 else 1
    }

    fun json() = JSONObject().apply {
        put("id", id).put("name", name).put("mime", mime).put("url", url).put("anonymous", anonymous).put("folder", folder)
        put("total", total).put("validator", validator).put("connections", connections).put("parts", JSONArray(parts.map { it.json() }))
        put("pending", pending).put("complete", complete).put("state", state.name).put("reason", reason)
        put("refresh", refresh).put("restarting", restarting)
        replacement?.let { put("replace", it.uri).put("replaceSize", it.size) }
    }

    companion object {
        fun restore(o: JSONObject): Transfer {
            val id = UUID.fromString(o.getString("id")).toString()
            return Transfer(o.getString("name"), o.getString("mime"), downloadLink(o.optString("url")),
                o.optBoolean("anonymous"), false, o.optString("folder"), id).apply {
                total = o.getLong("total")
                validator = o.optString("validator")
                pending = o.optString("pending")
                complete = o.optBoolean("complete")
                refresh = downloadLink(o.optString("refresh"))
                restarting = o.optBoolean("restarting")
                if (o.has("replace")) replacement = Download(name, o.getString("replace"), mime, o.optLong("replaceSize"), folder = folder)
                parts = buildList {
                    o.getJSONArray("parts").forEachObj { add(Part(it.getLong("start"), it.getLong("end"), it.getLong("next"))) }
                }
                received = parts.sumOf { it.synced - it.start }
                connections = parts.size.takeIf { it > 0 } ?: o.optInt("connections", 1).coerceIn(1, 3)
                reason = o.optString("reason")
                state = when (val previous = TransferState.valueOf(o.getString("state"))) {
                    TransferState.FAILED, TransferState.PAUSED, TransferState.RESTART, TransferState.LINK -> previous
                    else -> if (complete || restarting || canResume) TransferState.QUEUED else TransferState.RESTART
                }
            }
        }
    }
}

private fun Transfer.staging(app: FrankenApp) = File(app.noBackupFilesDir, "transfer-$id.part")

internal fun Transfer.discardPartial(app: FrankenApp) {
    staging(app).delete()
    if (pending.isNotEmpty()) {
        val uri = Uri.parse(pending)
        runCatching { if (app.contentResolver.pending(uri)) app.contentResolver.removeFile(uri) }
        pending = ""
    }
}

private fun restartNeeded(): Nothing =
    throw TransferProblem(TransferState.RESTART, "The file changed or the server won’t resume it")

private fun linkNeeded(): Nothing =
    throw TransferProblem(TransferState.LINK, "Link expired or sign-in required")

private fun Transfer.fetch(executor: GeckoWebExecutor, address: String, from: Long? = null, end: Long = total): WebResponse {
    val request = WebRequest.Builder(address).cacheMode(WebRequest.CACHE_MODE_NO_STORE).header("Accept-Encoding", "identity")
    if (from != null) request.header("Range", "bytes=$from-${end - 1}").header("If-Range", validator)
    // GeckoWebExecutor has no container parameter. a group may use its original
    // stream or an anonymous range, never the default tab's cookies
    val flags = when {
        private -> GeckoWebExecutor.FETCH_FLAGS_PRIVATE
        anonymous -> GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS
        else -> GeckoWebExecutor.FETCH_FLAGS_NONE
    }
    val result = executor.fetch(request.build(), flags)
    val response = try {
        result.poll(35_000) ?: throw IOException()
    } catch (e: Throwable) {
        result.cancel()
        throw IOException("Couldn’t reach the server", e)
    }
    try {
        val status = response.statusCode
        if (status in setOf(401, 403, 404, 410) || response.header("Content-Type")?.startsWith("text/html", true) == true &&
            !mime.startsWith("text/html", true)) linkNeeded()
        if (status == 429 || status >= 500) throw IOException("Server busy")
        if (from == null) {
            if (status != 200) linkNeeded()
        } else {
            val expected = "bytes $from-${end - 1}/$total"
            if (status != 206 || !response.header("Content-Range").equals(expected, true) ||
                !response.identity() || response.validator() != validator ||
                response.header("Content-Length")?.let { it.toLongOrNull() != end - from } == true
            ) restartNeeded()
        }
        return response
    } catch (e: Throwable) {
        response.body?.close()
        throw e
    }
}

private fun Transfer.stream(executor: GeckoWebExecutor, address: String, from: Long, end: Long): InputStream =
    checkNotNull(fetch(executor, address, from, end).body)

private suspend fun Transfer.verifyNewLink(fd: FileDescriptor, executor: GeckoWebExecutor) {
    // validators are scoped to a URL. compare all saved ranges before combining
    // bytes from a replacement URL, even if its ETag looks identical
    val buffer = ByteArray(64 * 1024)
    val saved = ByteArray(buffer.size)
    for (part in parts) {
        if (part.next == part.start) continue
        stream(executor, refresh, part.start, part.next).use { input ->
            var offset = part.start
            while (offset < part.next) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), part.next - offset).toInt())
                if (count < 0) throw EOFException()
                if (Os.pread(fd, saved, 0, count, offset) != count || (0 until count).any { saved[it] != buffer[it] }) restartNeeded()
                offset += count
            }
        }
    }
    url = refresh
    refresh = ""
}

private suspend fun copyPart(fd: FileDescriptor, part: Part, input: InputStream) {
    val buffer = ByteArray(96 * 1024)
    var lastSync = SystemClock.elapsedRealtime()
    try {
        while (part.end < 0 || part.next < part.end) {
            currentCoroutineContext().ensureActive()
            val length = if (part.end < 0) buffer.size else minOf(buffer.size.toLong(), part.end - part.next).toInt()
            val count = input.read(buffer, 0, length)
            if (count == -1) {
                if (part.end >= 0) throw EOFException()
                break
            }
            var written = 0
            while (written < count) {
                val n = Os.pwrite(fd, buffer, written, count - written, part.next)
                if (n <= 0) throw IOException("Cannot write to Downloads")
                part.next += n
                written += n
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastSync >= 2000) {
                Os.fdatasync(fd)
                part.synced = part.next
                lastSync = now
            }
        }
    } finally {
        Os.fdatasync(fd)
        part.synced = part.next
    }
}

private suspend fun Transfer.receive(fd: FileDescriptor, executor: GeckoWebExecutor) {
    if (restarting) {
        val fresh = fetch(executor, refresh.ifBlank { url })
        attach(fresh)
        url = refresh.ifBlank { url }
        refresh = ""
        restarting = false
        parts = emptyList()
        Os.ftruncate(fd, 0)
    }
    if (parts.any { it.next > it.start && it.next > Os.fstat(fd).st_size }) restartNeeded()
    if (refresh.isNotBlank()) verifyNewLink(fd, executor)
    val original = incoming
    if (original == null && !canResume) restartNeeded()
    var second: InputStream? = null
    try {
        if (parts.isEmpty()) {
            if (connections > 1) {
                // probe one genuine part first. a server can advertise ranges but
                // ignore them, or require a cookie we don't have for this request
                second = try { stream(executor, url, total / 3, 2 * total / 3) }
                catch (e: IOException) { if (original == null) throw e else null }
                if (second == null) {
                    connections = 1
                    validator = ""
                }
            } else connections = 1
            parts = List(connections) { index -> Part(total * index / connections, total * (index + 1) / connections) }
        }
        coroutineScope {
            for ((i, part) in parts.withIndex()) {
                if (part.next == part.end) continue
                launch(Dispatchers.IO) {
                    val stream = when (i) {
                        0 -> original
                        1 -> second
                        else -> null
                    } ?: stream(executor, url, part.next, part.end)
                    stream.use { copyPart(fd, part, it) }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (total >= 0 && Os.fstat(fd).st_size != total) throw EOFException()
        complete = true
    } finally {
        original?.close()
        incoming = null
        second?.close()
    }
}

internal suspend fun Transfer.runDownload(app: FrankenApp, executor: GeckoWebExecutor, checkpoint: () -> Unit): Download {
    val resolver = app.contentResolver
    val temp = staging(app)
    val direct = Build.VERSION.SDK_INT >= 29 && folder.isEmpty() && !private
    if (direct && pending.isEmpty()) {
        pending = resolver.newOutput(name, mime, "").toString()
        withContext(Dispatchers.Main) { checkpoint() }
    }
    val uri = Uri.parse(pending)
    if (direct && !resolver.pending(uri)) {
        // a kill after publishing must never turn a finished file into a partial one
        if (complete) return resolver.describe(uri, name, mime)
        pending = ""
        restartNeeded()
    }
    if (!complete) {
        val file = if (direct) resolver.openFileDescriptor(uri, "rw")
        else ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)
        checkNotNull(file).use { receive(it.fileDescriptor, executor) }
    }
    withContext(Dispatchers.Main) {
        state = TransferState.SAVING
        checkpoint()
    }
    val output = if (direct) resolver.publish(uri, name, mime, "", total) else {
        if (!temp.isFile || total >= 0 && temp.length() != total) restartNeeded()
        resolver.saveCopy(name, mime, folder) { out -> temp.inputStream().use { it.copyTo(out, 96 * 1024) } }
    }
    temp.delete()
    return output
}
