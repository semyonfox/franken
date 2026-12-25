package ie.semyon.franken

import android.Manifest
import android.os.Build
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission

// only the first answer counts, for the same reason as PendingPrompt
class PermissionAsk(
    val host: String,
    val label: String,
    val private: Boolean,
    val session: GeckoSession,
    private val answer: PermissionAsk.(allow: Boolean, remember: Boolean) -> Unit,
) {
    private var answered = false
    fun onAnswer(allow: Boolean, remember: Boolean) {
        if (answered) return
        answered = true
        answer(this, allow, remember)
    }
}

private val LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
private val NOTIFICATIONS = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

// what sites may do, for tabs and installed sites alike. the answers are kept per site, and website settings shows them
class PagePermissions(private val page: PermissionHost, private val private: Boolean) : PermissionDelegate {
    private val saved get() = page.store.sitePerms

    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
        val list = permissions?.toList().orEmpty()
        if (list.isEmpty()) return callback.grant()
        // gecko asks for the camera and microphone through whichever window it opened last, not the page that wants
        // them, so those go by the page on screen now. the site itself is still asked about under its own session
        val device = list.any { it == Manifest.permission.CAMERA || it == Manifest.permission.RECORD_AUDIO }
        val asker = (if (device) page.front else session) ?: return callback.reject()
        page.requestAndroid(asker, list, page.watchSite(asker)) { ok -> if (ok) callback.grant() else callback.reject() }
    }

    override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int> {
        val host = hostOf(perm.uri)
        fun answer(allow: Boolean) = GeckoResult.fromValue(if (allow) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
        fun ask(key: String, label: String) = ask(session, host, listOf(key)) { label }
        return when (perm.permission) {
            PermissionDelegate.PERMISSION_GEOLOCATION -> withAndroid(session, LOCATION, ask("location", "know your location"))
            // private tabs never get to notify, like firefox: a notification would outlive the tab
            PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION ->
                if (private) answer(false) else withAndroid(session, NOTIFICATIONS, ask("notify", "send you notifications"))
            PermissionDelegate.PERMISSION_PERSISTENT_STORAGE, PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> answer(true)
            PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> answer(saved[host]?.get("autoplay") == ALLOW)
            PermissionDelegate.PERMISSION_XR -> answer(false)
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> ask("drm", "play protected (DRM) video")
            PermissionDelegate.PERMISSION_STORAGE_ACCESS ->
                ask("storage", "use cookies while embedded on ${hostOf(perm.thirdPartyOrigin.orEmpty())}")
            PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS, PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS ->
                ask("localnet", "connect to devices on your network")
            else -> GeckoResult.fromValue(perm.value)
        }
    }

    override fun onMediaPermissionRequest(
        session: GeckoSession,
        uri: String,
        video: Array<out PermissionDelegate.MediaSource>?,
        audio: Array<out PermissionDelegate.MediaSource>?,
        callback: PermissionDelegate.MediaCallback,
    ) {
        if (video?.isEmpty() == true || audio?.isEmpty() == true || (video == null && audio == null)) return callback.reject()
        val here = page.watchSite(session)
        val wanted = listOfNotNull(video?.let { "camera" }, audio?.let { "microphone" })
        ask(session, hostOf(uri), wanted) { "use your " + it.joinToString(" and ") }.accept { v ->
            if (v == ContentPermission.VALUE_ALLOW && here()) callback.grant(video?.firstOrNull(), audio?.firstOrNull())
            else callback.reject()
        }
    }

    // a site that's allowed can still need android's own permission. without it gecko gets "ask again", because it would
    // keep a deny for good while franken's settings still say the site is allowed
    private fun withAndroid(session: GeckoSession, perms: List<String>, site: GeckoResult<Int>): GeckoResult<Int> {
        val here = page.watchSite(session)
        return site.then { v ->
            val result = GeckoResult<Int>()
            if (v == ContentPermission.VALUE_ALLOW) page.requestAndroid(session, perms, here) { ok ->
                result.complete(if (ok) v else ContentPermission.VALUE_PROMPT)
            } else result.complete(v)
            result
        }
    }

    private fun ask(session: GeckoSession, host: String, keys: List<String>, label: (List<String>) -> String): GeckoResult<Int> {
        val known = saved[host].orEmpty()
        // without a host there is no site to name in the question or to save the answer under
        if (host.isBlank() || keys.any { known[it] == BLOCK }) return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
        val pending = keys.filter { known[it] != ALLOW }
        if (pending.isEmpty()) return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
        if (!page.onScreen(session)) return GeckoResult.fromValue(ContentPermission.VALUE_PROMPT)
        val result = GeckoResult<Int>()
        page.permissionAsk?.onAnswer(false, false)
        page.permissionAsk = PermissionAsk(host, label(pending), private, session) { allow, remember ->
            if (page.permissionAsk === this) page.permissionAsk = null
            if (remember && !private) pending.forEach { page.store.setSitePerm(host, it, if (allow) ALLOW else BLOCK) }
            result.complete(
                when {
                    allow -> ContentPermission.VALUE_ALLOW
                    remember -> ContentPermission.VALUE_DENY
                    // gecko writes a deny down for good. this one is still a no to the page, which may ask again later
                    else -> ContentPermission.VALUE_PROMPT
                },
            )
        }
        return result
    }
}
