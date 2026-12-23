package ie.semyon.franken

import androidx.compose.runtime.mutableStateMapOf
import java.io.File
import java.io.IOException
import java.security.MessageDigest

// copies of saved pages for when there's no connection, one html file each. a page and its copy share an address, so
// the file is named after it and nothing else has to remember which belongs to which
class OfflinePages(filesDir: File) {
    private val dir = File(filesDir, "offline")
    // sizes by file name
    private val sizes = mutableStateMapOf<String, Long>().apply {
        dir.listFiles()?.filter { it.name.endsWith(END) }?.forEach { put(it.name, it.length()) }
    }

    fun size(url: String): Long? = sizes[nameOf(url)]

    /** the copy as an address gecko will show in place of an error, it refuses files from here. off the main thread */
    fun uri(url: String): String = dataUri(File(dir, nameOf(url)).readBytes())

    /** off the main thread. a copy that fails halfway leaves the older one alone */
    fun write(url: String, html: String): Long {
        // better to say so now than to find out without a connection
        if (dataUri(html.toByteArray()).length > MAX_URI) throw IOException("too big to open again")
        dir.mkdirs()
        val part = File(dir, nameOf(url) + ".part")
        try {
            part.writeText(html)
            if (!part.renameTo(File(dir, nameOf(url)))) throw IOException("couldn't rename the copy")
        } finally {
            part.delete()
        }
        return File(dir, nameOf(url)).length()
    }

    fun added(url: String, size: Long) { sizes[nameOf(url)] = size }

    /** drops the copies of pages that aren't in the list any more */
    fun keepOnly(urls: List<String>) {
        val keep = urls.mapTo(hashSetOf(), ::nameOf)
        sizes.keys.filter { it !in keep }.forEach { sizes.remove(it); File(dir, it).delete() }
    }

    // nearly all of a copy is base64 already, so escaping the few bytes that need it stays far smaller than encoding it twice
    private fun dataUri(html: ByteArray) = buildString(html.size + html.size / 16) {
        append("data:text/html;charset=utf-8,")
        for (b in html) {
            val c = b.toInt() and 0xff
            if (c <= 0x20 || c >= 0x7f || c == '%'.code || c == '#'.code) append('%').append(HEX[c shr 4]).append(HEX[c and 15]) else append(c.toChar())
        }
    }

    private fun nameOf(url: String) = MessageDigest.getInstance("SHA-256").digest(url.substringBefore('#').toByteArray())
        .joinToString("") { "%02x".format(it) } + END

    private companion object {
        const val END = ".html"
        const val HEX = "0123456789ABCDEF"
        // firefox takes data addresses up to 32 MB. 23 MB is the most tried here
        const val MAX_URI = 32 * 1024 * 1024
    }
}
