package ie.semyon.franken

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController

class MainActivity : FragmentActivity() {
    lateinit var browser: Browser
        private set
    var privateUnlocked by mutableStateOf(false)

    private var permissionCallback: ((Boolean) -> Unit)? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permissionCallback?.invoke(res.values.all { it })
        permissionCallback = null
    }

    private var filesCallback: ((List<Uri>) -> Unit)? = null
    private val singleFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        filesCallback?.invoke(listOfNotNull(uri))
        filesCallback = null
    }
    private val multiFileLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        filesCallback?.invoke(uris)
        filesCallback = null
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@registerForActivityResult
        contentResolver.openOutputStream(uri)?.use { it.write(app.store.exportJson(includeTabs = false).toString(2).toByteArray()) }
        browser.message = "Exported settings and layout"
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            app.store.importJson(JSONObject(text))
            browser.applyRuntimeSettings()
            browser.blocker.setLevel(app.store.settings.blockLevel)
        }.onSuccess { browser.message = "Imported" }.onFailure { browser.message = "That file isn't a Franken export" }
    }

    // the phone's own recogniser, offline where its language pack is installed. the result loads into a blank tab
    // or opens a new one in the same private or normal context
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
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

    fun voiceSearch() {
        runCatching { voiceLauncher.launch(voiceIntent()) }.onFailure { browser.message = "Voice search isn't available on this phone" }
    }

    // the system "remove animations" switch, which compose doesn't follow on its own
    val reduceMotion: Boolean get() = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private val app get() = application as FrankenApp

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Perf.mark("activity_create")
        val store = app.store
        Perf.mark("store_loaded", store.tabs.size)
        val runtime = app.runtime ?: Perf.section("runtime.create") { createRuntime(store) }.also { app.runtime = it }
        Perf.mark("runtime_created")
        val blocker = app.blocker ?: Blocker(runtime).also { app.blocker = it; it.install(store.settings.blockLevel) }
        browser = Browser(this, runtime, store, blocker)
        runtime.webExtensionController.promptDelegate = browser.extensionPrompt
        runtime.webExtensionController.setAddonManagerDelegate(browser.addonEvents)
        browser.applyRuntimeSettings()
        browser.refreshExtensions()

        // the intent goes first so a link opened from another app doesn't also wake the last tab, which would load a
        // second page in its own content process and compete with the one the user asked for
        handleIntent(intent)
        if (browser.active == null) {
            val last = store.tabs.filter { !it.private }.maxByOrNull { it.lastUsed }
            if (last == null) browser.newTab(private = false) else browser.select(last)
        }

        setContent { FrankenRoot(browser) }
        setFullscreen(false)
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

    private fun createRuntime(store: Store): GeckoRuntime {
        val s = store.settings
        if (s.clearOnExit) {
            // the previous session ended without a clean exit, so clear now as well
            store.tabs.clear()
            store.wipeHistory()
        }
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    .antiTracking(ContentBlocking.AntiTracking.STRICT)
                    .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    .strictSocialTrackingProtection(true)
                    .cookiePurging(true)
                    .queryParameterStrippingEnabled(true)
                    .queryParameterStrippingPrivateBrowsingEnabled(true)
                    .emailTrackerBlockingPrivateMode(true)
                    // forgets sites that only ever bounced you through a redirect to drop a tracking cookie
                    .bounceTrackingProtectionMode(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED)
                    .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                    .build(),
            )
            .globalPrivacyControlEnabled(true)
            .loginAutofillEnabled(false) // password managers use android autofill, gecko's own store stays out of the way
            .translationsOfferPopup(false)
            .extensionsWebAPIEnabled(true)
            .extensionsProcessEnabled(true)
            // no app zygote: it saved about 70 ms of cold start, but tabs forked from it can't reach android's
            // H.264 decoder, so every mp4 video failed with a metadata error while webm still played
            .appZygoteProcessEnabled(false)
            .consoleOutput(BuildConfig.DEBUG)
            .remoteDebuggingEnabled(BuildConfig.DEBUG)
            .aboutConfigEnabled(BuildConfig.DEBUG)
            .fontSizeFactor(s.textScale / 100f)
            .configFilePath(geckoConfig().absolutePath)
            .build()
        val runtime = GeckoRuntime.create(applicationContext, settings)
        runtime.webNotificationDelegate = WebNotifier(applicationContext)
        if (s.clearOnExit) runtime.storageController.clearData(StorageController.ClearFlags.ALL)
        return runtime
    }

    // this geckoview build lets the pref decide signing, and chrome/edge extensions are repackaged so can't carry
    // a mozilla signature. every install still goes through franken's permission prompt
    private fun geckoConfig() = java.io.File(filesDir, "geckoview-config.yaml").apply {
        // cookiebanners mode 1 = reject where gecko knows how, ublock's cookie lists hide the rest.
        // fingerprintingProtection is firefox's strict-mode set (canvas, fonts, hardware details), not the
        // resistFingerprinting one that breaks timezones and sites
        // gecko normally starts extension background pages only after the first page has loaded, which let that
        // page's ads through before ublock was running. starting it with the engine lets ublock hold those requests
        writeText(
            "prefs:\n  xpinstall.signatures.required: false\n" +
                "  cookiebanners.service.mode: 1\n  cookiebanners.service.mode.privateBrowsing: 1\n" +
                "  extensions.webextensions.background-delayed-startup: false\n" +
                "  privacy.fingerprintingProtection: true\n" +
                // tools/bench tries gecko prefs without a rebuild, lines like "  some.pref: value"
                (if (BuildConfig.BENCH) java.io.File(filesDir, "bench-prefs.yaml").takeIf { it.exists() }?.readText().orEmpty() else ""),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            ACTION_WEB_NOTIFICATION -> {
                WebNotifier.clicked(intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0))
                setIntent(Intent())
                return
            }
            // from the widget and the launcher shortcuts
            ACTION_NEW_TAB, ACTION_NEW_PRIVATE -> {
                val private = intent.action == ACTION_NEW_PRIVATE
                browser.ui.overlay = Overlay.NONE
                browser.newTab(private = private)
                // a locked private tab shows its unlock first, the address waits until then
                browser.ui.editing = !private || !app.store.settings.lockPrivate || privateUnlocked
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
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
            else -> null
        } ?: return
        browser.newTab(text, private = false).fromApp = intent.action == Intent.ACTION_VIEW
        setIntent(Intent())
    }

    // set by the tab switcher while its private page is showing, which can happen with a normal tab active
    var privateListShown = false
        set(v) { field = v; onActiveTabChanged() }

    fun onActiveTabChanged() {
        // keep private pages and the private tab list out of screenshots and the recents preview
        if (browser.active?.private == true || privateListShown) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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

    fun requestAndroidPermissions(perms: List<String>, done: (Boolean) -> Unit) {
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return done(true)
        permissionCallback = done
        permissionLauncher.launch(missing.toTypedArray())
    }

    fun pickFiles(mimes: List<String>, multiple: Boolean, done: (List<Uri>) -> Unit) {
        filesCallback = done
        val types = mimes.filter { it.contains('/') }.ifEmpty { listOf("*/*") }.toTypedArray()
        if (multiple) multiFileLauncher.launch(types) else singleFileLauncher.launch(types)
    }

    fun exportSettings() = exportLauncher.launch("franken-settings.json")
    fun importSettings() = importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))

    fun unlockPrivate(done: (Boolean) -> Unit = {}) {
        val allowed = if (Build.VERSION.SDK_INT >= 30) {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        if (BiometricManager.from(this).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
            // no lock screen set up, nothing to check against
            privateUnlocked = true
            return done(true)
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                privateUnlocked = true
                done(true)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(false)
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock private tabs")
            .setAllowedAuthenticators(allowed)
            .apply { if (Build.VERSION.SDK_INT < 30) setNegativeButtonText("Cancel") }
            .build()
        prompt.authenticate(info)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val meta = browser.videoFullscreen ?: return
        if (Build.VERSION.SDK_INT >= 26 && meta.width > 0 && meta.height > 0) {
            val ratio = Rational(meta.width.toInt(), meta.height.toInt())
            val clamped = when {
                ratio.toFloat() > 2.39f -> Rational(239, 100)
                ratio.toFloat() < 1 / 2.39f -> Rational(100, 239)
                else -> ratio
            }
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(clamped).build()) }
        }
    }

    override fun onStart() {
        super.onStart()
        browser.onForeground()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // the system is about to start killing background apps, drop every session but the visible one
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && ::browser.isInitialized) browser.trimSessions(0)
    }

    override fun onStop() {
        super.onStop()
        if (isInPictureInPictureMode) return
        browser.onBackground()
        if (app.store.settings.lockPrivate) privateUnlocked = false
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && app.store.settings.clearOnExit) {
            app.store.tabs.clear()
            app.store.wipeHistory()
            app.runtime?.storageController?.clearData(StorageController.ClearFlags.ALL)
        }
    }
}
