package ie.semyon.franken

import android.app.Application
import org.mozilla.geckoview.GeckoRuntime

class FrankenApp : Application() {
    // the runtime is created by the activity, never here: gecko's child processes
    // run this class too and must not start their own runtime
    var runtime: GeckoRuntime? = null
    var blocker: Blocker? = null
    val store by lazy { Perf.section("store.load") { Store(this).also { it.load() } } }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.BENCH) Perf.markAt("process_start", android.os.Process.getStartUptimeMillis(), android.os.Process.myPid())
    }
}
