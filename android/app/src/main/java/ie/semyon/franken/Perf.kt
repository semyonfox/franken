package ie.semyon.franken

import android.os.SystemClock
import android.os.Trace
import android.util.Log

// timing marks for tools/bench. BENCH is a compile-time false outside the bench build type, so R8 drops the calls
object Perf {
    fun mark(event: String, detail: Any? = "") {
        if (BuildConfig.BENCH) Log.i("FB", "$event ${SystemClock.uptimeMillis()} $detail")
    }

    fun markAt(event: String, uptimeMs: Long, detail: Any? = "") {
        if (BuildConfig.BENCH) Log.i("FB", "$event $uptimeMs $detail")
    }

    // perfetto slices, cheap when nothing is tracing
    inline fun <T> section(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try { return block() } finally { Trace.endSection() }
    }
}
