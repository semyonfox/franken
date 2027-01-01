package ie.semyon.franken

import android.app.Application
import android.os.Process
import java.io.File
import org.mozilla.gecko.process.GeckoProcessManager
import org.mozilla.gecko.process.GeckoProcessType
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController

class FrankenApp : Application() {
    // made on first use by the activity or the push service, never in onCreate: gecko's child processes run this
    // class too and must not start their own runtime
    var runtime: GeckoRuntime? = null
        private set
    // comes with the runtime
    lateinit var blocker: Blocker
        private set
    val store by lazy { Perf.section("store.load") { Store(this).also { it.load() } } }
    val transfers by lazy { Transfers(this) }
    val push by lazy { WebPush(this) }
    // the open browser's toast, for things that happen outside a tab like a push subscription failing
    var toast: ((String) -> Unit)? = null

    fun pushMessage(text: String) = toast?.invoke(text)

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.BENCH) Perf.markAt("process_start", Process.getStartUptimeMillis(), Process.myPid())
    }

    fun ensureRuntime(): GeckoRuntime {
        runtime?.let { return it }
        val r = Perf.section("runtime.create") { createRuntime(store) }
        runtime = r
        blocker = Blocker(this, r).also { it.install(store.settings.blockLevel) }
        return r
    }

    private var preloaded = false

    // a page needs a graphics process, one for ublock and one for itself. gecko starts them one after another once it's
    // up, so android gets going on them while gecko is still booting. only for a page about to open, push doesn't need it.
    // GeckoRuntime.warmUp does the same for a single one
    fun preloadProcesses() {
        if (preloaded) return
        preloaded = true
        GeckoProcessManager.getInstance().preload(GeckoProcessType.GPU, GeckoProcessType.CONTENT, GeckoProcessType.CONTENT)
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
            // gecko only calls onOfferTranslate with this on. the offer is franken's chip, not a popup
            .translationsOfferPopup(true)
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
        val runtime = GeckoRuntime.create(this, settings)
        runtime.webNotificationDelegate = WebNotifier(this)
        runtime.webPushController.setDelegate(push)
        if (s.clearOnExit) runtime.storageController.clearData(StorageController.ClearFlags.ALL)
        return runtime
    }

    // this geckoview build lets the pref decide signing, and chrome/edge extensions are repackaged so can't carry
    // a mozilla signature. every install still goes through franken's permission prompt
    private fun geckoConfig() = File(filesDir, "geckoview-config.yaml").apply {
        // fingerprintingProtection is firefox's strict-mode set (canvas, fonts, hardware details), not the
        // resistFingerprinting one that breaks timezones and sites
        writeText(
            "prefs:\n  xpinstall.signatures.required: false\n" +
                "  browser.download.open_pdf_attachments_inline: false\n" +
                "  privacy.fingerprintingProtection: true\n" +
                // the ui thread waits on the gpu process to resume the page surface. gecko only kills a hung one after
                // 10 s, past android's 5 s input anr, so give up and restart it sooner
                "  layers.gpu-process.ipc_reply_timeout_ms: 3000\n" +
                // a hidden page's timers are slowed down, its workers' only with this. firefox has it on in nightly so
                // far. a page that's playing sound is left alone
                "  dom.workers.throttling.enabled: true\n" +
                // tools/bench tries gecko prefs without a rebuild, lines like "  some.pref: value"
                (if (BuildConfig.BENCH) File(filesDir, "bench-prefs.yaml").takeIf { it.exists() }?.readText().orEmpty() else ""),
        )
    }
}
