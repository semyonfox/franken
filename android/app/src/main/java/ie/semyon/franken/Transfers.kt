package ie.semyon.franken

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.system.ErrnoException
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.mozilla.geckoview.GeckoWebExecutor
import java.io.IOException

data class DownloadPrompt(val item: Transfer, val duplicate: Download?, val collision: Boolean)

private const val JOB_ID = 8703
private const val MAX_RUNNING = 2

private val WAITING_TO_RUN = setOf(TransferState.QUEUED, TransferState.WAITING, TransferState.RETRY)
private val UNFINISHED = WAITING_TO_RUN + TransferState.ACTIVE

class Transfers(private val app: FrankenApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("transfers", Context.MODE_PRIVATE)
    private val network = app.getSystemService(ConnectivityManager::class.java)
    private val scheduler = app.getSystemService(JobScheduler::class.java)
    private val running = mutableMapOf<Transfer, Job>()
    private val retries = mutableMapOf<Transfer, Job>()
    private val executor by lazy { GeckoWebExecutor(app.ensureRuntime()) }
    private var observing = false
    private var ticking: Job? = null
    private var requestedService = false
    internal var service: DownloadService? = null
    internal var job: DownloadJob? = null
    val items = mutableStateListOf<Transfer>()
    val prompts = mutableStateListOf<DownloadPrompt>()
    var folder by mutableStateOf(prefs.getString("folder", "").orEmpty())
        private set
    var wifiOnly by mutableStateOf(prefs.getBoolean("wifi", false))
        private set
    var ask by mutableStateOf(prefs.getBoolean("ask", false))
        private set
    val needsFolder get() = Build.VERSION.SDK_INT < 29 && folder.isEmpty()
    val hasWork get() = running.isNotEmpty() || items.any { it.state in WAITING_TO_RUN }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) = reconcile()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = reconcile()
    }

    init {
        val saved = prefs.getString("queue", null)
        if (saved != null) {
            runCatching { JSONArray(saved).forEachObj { o -> runCatching { items.add(Transfer.restore(o)) } } }
        }
        // private and provider-backed partials can outlive a process, never an abandoned job
        val live = items.mapTo(hashSetOf()) { "transfer-${it.id}.part" }
        val now = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            app.noBackupFilesDir.listFiles()?.filter {
                it.name.startsWith("transfer-") && it.name.endsWith(".part") && it.name !in live && it.lastModified() < now
            }?.forEach { it.delete() }
            for (name in listOf("tool-shares", "tool-input", "tool-work")) {
                val expiry = if (name == "tool-shares") now - 86_400_000 else now
                java.io.File(app.cacheDir, name).listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.deleteRecursively() }
            }
        }
    }

    fun setDestination(value: String) {
        folder = value
        prefs.edit().putString("folder", value).apply()
    }

    fun setAskEachTime(value: Boolean) {
        ask = value
        prefs.edit().putBoolean("ask", value).apply()
    }

    fun setWifi(value: Boolean) {
        wifiOnly = value
        prefs.edit().putBoolean("wifi", value).apply()
        if (job == null) scheduler.cancel(JOB_ID)
        reconcile()
    }

    fun waitingFor(): String? {
        val caps = network.getNetworkCapabilities(network.activeNetwork)
        return when {
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true -> "Waiting for a connection"
            wifiOnly && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Waiting for Wi-Fi"
            else -> null
        }
    }

    // Gecko may buffer megabytes even if we haven't started reading the response.
    // close it as soon as the headers identify a download on a disallowed network
    private fun deferStream(item: Transfer) {
        val stream = item.incoming ?: return
        item.incoming = null
        runCatching { stream.close() }
        if (!item.canResume) {
            item.state = TransferState.RESTART
            item.reason = "This server can’t resume. Open the file again when you’re connected."
        }
    }

    fun offer(item: Transfer, saveAs: Boolean = false) {
        if (items.size + prompts.size >= 32) {
            item.incoming?.close()
            app.pushMessage("Finish or remove a download first")
            return
        }
        if (item.needsNetwork && waitingFor() != null) deferStream(item)
        scope.launch {
            val duplicate = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.existingDownload(item.folder, item.name) }.getOrNull()
            }
            if (item.private && app.store.tabs.none { it.private }) {
                item.incoming?.close()
                return@launch
            }
            val collision = (items + prompts.map { it.item }).any { it.name.equals(item.name, true) && it.folder == item.folder }
            if (item.private || needsFolder || ask || saveAs || duplicate != null || collision) {
                prompts.add(DownloadPrompt(item, duplicate, collision))
            } else enqueue(item)
        }
    }

    fun decline(prompt: DownloadPrompt) {
        if (prompts.remove(prompt)) prompt.item.incoming?.close()
    }

    fun accept(prompt: DownloadPrompt, name: String, destination: String, replace: Boolean) {
        if (!prompts.remove(prompt)) return
        val original = prompt.item
        val item = Transfer(fileName(name), original.mime, original.url, original.anonymous, original.private, destination)
        item.incoming = original.incoming
        item.total = original.total
        item.connections = original.connections
        item.validator = original.validator
        item.restarting = original.restarting
        item.state = original.state
        item.reason = original.reason
        if (replace && item.name == original.name && destination == original.folder) item.replacement = prompt.duplicate
        if (needsFolder) setDestination(destination)
        enqueue(item)
    }

    private fun enqueue(item: Transfer) {
        items.add(item)
        reconcile()
        app.pushMessage(when {
            item.state == TransferState.WAITING -> item.reason
            item.state == TransferState.RESTART -> "Open the file again when you’re connected"
            item.private -> "Saving private download"
            item.state == TransferState.QUEUED -> "Queued ${item.name}"
            else -> "Downloading ${item.name}"
        })
    }

    fun redownload(file: Download, private: Boolean) {
        val link = downloadLink(file.source)
        if (link.isEmpty()) return
        offer(Transfer(file.name, file.mime, link, file.anonymous, private, folder).apply { restarting = true })
    }

    fun prioritise(item: Transfer, first: Boolean) {
        if (!items.remove(item)) return
        items.add(if (first) 0 else items.size, item)
        if (first && running.size == MAX_RUNNING && item !in running && item.state == TransferState.QUEUED) {
            items.lastOrNull { it in running && it.state == TransferState.ACTIVE && it.canResume }?.let { pause(it, TransferState.QUEUED) }
        }
        reconcile()
    }

    fun pauseAll(visible: List<Transfer> = items, force: Boolean = false) {
        val candidates = visible.filter { it.state in UNFINISHED }
        val pausable = candidates.filter { force || it.state != TransferState.ACTIVE || it.canResume }
        pausable.forEach { pause(it) }
        if (pausable.size != candidates.size) app.pushMessage("One-time downloads need to finish without pausing")
    }

    fun resumeAll(visible: List<Transfer>) {
        visible.filter { it.state == TransferState.PAUSED }.forEach { resume(it) }
    }

    fun pause(item: Transfer, after: TransferState = TransferState.PAUSED) {
        if (item.state == TransferState.SAVING || item.state == TransferState.STOPPING) return
        retries.remove(item)?.cancel()
        val work = running[item]
        if (work == null) {
            item.state = after
            reconcile()
        } else {
            item.state = TransferState.STOPPING
            work.cancel()
            scope.launch {
                work.join()
                if (item in items) {
                    item.state = if (!item.canResume && !item.complete && item.incoming == null && !item.restarting)
                        TransferState.RESTART else after
                    reconcile()
                }
            }
        }
    }

    fun resume(item: Transfer, restart: Boolean = false, newLink: String = "") {
        if (item !in items || item in running || item.state == TransferState.STOPPING) return
        if (newLink.isNotBlank()) item.refresh = downloadLink(newLink)
        if (restart) {
            item.complete = false
            item.restarting = true
        }
        item.attempts = 0
        item.reason = ""
        item.state = TransferState.QUEUED
        reconcile()
    }

    fun cancel(item: Transfer) {
        if (item.state == TransferState.SAVING || !items.remove(item)) return
        retries.remove(item)?.cancel()
        val work = running[item]
        work?.cancel()
        scope.launch {
            work?.join()
            withContext(Dispatchers.IO) {
                runCatching { item.incoming?.close() }
                item.discardPartial(app)
            }
        }
        reconcile()
    }

    internal fun checkpoint() {
        val ordinary = items.filterNot { it.private }
        prefs.edit().apply {
            if (ordinary.isEmpty()) remove("queue")
            else putString("queue", JSONArray(ordinary.map { it.json() }).toString())
        }.apply()
    }

    private fun start(item: Transfer) {
        val client = executor
        item.state = TransferState.ACTIVE
        item.reason = ""
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val file = withContext(Dispatchers.IO) { item.runDownload(app, client, ::checkpoint) }
                finish(item, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) failure(item, e)
            } finally {
                running.remove(item)
                item.speed = 0
                reconcile()
            }
        }
        running[item] = work
        work.start()
    }

    private suspend fun finish(item: Transfer, output: Download) {
        var file = output
        val previous = item.replacement
        var keptBoth = false
        if (previous != null && previous.uri != output.uri) {
            val resolver = app.contentResolver
            // don't delete an unrelated file if the original has moved or changed in the meantime
            val removed = withContext(Dispatchers.IO) {
                runCatching {
                    val current = resolver.describe(previous.location)
                    current.name == previous.name && current.size == previous.size && resolver.removeFile(previous.location)
                }.getOrDefault(false)
            }
            if (removed) {
                app.store.downloads.removeAll { it.uri == previous.uri }
                file = withContext(Dispatchers.IO) { runCatching { resolver.renameFile(output, item.name) }.getOrDefault(output) }
            } else keptBoth = true
        }
        if (!item.private) {
            app.store.record(file.copy(source = item.url, anonymous = item.anonymous))
            app.downloadComplete(file)
        }
        items.remove(item)
        app.pushMessage(when {
            keptBoth -> "Original unchanged. Saved another copy"
            item.private -> "File saved outside private browsing"
            else -> "Saved ${file.name}"
        })
    }

    private fun failure(item: Transfer, error: Exception) {
        val outOfSpace = error is ErrnoException && error.errno == OsConstants.ENOSPC
        item.reason = when {
            error is TransferProblem -> error.message.orEmpty()
            outOfSpace -> "Free up some space, then try again"
            item.complete || error is SecurityException -> "Can’t save here. Check folder access"
            else -> "Download interrupted"
        }
        item.state = when {
            error is TransferProblem -> error.state
            item.complete || outOfSpace || error is SecurityException -> TransferState.FAILED
            !item.canResume && !item.restarting && item.incoming == null -> TransferState.RESTART
            error is IOException && item.attempts < 3 -> TransferState.RETRY
            else -> TransferState.FAILED
        }
        if (item.state == TransferState.RETRY) {
            retries[item] = scope.launch {
                delay(2000L shl item.attempts++)
                retries.remove(item)
                item.state = TransferState.QUEUED
                reconcile()
            }
        } else app.pushMessage(if (item.private) "Private download interrupted" else item.reason)
    }

    private fun progress() {
        if (ticking?.isActive == true) return
        ticking = scope.launch {
            var last = SystemClock.elapsedRealtime()
            while (running.isNotEmpty()) {
                delay(800)
                val now = SystemClock.elapsedRealtime()
                for (item in running.keys) {
                    val received = item.parts.sumOf { it.next - it.start }
                    val rate = (received - item.received).coerceAtLeast(0) * 1000 / (now - last).coerceAtLeast(1)
                    item.speed = if (item.speed == 0L) rate else (item.speed + rate) / 2
                    item.received = received
                }
                last = now
                checkpoint()
                service?.refresh()
                job?.refresh()
            }
        }
    }

    fun reconcile() {
        val wait = waitingFor()
        // a paused or failed one has nothing to wait for, unless the page's own connection is still open for it
        val needsObserver = items.any { it.needsNetwork && (it.state in UNFINISHED || it.incoming != null) }
        if (needsObserver != observing) {
            if (needsObserver) network.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
            else network.unregisterNetworkCallback(callback)
            observing = needsObserver
        }
        for (item in items.toList()) {
            if (item.needsNetwork && wait != null) {
                if (item.state == TransferState.ACTIVE) pause(item, TransferState.WAITING)
                if (item !in running) deferStream(item)
                if (item.state == TransferState.QUEUED) item.state = TransferState.WAITING
                if (item.state == TransferState.WAITING) item.reason = wait
            } else if (item.state == TransferState.WAITING) item.state = TransferState.QUEUED
            if (item.state == TransferState.QUEUED && running.size < MAX_RUNNING) start(item)
        }
        checkpoint()
        val durable = items.any {
            !it.private && (it.canResume || it.complete || it.restarting) &&
                (it.state in UNFINISHED || it.state == TransferState.SAVING)
        }
        if (!durable) {
            job?.finish()
            if (scheduler.getPendingJob(JOB_ID) != null) scheduler.cancel(JOB_ID)
        } else if (job == null && scheduler.getPendingJob(JOB_ID) == null) {
            val info = JobInfo.Builder(JOB_ID, ComponentName(app, DownloadJob::class.java))
                .setRequiredNetworkType(if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(30_000).setPersisted(true).build()
            scheduler.schedule(info)
        }
        if (running.isNotEmpty() || retries.isNotEmpty()) {
            if (!requestedService && job == null) {
                requestedService = runCatching { app.startForegroundService(Intent(app, DownloadService::class.java)) != null }.getOrDefault(false)
            }
            progress()
        } else {
            requestedService = false
            service?.finish()
        }
        if (running.isEmpty() && retries.isEmpty()) job?.finish(reschedule = durable)
        service?.refresh()
        if (running.isEmpty() && retries.isEmpty()) app.downloadNotice(items.firstOrNull())
    }
}
