package ie.semyon.franken

import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.StorageController
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_BACKUP_BYTES = 16L * 1024 * 1024

// the widest shape android accepts for picture in picture, and turned on its side the tallest
private const val PIP_WIDEST = 2.39

class MainActivity : FragmentActivity() {
    lateinit var browser: Browser
        private set
    var privateUnlocked by mutableStateOf(false)

    private class PermissionRequest(val perms: List<String>, val wanted: () -> Boolean, val done: (Boolean) -> Unit)

    // android shows one permission dialog at a time and cancels any other request on the spot, so they wait their turn
    private val permissionRequests = mutableListOf<PermissionRequest>()
    // what the dialog on screen is asking for
    private var askedPermissions = emptyList<String>()
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val asked = askedPermissions
        askedPermissions = emptyList()
        // one answer settles every request it covers, since android takes a second refusal as final
        val answered = permissionRequests.filter { asked.containsAll(missingPermissions(it.perms)) }
        permissionRequests.removeAll(answered)
        // a cancelled dialog reports nothing at all, so go by what is granted now and not by the result
        answered.forEach { it.done(missingPermissions(it.perms).isEmpty()) }
        askForPermissions()
        refreshPip()
    }

    private var filesCallback: ((List<Uri>) -> Unit)? = null
    private val singleFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { finishFiles(listOfNotNull(it)) }
    private val multiFileLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { finishFiles(it) }
    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { finishFiles(listOfNotNull(it)) }

    private fun finishFiles(uris: List<Uri>) {
        val done = filesCallback
        filesCallback = null
        done?.invoke(uris)
    }

    var pendingBackup by mutableStateOf<Backup?>(null)
        private set

    fun finishRestore(restore: Boolean) {
        val backup = pendingBackup ?: return
        pendingBackup = null
        if (!restore) return
        browser.restore(backup)
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            val snapshot = Snapshot.takeSnapshot()
            try {
                withContext(Dispatchers.IO) {
                    val bytes = snapshot.enter { app.store.exportJson(forBackup = true).toString().toByteArray() }
                    if (bytes.size > MAX_BACKUP_BYTES) throw FileTooLarge()
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                browser.message = "Backup exported"
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileTooLarge) {
                browser.message = "Backup exceeds the 16 MB limit"
            } catch (_: Exception) {
                browser.message = "Couldn't write the backup"
            } finally {
                snapshot.dispose()
            }
        }
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    val bytes = ByteArrayOutputStream()
                    checkNotNull(contentResolver.openInputStream(uri)).use { it.copyBounded(bytes, MAX_BACKUP_BYTES) }
                    bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").trimStart()
                }
                if (text.startsWith("{")) {
                    pendingBackup = withContext(Dispatchers.Default) { Backup.parse(text) }
                } else {
                    val links = withContext(Dispatchers.Default) { parseBookmarks(text) }
                    browser.message = when (val n = app.store.addBookmarks(links)) {
                        0 -> "No new bookmarks in that file"
                        1 -> "Added 1 bookmark to Saved"
                        else -> "Added $n bookmarks to Saved"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileTooLarge) {
                browser.message = "Choose a file under 16 MB"
            } catch (_: Exception) {
                browser.message = "Couldn't read a valid Franken backup or bookmarks file"
            }
        }
    }

    // the phone's own recogniser, offline where its language pack is installed. the result loads into a blank tab
    // or opens a new one in the same private or normal context
    private var listening = false
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        listening = false
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (text.isNullOrEmpty()) return@registerForActivityResult
        val tab = browser.active
        if (tab != null && tab.isBlank) browser.load(tab, text) else browser.newTab(text)
    }

    private fun voiceIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Search or say an address")

    val canVoiceSearch by lazy { voiceIntent().resolveActivity(packageManager) != null }

    // whether links from other apps come here. refreshed on every start, the user can change it in system settings
    var isDefaultBrowser by mutableStateOf(true)
        private set
    var canAskDefault by mutableStateOf(false)
        private set

    fun refreshDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            canAskDefault = rm.isRoleAvailable(RoleManager.ROLE_BROWSER)
            isDefaultBrowser = rm.isRoleHeld(RoleManager.ROLE_BROWSER)
        } else {
            val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            isDefaultBrowser = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
            canAskDefault = true
        }
    }

    private var roleAskedAt = 0L
    private val roleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        refreshDefault()
        // android stops showing the role dialog after it's been declined twice and answers at once, so a quick
        // refusal goes to the default apps screen instead of doing nothing
        if (r.resultCode != RESULT_OK && !isDefaultBrowser && SystemClock.uptimeMillis() - roleAskedAt < 600) openDefaultAppsSettings()
    }

    fun askToBeDefault() {
        if (Build.VERSION.SDK_INT >= 29 && !isDefaultBrowser) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                roleAskedAt = SystemClock.uptimeMillis()
                runCatching { roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)) }.onSuccess { return }
            }
        }
        openDefaultAppsSettings()
    }

    private fun openDefaultAppsSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
            .onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    fun voiceSearch() {
        listening = true
        refreshPip()
        runCatching { voiceLauncher.launch(voiceIntent()) }.onFailure {
            listening = false
            browser.message = "Voice search isn't available on this phone"
        }
    }

    // the system "remove animations" switch, which compose doesn't follow on its own
    val reduceMotion: Boolean get() = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private val app get() = application as FrankenApp

    // files other apps open with or share to franken
    private val incoming = IncomingFiles(this)

    // gecko boots on its own thread and everything a page needs waits for it, so it goes before the activity's own setup.
    // not in FrankenApp.onCreate, which also runs for widgets, downloads and push
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        (base.applicationContext as FrankenApp).ensureRuntime()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Perf.mark("activity_create")
        val store = app.store
        Perf.mark("store_loaded", store.tabs.size)
        val runtime = app.ensureRuntime()
        Perf.mark("runtime_created")
        val blocker = app.blocker!!
        browser = Browser(this, runtime, store, blocker)
        // android keeps the last activity's picture in picture parameters when it recreates one, and the sideways turn
        // a landscape video asked for. nothing is fullscreen yet in the new one
        pipArmed = savedInstanceState != null
        if (savedInstanceState != null) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        browser.rewire()
        app.toast = { browser.message = it }
        runtime.webExtensionController.promptDelegate = browser.extensionPrompt
        runtime.webExtensionController.setAddonManagerDelegate(browser.addonEvents)
        browser.applyRuntimeSettings()
        browser.refreshExtensions()

        // the intent goes first so a link opened from another app doesn't also wake the last tab, which would load a
        // second page in its own content process and compete with the one the user asked for.
        // a recreated activity, or one relaunched from recents after its process died, gets the intent that first
        // started the task again. it was handled then, and opening its link again would fetch a finished download twice
        val replayed = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!replayed) handleIntent(intent)
        if (browser.active == null) {
            val last = store.tabs.filter { !it.private }.maxByOrNull { it.lastUsed }
            if (last == null) browser.newTab(private = false) else browser.select(last)
        }
        if (browser.active?.isBlank == false) app.preloadProcesses()

        setContent {
            FrankenRoot(browser)
            // themed like the root, and kept out of screenshots when either file is private
            incoming.Prompt()
        }
        window.decorView.post {
            // nothing starts ublock on a new tab page, and the first search would wait for all of it. runs after the
            // first frame, so it doesn't slow that down
            if (browser.active?.isBlank == true) {
                app.preloadProcesses()
                blocker.warmUp()
            }
            if (getSharedPreferences("transfers", MODE_PRIVATE).contains("queue")) app.transfers.reconcile()
        }
        setFullscreen(false)
        // the transition starts from where the video is, which moves when the bars go or the screen turns
        browser.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshPip() }
        lifecycleScope.launch { snapshotFlow { pageAlone() }.collect { refreshPip() } }
        Perf.mark("activity_created")
        if (BuildConfig.BENCH) {
            val v = window.decorView
            v.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
                var done = false
                override fun onDraw() {
                    if (done) return
                    done = true
                    Perf.mark("first_draw")
                    v.post { v.viewTreeObserver.removeOnDrawListener(this) }
                }
            })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        front = true
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        privateSearch = null
        // before the text path, so a file uri never becomes a tab
        if (incoming.handle(intent)) {
            setIntent(Intent())
            return
        }
        when (intent.action) {
            ACTION_DOWNLOADS -> {
                browser.ui.editing = false
                browser.ui.settingsPage = "downloads"
                browser.ui.overlay = Overlay.SETTINGS
                setIntent(Intent())
                return
            }
            ACTION_WEB_NOTIFICATION -> {
                WebNotifier.clicked(intent, browser)
                setIntent(Intent())
                return
            }
            // from the widget and the launcher shortcuts
            ACTION_NEW_TAB, ACTION_NEW_PRIVATE -> {
                val private = intent.action == ACTION_NEW_PRIVATE
                browser.ui.overlay = Overlay.NONE
                val tab = browser.newTab(private = private)
                // a locked private tab shows its unlock first, the address waits until then
                val locked = private && app.store.settings.lockPrivate && !privateUnlocked
                browser.ui.editing = !locked
                if (locked) {
                    privateSearch = PrivateSearch(tab)
                    privateSearchRequest++
                }
                setIntent(Intent())
                return
            }
            ACTION_VOICE -> {
                browser.ui.overlay = Overlay.NONE
                voiceSearch()
                setIntent(Intent())
                return
            }
        }
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            // apps often share a title and a link together, the link is the part to open
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { t ->
                Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(t)?.value?.trimEnd('.', ',', ')', ']', '>', '"', '\'') ?: t
            }
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
            // "search with franken" in other apps' text selection menus. a selected address opens, anything else
            // is searched even when it looks like a domain, since that's what the menu item says
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { if (isHttp(it)) it else app.store.searchUrl(it) }
            else -> null
        }?.let {
            // other apps don't get to open file, data, about or view-source addresses
            if (it.trim().substringBefore(':').lowercase() in setOf("file", "data", "about", "view-source")) app.store.searchUrl(it) else it
        } ?: return
        val custom = intent.action == Intent.ACTION_VIEW && intent.hasExtra(CustomTabsIntent.EXTRA_SESSION)
        browser.ui.overlay = Overlay.NONE
        browser.ui.editing = false
        browser.newTab(text, private = false).apply {
            fromApp = intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_PROCESS_TEXT
            this.custom = custom
        }
        setIntent(Intent())
    }

    // set by the tab switcher while its private page is showing, which can happen with a normal tab active
    var privateListShown = false
        set(v) { field = v; onActiveTabChanged() }

    fun onActiveTabChanged() {
        if (browser.active !== privateSearch?.tab) privateSearch = null
        // keep private pages and the private tab list out of screenshots and the recents preview
        if (browser.active?.private == true || privateListShown) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun setSystemBarIcons(dark: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    fun setFullscreen(on: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) {
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.navigationBars())
            if (browser.store.settings.hideStatusBar) c.hide(WindowInsetsCompat.Type.statusBars()) else c.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    // wanted is asked when the request's turn comes. a page passes whether it's still on screen, so a tab that closed or
    // was left while waiting doesn't put up a dialog
    fun requestAndroidPermissions(perms: List<String>, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit) {
        if (missingPermissions(perms).isEmpty()) return done(true)
        if (isDestroyed) return done(false)
        permissionRequests += PermissionRequest(perms, wanted, done)
        askForPermissions()
        refreshPip()
    }

    private fun missingPermissions(perms: List<String>) =
        perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

    // the dialog can't be answered in the picture in picture window or started from the background, so it waits
    private fun askForPermissions() {
        while (askedPermissions.isEmpty() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isInPictureInPictureMode) {
            val next = permissionRequests.firstOrNull() ?: return
            val missing = missingPermissions(next.perms)
            if (missing.isNotEmpty() && next.wanted()) {
                askedPermissions = missing
                permissionLauncher.launch(missing.toTypedArray())
            } else {
                // granted while it waited, or nobody is there to ask any more
                permissionRequests.remove(next)
                next.done(missing.isEmpty())
            }
        }
    }

    fun pickFiles(mimes: List<String>, multiple: Boolean, folder: Boolean, done: (List<Uri>) -> Unit) {
        if (filesCallback != null) return done(emptyList())
        filesCallback = done
        refreshPip()
        val types = mimes.filter { it.contains('/') }.ifEmpty { listOf("*/*") }.toTypedArray()
        runCatching {
            when {
                folder -> folderLauncher.launch(null)
                multiple -> multiFileLauncher.launch(types)
                else -> singleFileLauncher.launch(types)
            }
        }.onFailure {
            browser.message = "No file picker found on this phone"
            finishFiles(emptyList())
            refreshPip()
        }
    }

    fun exportSettings() = exportLauncher.launch("franken-backup.json")
    fun importSettings() = importLauncher.launch(arrayOf("application/json", "text/html", "text/plain", "*/*"))

    // the locked tab the widget or shortcut opened to search from. each tap makes its own, even for the same tab
    private class PrivateSearch(val tab: Tab)
    private var privateSearch: PrivateSearch? = null
    // goes up with each of those, so a lock that's already on screen knows to ask again
    var privateSearchRequest by mutableIntStateOf(0)
        private set
    // android is asking for the fingerprint or screen lock
    private var unlocking = false

    // the keyboard only comes up for a window with focus, which the unlock dialog may still have when it succeeds
    private fun openPrivateSearch() {
        val tab = privateSearch?.tab ?: return
        if (!privateUnlocked || !hasWindowFocus()) return
        privateSearch = null
        if (browser.active === tab && tab.isBlank && browser.ui.overlay == Overlay.NONE) browser.ui.editing = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) openPrivateSearch()
    }

    fun unlockPrivate(done: (Boolean) -> Unit = {}) {
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            // no lock screen set up, nothing to check against
            privateUnlocked = true
            openPrivateSearch()
            return done(true)
        }
        val search = privateSearch
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                unlocking = false
                // the prompt outlives an activity that android recreates, the new one asks for itself
                if (isDestroyed) return done(false)
                privateUnlocked = true
                openPrivateSearch()
                done(true)
            }

            // also when nothing can check it right now, which leaves the tabs locked
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                unlocking = false
                // a prompt cancelled by leaving can report it after the widget was tapped again, that search still stands
                if (privateSearch === search) privateSearch = null
                done(false)
            }
        })
        // the screen lock is always offered, so there's no cancel button to name. androidx allows this pair on every version
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock private tabs")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        unlocking = true
        prompt.authenticate(info)
    }

    // ---- picture in picture ---------------------------------------------------

    // android was told to open the window by itself
    private var pipArmed = false
    // the page told it's in picture in picture, which has to hear when that ends even if the tab changed since
    private var pipSession: GeckoSession? = null
    // stopped in picture in picture with the phone in use
    private var pipClosed = false
    // resumed, or about to be because an intent came in. in picture in picture the activity is only paused
    private var front = false

    // a fullscreen page with nothing of franken's over it. private tabs never count, the window would sit over other
    // apps with the lock already open. fullscreen is read first and ends it for nearly every page, so the download
    // queue isn't loaded before the first frame just to look for its dialogs
    private fun pageAlone(): Boolean {
        val b = browser
        val ui = b.ui
        return b.fullscreen && b.active?.private == false &&
            ui.overlay == Overlay.NONE && !ui.editing && !ui.translatePicker && !ui.addShortcut &&
            b.prompt == null && b.permissionAsk == null && b.contextAsk == null &&
            b.installAsk == null && b.popupSession == null &&
            // a private file stays hidden behind a normal tab, and so does another tab's upload
            b.fileSession?.private != false && b.uploads.offer?.tab !== b.active &&
            pendingBackup == null && b.store.notice == null && b.transfers.prompts.none { !it.item.private }
    }

    // the video that may leave the app in a small window
    private fun pipVideo(): MediaSession.ElementMetadata? {
        val tab = browser.active ?: return null
        if (tab.id !in browser.store.playing || !pageAlone()) return null
        // a dialog or picker this activity opened is waiting for an answer
        if (permissionRequests.isNotEmpty() || filesCallback != null || listening) return null
        // gecko sends empty details when the fullscreen element has no video in it
        return browser.videoFullscreen?.takeIf { it.videoTrackCount > 0 || it.width > 0 }
    }

    private fun pipParamsFor(video: MediaSession.ElementMetadata): PictureInPictureParams.Builder {
        val aspect = when {
            // the size is 0 until the video has loaded enough to know it
            video.width <= 0 || video.height <= 0 -> Rational(16, 9)
            video.width > video.height * PIP_WIDEST -> Rational(239, 100)
            video.height > video.width * PIP_WIDEST -> Rational(100, 239)
            else -> Rational(video.width.toInt(), video.height.toInt())
        }
        val params = PictureInPictureParams.Builder().setAspectRatio(aspect)
        val rect = Rect()
        // the video sits in the middle of the page with black bars on two sides, leave those out
        if (!isInPictureInPictureMode && browser.view.getGlobalVisibleRect(rect)) {
            val width = min(rect.width(), (rect.height() * aspect.toFloat()).roundToInt())
            val height = min(rect.height(), (rect.width() / aspect.toFloat()).roundToInt())
            rect.inset((rect.width() - width) / 2, (rect.height() - height) / 2)
            params.setSourceRectHint(rect)
        }
        return params
    }

    // call on the main thread after playback, fullscreen, the session or the selected tab changes.
    // from android 12 the system opens the window itself on the way home, so it has to know beforehand
    fun refreshPip() {
        if (!::browser.isInitialized) return
        if (isInPictureInPictureMode && !front && (!browser.fullscreen || browser.active?.private == true)) {
            // the video is gone and the small window would show an ordinary page. this closes it
            moveTaskToBack(true)
            return
        }
        if (Build.VERSION.SDK_INT < 31) return
        val video = pipVideo()
        if (video == null && !pipArmed) return
        val params = if (video != null) pipParamsFor(video) else PictureInPictureParams.Builder()
        // android throws when the phone doesn't support it or the shape changes too often, the next refresh tries again
        runCatching { setPictureInPictureParams(params.setAutoEnterEnabled(video != null).build()) }
            .onSuccess { pipArmed = video != null }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= 31) return
        val video = pipVideo() ?: return
        // refused when the user turned it off for franken, and some phones throw instead
        runCatching { enterPictureInPictureMode(pipParamsFor(video).build()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) pipSession = browser.view.session
        pipSession?.takeIf { it.isOpen }?.compositorController?.onPipModeChanged(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            val tab = browser.active
            // the user closed the window, so its video shouldn't play on unseen. android stops the activity before it
            // gets here only then, never when the window is expanded. one refreshPip closed has left fullscreen already
            if (pipClosed && browser.fullscreen && tab != null && tab.session === pipSession) MediaService.pause(applicationContext, tab.id)
            pipSession = null
        }
        // the user has left the app even though it isn't stopped, and the window can stay up for hours
        if (isInPictureInPictureMode && app.store.settings.lockPrivate) privateUnlocked = false
        askForPermissions()
        refreshPip()
    }

    override fun onStart() {
        super.onStart()
        pipClosed = false
        refreshDefault()
        // opens of franken itself, an app's custom tab doesn't count towards the default browser banner
        if (browser.active?.custom != true) {
            app.store.settings.opens++
            app.store.save()
        }
        browser.onForeground()
    }

    override fun onResume() {
        super.onResume()
        front = true
        askForPermissions()
        refreshPip()
    }

    override fun onPause() {
        super.onPause()
        front = false
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // android sends this every time the app is cached, not only when memory is short. closing every background tab
        // here made them all reload after a glance at another app, so keep the usual few
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && ::browser.isInitialized) browser.trimSessions(KEEP_SESSIONS)
    }

    override fun onStop() {
        super.onStop()
        // a locked phone stops it too, and the window can then be expanded without being shown in between.
        // pipSession because before android 11 isInPictureInPictureMode asks the system, where the window is already gone
        pipClosed = pipSession != null && getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        // also from picture in picture, which only pauses: a stop means its window was closed or the screen went off
        browser.onBackground()
        // before android 11 the screen lock is asked for on a screen of its own, which stops this one too
        if (Build.VERSION.SDK_INT >= 30 || !unlocking) privateSearch = null
        if (app.store.settings.lockPrivate) privateUnlocked = false
    }

    override fun onDestroy() {
        super.onDestroy()
        app.toast = null
        // pages are still waiting for all of these. their tabs live on, and a late answer would go to the next activity
        browser.dismissPendingRequests()
        val unanswered = permissionRequests.toList()
        permissionRequests.clear()
        unanswered.forEach { it.done(false) }
        finishFiles(emptyList())
        if (isFinishing && app.store.settings.clearOnExit) {
            browser.clearSessions()
            app.store.wipeHistory()
            app.runtime?.storageController?.clearData(StorageController.ClearFlags.ALL)
        }
    }
}
