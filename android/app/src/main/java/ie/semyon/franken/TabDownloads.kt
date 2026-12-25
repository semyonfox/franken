package ie.semyon.franken

import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.content.FileProvider
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.util.UUID

// files that come out of a tab, on their way to the download queue or straight into the file tools

private const val MAX_EDIT_BYTES = 128L * 1024 * 1024
private val PDF_SUFFIX = Regex("""\.pdf$""", RegexOption.IGNORE_CASE)

// the executor can't use a group's container, so a group gets no cookies at all rather than the default tab's
internal val Tab.fetchFlags: Int
    get() = when {
        private -> GeckoWebExecutor.FETCH_FLAGS_PRIVATE
        group != null -> GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS
        else -> GeckoWebExecutor.FETCH_FLAGS_NONE
    }

internal fun Browser.download(tab: Tab, response: WebResponse, edit: Boolean = false) {
    if (!response.isWholeFile) {
        response.body?.close()
        message = "Couldn’t download the file (${response.statusCode})"
        return
    }
    val type = response.contentType
    val name = response.downloadName()
    val mime = mimeOf(name, type)
    // a vague type used to save a .xpi as .bin, so a kept suffix alone doesn't open the add-on installer
    val clear = type == null || response.meaningfulType != null
    if (!edit && clear && (mime == "application/x-xpinstall" || name.endsWith(".xpi", true))) {
        response.body?.close()
        return extensions.installFromUrl(response.uri)
    }
    val body = response.body ?: return
    if (edit) return editStream(name, mime, body, tab.private)
    val item = Transfer(name, mime, downloadLink(response.uri), tab.group != null, tab.private, transfers.folder)
    item.attach(response)
    transfers.offer(item)
}

fun Browser.downloadUrl(url: String, tab: Tab, edit: Boolean = false) {
    if (url.startsWith("data:", ignoreCase = true)) return saveDataUri(url, tab.private, edit)
    val link = downloadLink(url)
    if (link.isBlank() && !url.startsWith("blob:", ignoreCase = true)) {
        message = "This link can’t be downloaded"
        return
    }
    if (!edit && link.isNotBlank() && transfers.waitingFor() != null) {
        val name = fileName(URLUtil.guessFileName(link, null, null))
        val item = Transfer(name, mimeOf(name), link, tab.group != null, tab.private, transfers.folder)
        item.restarting = true
        return transfers.offer(item)
    }
    executor.fetch(WebRequest.Builder(url).cacheMode(WebRequest.CACHE_MODE_NO_STORE).build(), tab.fetchFlags)
        .accept({ r -> r?.let { download(tab, it, edit) } }, { message = "Couldn’t reach the file" })
}

fun Browser.savePdf(tab: Tab) {
    val session = tab.session ?: return
    message = "Saving PDF"
    session.saveAsPdf().accept({ stream ->
        if (stream == null) return@accept
        val title = tab.title.ifBlank { tab.host }.replace(PDF_SUFFIX, "")
        saveStream(title.take(60).ifBlank { "page" } + ".pdf", "application/pdf", stream, tab.private)
    }, { message = "Couldn't save PDF: ${it?.message}" })
}

fun Browser.editPdf(tab: Tab) {
    val session = tab.session ?: return
    // use the open document, including forms and PDFs behind a one-time request
    session.pdfFileSaver.save().accept({ response ->
        if (response == null) message = "Couldn’t open this PDF"
        else if (active !== tab || tab.session !== session) response.body?.close()
        else download(tab, response, edit = true)
    }, { message = "Couldn’t open this PDF" })
}

private fun Browser.saveStream(name: String, mime: String, stream: InputStream, private: Boolean) {
    transfers.offer(Transfer(fileName(name), mime, "", false, private, transfers.folder).apply { incoming = stream })
}

private fun Browser.saveDataUri(url: String, private: Boolean, edit: Boolean) {
    val head = url.substring("data:".length).substringBefore(',')
    val mime = head.substringBefore(';').ifBlank { "application/octet-stream" }
    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
    val name = "image-${System.currentTimeMillis() / 1000}.$ext"
    io.execute {
        runCatching { decodeDataUri(url) }.onSuccess { bytes ->
            main.post {
                if (edit) editStream(name, mime, bytes.inputStream(), private)
                else saveStream(name, mime, bytes.inputStream(), private)
            }
        }.onFailure { main.post { message = "Couldn’t read this image" } }
    }
}

private fun Browser.editStream(name: String, mime: String, input: InputStream, private: Boolean) {
    val dir = File(activity.cacheDir, "tool-input/${UUID.randomUUID()}")
    io.execute {
        runCatching {
            val file = File(dir, fileName(name))
            input.use { stream ->
                check(dir.mkdirs())
                file.outputStream().use { stream.copyBounded(it, MAX_EDIT_BYTES) }
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
            val source = Download(file.name, uri.toString(), mime, file.length())
            main.post {
                if (activity.isDestroyed || fileSession != null || private && active?.private != true) dir.deleteRecursively()
                // the copy stays for the installer to read, startup clears tool-input
                else if (source.isApk) installApk(source)
                else fileSession = FileSession(listOf(source), private, dir)
            }
        }.onFailure {
            dir.deleteRecursively()
            main.post { message = "Couldn’t open this file" }
        }
    }
}
