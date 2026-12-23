package ie.semyon.franken

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_INCOMING = 200

// files other apps hand over with "open with" or share land straight in the file tools. only content uris the
// sender granted are read, and never one of franken's own providers: the system doesn't check that the sender
// could read a uri when the receiver already can, so an app could otherwise get franken to show or re-share
// its private downloads and tool inputs
class IncomingFiles(private val activity: MainActivity) {
    private val b get() = activity.browser

    // a hand-off waiting for the user to say it may replace the file that's already open
    var waiting by mutableStateOf<FileSession?>(null)
        private set
    private var reading: Job? = null

    // true when the intent carried files, opened or refused, so the caller doesn't go on to treat it as text.
    // MainActivity already skips the intent a recreated or recents-relaunched activity gets again
    fun handle(intent: Intent): Boolean {
        val uris = streams(intent) ?: return false
        val files = uris.distinct()
        val granted = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        when {
            files.isEmpty() -> b.message = "Couldn’t read what was shared"
            !granted || !files.all(::isForeign) -> b.message = "Franken can only open files another app shares with it"
            files.size > MAX_INCOMING -> b.message = "Share up to $MAX_INCOMING files at a time"
            else -> read(files, intent.type)
        }
        return true
    }

    private fun read(uris: List<Uri>, hint: String?) {
        // a newer hand-off wins over one still being read
        reading?.cancel()
        reading = activity.lifecycleScope.launch {
            val files = try {
                withContext(Dispatchers.IO) { uris.map { describeIncoming(it, hint) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                b.message = when (e) {
                    is SecurityException -> "Franken wasn’t given access to that file. Share it again."
                    else -> e.toolMessage()
                }
                return@launch
            }
            open(files)
        }
    }

    private fun open(files: List<Download>) {
        val current = b.fileSession
        // follows the active tab like Open files in Downloads, so a file handed over during private browsing
        // isn't recorded and its editor stays out of screenshots
        val session = FileSession(files, private = b.active?.private == true)
        when {
            // nothing can be unsaved before onboarding, the editor only shows after it
            current == null || b.store.settings.engine == null -> show(session)
            // a private file is out of composition while a normal tab is showing, so it has no unsaved edits and
            // asking about it would show that it exists
            current.private && b.active?.private != true -> show(session)
            current.files.map { it.uri } == files.map { it.uri } -> b.message = "That file is already open"
            // the editor's unsaved state lives inside it, so any open file is asked about rather than guessed at
            else -> waiting = session
        }
    }

    private fun show(session: FileSession) {
        val previous = b.fileSession
        b.ui.editing = false
        b.fileSession = session
        // a hidden editor already disposed without releasing its copied input, since it was still the open session
        val input = previous?.temporary
        if (input != null && previous?.private == true && b.active?.private != true) {
            activity.lifecycleScope.launch(Dispatchers.IO) { input.deleteRecursively() }
        }
    }

    fun replace() {
        val next = waiting ?: return
        waiting = null
        show(next.copy(private = b.active?.private == true))
    }

    fun keep() {
        waiting = null
    }

    @Composable
    fun Prompt() {
        val next = waiting ?: return
        val current = b.fileSession
        // the open file went away on its own, for example when private tabs were closed
        if (current == null) {
            LaunchedEffect(next) { replace() }
            return
        }
        val title = if (next.files.size == 1) next.files.first().name else "${next.files.size} files"
        FrankenTheme(b.store.settings.theme) {
            AlertDialog(
                onDismissRequest = ::keep,
                title = { Text("Replace the open file?") },
                text = { Text("$title will open instead. Changes you haven’t saved will be lost.") },
                confirmButton = { TextButton(onClick = ::replace) { Text("Replace", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = ::keep) { Text("Keep editing") } },
                properties = DialogProperties(
                    securePolicy = if (current.private || next.private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
                ),
            )
        }
    }

    // null when the intent isn't a file hand-off. a share with text in it stays a text share, as it always was
    private fun streams(intent: Intent): List<Uri>? = runCatching {
        when (intent.action) {
            // claimed whatever the case of the scheme, so "CONTENT://" can't fall through to a tab, which gecko may
            // load with franken's own access. isForeign then accepts only the exact lowercase form
            Intent.ACTION_VIEW -> intent.data?.takeIf {
                it.scheme?.lowercase() == ContentResolver.SCHEME_CONTENT || it.scheme?.lowercase() == ContentResolver.SCHEME_FILE
            }?.let { listOf(it) }
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") == true && !intent.getCharSequenceExtra(Intent.EXTRA_TEXT).isNullOrBlank()) null
                else (IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { listOf(it) } ?: clip(intent))
                    .ifEmpty { null }
            }
            Intent.ACTION_SEND_MULTIPLE ->
                (IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.filterNotNull() ?: clip(intent))
                    .ifEmpty { null }
            else -> null
        }
    }.getOrElse {
        // only the share actions read extras, and ones that don't unparcel are refused as unreadable
        emptyList()
    }

    private fun clip(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }

    private fun isForeign(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        // "10@media" is a provider in another user profile
        val authority = uri.authority?.substringAfterLast('@')?.takeIf { it.isNotEmpty() } ?: return false
        val own = activity.packageName
        if (authority == own || authority.startsWith("$own.")) return false
        return activity.packageManager.resolveContentProvider(authority, 0)?.packageName != own
    }

    private fun describeIncoming(uri: Uri, hint: String?): Download {
        val resolver = activity.contentResolver
        val type = resolver.getType(uri) ?: hint
        if (type == DocumentsContract.Document.MIME_TYPE_DIR) throw ToolError("Franken can’t open folders. Share the files inside.")
        // some providers have no display name, so the type gives the fallback its extension for the right tool
        val known = type?.substringBefore(';')?.trim()?.lowercase()?.takeIf { '/' in it && '*' !in it }
        val extension = known?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val file = resolver.describe(uri, if (extension == null) "file" else "file.$extension")
        val mime = when (file.mime) {
            "application/octet-stream" -> mimeOf(file.name, hint)
            "application/x-zip-compressed" -> "application/zip"
            else -> file.mime
        }
        return file.copy(mime = mime)
    }
}
