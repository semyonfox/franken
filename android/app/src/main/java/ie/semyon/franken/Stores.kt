package ie.semyon.franken

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// extension stores franken installs from. chrome and edge ship crx files, gecko wants an xpi, so those get repackaged
// amo sends android user agents to its android catalogue, which hides most add-ons, so it opens as a desktop site
enum class ExtStore(val label: String, val home: String, val desktopSite: Boolean = false) {
    FIREFOX("Firefox Add-ons", "https://addons.mozilla.org/firefox/", desktopSite = true),
    CHROME("Chrome Web Store", "https://chromewebstore.google.com/category/extensions"),
    EDGE("Edge Add-ons", "https://microsoftedge.microsoft.com/addons/"),
}

/** an extension page in one of the stores. [id] is the amo slug, or the 32 letter chromium id */
data class StoreItem(val store: ExtStore, val id: String) {
    val downloadUrl: String
        get() = when (store) {
            ExtStore.FIREFOX -> "https://addons.mozilla.org/api/v5/addons/addon/${Uri.encode(id)}/"
            ExtStore.CHROME -> "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=140.0.0.0&acceptformat=crx2,crx3&x=id%3D$id%26uc"
            ExtStore.EDGE -> "https://edge.microsoft.com/extensionwebstorebase/v1/crx?response=redirect&x=id%3D$id%26installsource%3Dondemand%26uc"
        }
}

private val CHROMIUM_ID = Regex("^[a-p]{32}$")

fun storeItem(url: String): StoreItem? {
    val u = Uri.parse(url)
    if (u.scheme != "https") return null
    val seg = u.pathSegments
    fun chromiumId() = seg.lastOrNull()?.takeIf { CHROMIUM_ID.matches(it) }
    return when (u.host) {
        "addons.mozilla.org" -> {
            val i = seg.indexOf("addon")
            seg.getOrNull(i + 1)?.takeIf { i >= 0 && it.isNotBlank() }?.let { StoreItem(ExtStore.FIREFOX, it) }
        }
        "chromewebstore.google.com" -> if (seg.firstOrNull() == "detail") chromiumId()?.let { StoreItem(ExtStore.CHROME, it) } else null
        "chrome.google.com" -> if (seg.take(2) == listOf("webstore", "detail")) chromiumId()?.let { StoreItem(ExtStore.CHROME, it) } else null
        "microsoftedge.microsoft.com" -> if (seg.take(2) == listOf("addons", "detail")) chromiumId()?.let { StoreItem(ExtStore.EDGE, it) } else null
        else -> null
    }
}

/** the signed xpi url from an amo api response */
fun amoXpiUrl(json: String): String? =
    runCatching { JSONObject(json).getJSONObject("current_version").getJSONObject("file").getString("url") }.getOrNull()

/**
 * turns a chrome/edge crx into an xpi gecko accepts: strips the crx header, gives the manifest a gecko id,
 * and lets mv3 service workers run as background scripts, since gecko has no extension service workers
 */
fun crxToXpi(crx: ByteArray, geckoId: String): ByteArray {
    require(crx.size > 16 && String(crx, 0, 4, Charsets.US_ASCII) == "Cr24") { "Not a Chrome extension package" }
    val head = ByteBuffer.wrap(crx).order(ByteOrder.LITTLE_ENDIAN)
    val zipStart = when (val version = head.getInt(4)) {
        3 -> 12 + head.getInt(8)
        2 -> 16 + head.getInt(8) + head.getInt(12)
        else -> throw IllegalArgumentException("Unknown package version $version")
    }
    require(zipStart in 12 until crx.size) { "Broken extension package" }

    val out = ByteArrayOutputStream()
    var sawManifest = false
    ZipOutputStream(out).use { zip ->
        ZipInputStream(ByteArrayInputStream(crx, zipStart, crx.size - zipStart)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                // _metadata holds chrome's content hashes, gecko doesn't read it
                if (entry.name.startsWith("_metadata/")) continue
                zip.putNextEntry(ZipEntry(entry.name))
                if (entry.name == "manifest.json") {
                    sawManifest = true
                    zip.write(geckoManifest(input.readBytes().toString(Charsets.UTF_8), geckoId).toByteArray())
                } else if (!entry.isDirectory) {
                    input.copyTo(zip)
                }
                zip.closeEntry()
            }
        }
    }
    require(sawManifest) { "Package has no manifest" }
    return out.toByteArray()
}

private fun geckoManifest(text: String, geckoId: String): String {
    val m = JSONObject(text.removePrefix("\uFEFF"))
    val bss = m.optJSONObject("browser_specific_settings") ?: JSONObject().also { m.put("browser_specific_settings", it) }
    val gecko = bss.optJSONObject("gecko") ?: JSONObject().also { bss.put("gecko", it) }
    if (!gecko.has("id")) gecko.put("id", geckoId)
    m.optJSONObject("background")?.let { bg ->
        val worker = bg.optString("service_worker")
        if (worker.isNotBlank() && !bg.has("scripts")) bg.put("scripts", JSONArray().put(worker))
    }
    // chrome's signing key and update server mean nothing to gecko
    m.remove("key")
    m.remove("update_url")
    return m.toString()
}
