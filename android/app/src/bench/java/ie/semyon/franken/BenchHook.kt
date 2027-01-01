package ie.semyon.franken

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.lang.ref.WeakReference

// bench build only: lets tools/bench drive the browser with
//   am broadcast -a ie.semyon.franken.BENCH --es cmd open --es arg https://...
// every command logs "FB cmd_done <uptime> <cmd> <result>" when it has run on the main thread
class BenchHook : ContentProvider() {
    private var activity = WeakReference<MainActivity>(null)
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(): Boolean {
        val app = context!!.applicationContext as Application
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) { if (a is MainActivity) activity = WeakReference(a) }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val cmd = i.getStringExtra("cmd") ?: return
                val arg = i.getStringExtra("arg").orEmpty()
                main.post {
                    val result = runCatching { run(cmd, arg) }.getOrElse { "error ${it.javaClass.simpleName}: ${it.message}" }
                    Perf.mark("cmd_done", "$cmd $result")
                }
            }
        }
        val filter = IntentFilter("ie.semyon.franken.BENCH")
        // adb sends these, so it has to be exported. the bench build is never shipped
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return true
    }

    private fun run(cmd: String, arg: String): String {
        val app = context!!.applicationContext as FrankenApp
        val store = app.store
        if (cmd == "setup") {
            // skip first run so the bench starts on a normal browser screen
            store.settings.engine = Engine.DDG
            store.flush()
            return "ok"
        }
        val b = activity.get()?.browser ?: return "no-activity"
        return when (cmd) {
            "open" -> b.newTab(arg, private = false).id.toString()
            "open_private" -> b.newTab(arg, private = true).id.toString()
            // "group|url", a new tab in that group's container
            "open_in" -> {
                val (g, url) = arg.split("|", limit = 2)
                if (store.groups.none { it.name == g }) store.groups += Group(g, 0xFF2D6CDF)
                val t = b.newTab(private = false)
                b.setGroup(t, g)
                b.load(t, url)
                t.id.toString()
            }
            "load" -> { b.active?.let { b.load(it, arg) }; "ok" }
            "select" -> { val list = b.tabsIn(false); b.select(list[arg.toInt().mod(list.size)]); "ok" }
            "close_active" -> { b.active?.let { b.close(it) }; b.undo = null; "ok" }
            "close_others" -> { val a = b.active; b.closeMany(b.store.tabs.filter { it !== a }); "ok" }
            "close_all" -> { b.closeMany(b.store.tabs.toList()); "ok" }
            "overlay" -> { b.ui.overlay = Overlay.valueOf(arg); "ok" }
            "settings" -> { b.ui.overlay = Overlay.SETTINGS; b.ui.settingsPage = arg.ifBlank { null }; "ok" }
            "edit" -> { b.ui.editing = arg == "1"; "ok" }
            "back" -> { b.active?.let { b.goBack(it) }; "ok" }
            "reload" -> { b.active?.let { b.reload(it) }; "ok" }
            "offline" -> { b.active?.let { b.saveOffline(it) }; "ok" }
            "trim" -> { b.trimSessions(arg.toIntOrNull() ?: 0); "ok" }
            "age" -> {
                val back = (arg.toLongOrNull() ?: 15) * 86_400_000L
                b.store.tabs.filter { it !== b.active }.forEach { it.lastUsed -= back }
                b.store.save(); "ok"
            }
            "gc" -> { Runtime.getRuntime().gc(); System.runFinalization(); Runtime.getRuntime().gc(); "ok" }
            "stats" -> {
                val rt = Runtime.getRuntime()
                val heapKb = (rt.totalMemory() - rt.freeMemory()) / 1024
                val state = File(app.filesDir, "state.json").length()
                "tabs=${store.tabs.size} live=${store.tabs.count { it.session != null }} history=${store.history.size} blocked=${b.active?.blocked ?: -1} " +
                    "closed=${store.closed.size} heapKb=$heapKb stateBytes=$state threads=${Thread.activeCount()}"
            }
            "flush" -> { store.flush(); "ok" }
            // "site|what", as if its permission question had been answered with always allow
            "allow" -> { val (host, what) = arg.split("|"); store.setSitePerm(host, what, ALLOW); "ok" }
            "blocklevel" -> { val l = BlockLevel.valueOf(arg); store.settings.blockLevel = l; b.blocker.setLevel(l); store.flush(); "ok" }
            else -> "unknown"
        }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    init { Log.d("FB", "bench hook loaded") }
}
