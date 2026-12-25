package ie.semyon.franken

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebRequest
import java.io.File

// UPDATE and OPTIONAL list only what the extension doesn't have yet. data is what it says it collects, in mozilla's
// names such as "locationInfo", and has to be on screen next to the permissions
class InstallAsk(
    val ext: WebExtension,
    val kind: Kind,
    val permissions: List<String>,
    val origins: List<String>,
    val data: List<String>,
    private val answer: InstallAsk.(Boolean) -> Unit,
) {
    enum class Kind { INSTALL, UPDATE, OPTIONAL }

    private var answered = false
    fun onAnswer(allow: Boolean) {
        if (answered) return
        answered = true
        answer(this, allow)
    }
}

// the extensions the user added. the built-in blocker is Blocker's
class Extensions(private val b: Browser) {
    private val controller get() = b.runtime.webExtensionController

    val installed = mutableStateListOf<WebExtension>()
    val actions = HashMap<String, WebExtension.Action>()
    var ask by mutableStateOf<InstallAsk?>(null)
        private set
    var popup by mutableStateOf<GeckoSession?>(null)
        private set

    fun attach() {
        controller.promptDelegate = prompts
        controller.setAddonManagerDelegate(events)
        refresh()
    }

    fun closePopup() {
        popup?.close()
        popup = null
    }

    private fun refresh() {
        controller.list().accept { list ->
            installed.clear()
            installed += list.orEmpty().filter { !it.isBuiltIn }
            installed.forEach(::wire)
        }
    }

    private fun wire(e: WebExtension) {
        e.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                if (session == null) actions[extension.id] = action
            }

            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession> {
                closePopup()
                val s = GeckoSession()
                s.open(b.runtime)
                popup = s
                return GeckoResult.fromValue(s)
            }

            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = onOpenPopup(extension, action)
        })
        e.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession> {
                val tab = Tab(b.store.newId(), b.active?.private ?: false, details.url ?: "")
                tab.group = b.active?.group
                val s = b.makeSession(tab)
                tab.session = s
                b.store.tabs += tab
                b.main.post { b.select(tab) }
                return GeckoResult.fromValue(s)
            }

            override fun onOpenOptionsPage(source: WebExtension) {
                source.metaData.optionsPageUrl?.let { b.newTab(it) }
            }
        })
    }

    fun setEnabled(e: WebExtension, on: Boolean) {
        val source = WebExtensionController.EnableSource.USER
        (if (on) controller.enable(e, source) else controller.disable(e, source)).accept { refresh() }
    }

    fun uninstall(e: WebExtension) {
        controller.uninstall(e).accept { refresh() }
    }

    fun installFromUrl(url: String) {
        controller.install(url).accept(
            { refresh(); b.message = "Installed ${it?.metaData?.name}" },
            { b.message = "Install failed: ${it?.message}" },
        )
    }

    // a store page link, or a direct .xpi link
    fun install(url: String) = storeItem(url)?.let(::installFromStore) ?: installFromUrl(url)

    fun installFromStore(item: StoreItem) {
        b.message = "Getting the extension from ${item.store.label}"
        fun failed(e: Throwable?) {
            b.main.post { b.message = "Couldn't get the extension: ${e?.message ?: "unknown error"}" }
        }
        b.executor.fetch(WebRequest(item.downloadUrl)).accept({ response ->
            val body = response?.body ?: return@accept failed(null)
            b.io.execute {
                runCatching {
                    val bytes = body.use { it.readBytes() }
                    val url = when (item.store) {
                        ExtStore.FIREFOX -> amoXpiUrl(bytes.toString(Charsets.UTF_8)) ?: error("Mozilla didn't return a download")
                        ExtStore.CHROME, ExtStore.EDGE -> converted(item, bytes)
                    }
                    b.main.post { installFromUrl(url) }
                }.onFailure(::failed)
            }
        }, ::failed)
    }

    private fun converted(item: StoreItem, crx: ByteArray): String {
        val store = item.store.name.lowercase()
        val file = File(b.activity.cacheDir, "ext/$store-${item.id}.xpi")
        file.parentFile?.mkdirs()
        file.writeBytes(crxToXpi(crx, "${item.id}@$store.franken"))
        return Uri.fromFile(file).toString()
    }

    private val events = object : WebExtensionController.AddonManagerDelegate {
        // wires a new extension straight away, so a welcome tab it opens on install has somewhere to go
        override fun onInstalled(extension: WebExtension) {
            if (!extension.isBuiltIn) wire(extension)
            refresh()
        }

        override fun onUninstalled(extension: WebExtension) = refresh()
    }

    private fun question(
        extension: WebExtension,
        kind: InstallAsk.Kind,
        permissions: Array<String>,
        origins: Array<String>,
        data: List<String>,
        done: (Boolean) -> Unit,
    ) {
        val next = InstallAsk(extension, kind, permissions.toList(), origins.toList(), data) { ok ->
            if (ask === this) ask = null
            done(ok)
        }
        // an install is something the user just started, so it takes over. an extension asking by itself can't swap the
        // question someone is about to tap, it's turned down and can ask again
        if (b.activity.isDestroyed || ask != null && kind != InstallAsk.Kind.INSTALL) return next.onAnswer(false)
        ask?.onAnswer(false)
        ask = next
    }

    private val prompts = object : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            val r = GeckoResult<WebExtension.PermissionPromptResponse>()
            // technical data is optional here and the answer below always refuses it, so it isn't listed
            val data = dataCollectionPermissions.filter { it != "technicalAndInteraction" }
            question(extension, InstallAsk.Kind.INSTALL, permissions, origins, data) { ok ->
                r.complete(WebExtension.PermissionPromptResponse(ok, false, false))
            }
            return r
        }

        // gecko does nothing with a null result, so the extension or its update would wait forever without these two
        override fun onUpdatePrompt(
            extension: WebExtension,
            newPermissions: Array<String>,
            newOrigins: Array<String>,
            newDataCollectionPermissions: Array<String>,
        ) = allowOrDeny(extension, InstallAsk.Kind.UPDATE, newPermissions, newOrigins, newDataCollectionPermissions)

        override fun onOptionalPrompt(
            extension: WebExtension,
            permissions: Array<String>,
            origins: Array<String>,
            dataCollectionPermissions: Array<String>,
        ) = allowOrDeny(extension, InstallAsk.Kind.OPTIONAL, permissions, origins, dataCollectionPermissions)

        private fun allowOrDeny(
            extension: WebExtension,
            kind: InstallAsk.Kind,
            permissions: Array<String>,
            origins: Array<String>,
            data: Array<String>,
        ): GeckoResult<AllowOrDeny> {
            val r = GeckoResult<AllowOrDeny>()
            question(extension, kind, permissions, origins, data.toList()) { ok ->
                r.complete(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            return r
        }
    }
}
