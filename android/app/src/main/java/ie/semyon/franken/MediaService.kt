package ie.semyon.franken

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession as PlatformMedia
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import org.mozilla.geckoview.MediaSession as GeckoMedia

// what the notification's buttons drive: a page's media, or read aloud
interface MediaControls {
    fun play()
    fun pause()
    fun stop()
    // only called once a position has been reported, which read aloud never does
    fun seekTo(seconds: Double) {}
}

// keeps the process alive while a page plays media and mirrors it into a notification and the lock screen.
// state lives in the companion because there is only ever one notification, owned by the last tab that played.
// so does the media session: android stops this service a minute after it leaves the foreground on a pause, and
// the system drops the notification along with a released session, which would leave nothing to resume from
class MediaService : Service() {
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Media playback", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != null && controls == null) {
            // a button on a notification left over from a process that has since died: nothing to control
            getSystemService(NotificationManager::class.java).cancel(ID)
            release()
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            // set playing here as well as from gecko's callback: the tap is what lets a background app go foreground
            ACTION_PLAY -> { playing = true; controls?.play() }
            ACTION_PAUSE -> { playing = false; controls?.pause() }
            ACTION_BACK -> skip(-SKIP)
            ACTION_FORWARD -> skip(SKIP)
        }
        // every startForegroundService has to be answered with startForeground, even when the media stopped
        // before this ran (a short sound effect does that), or android kills the app
        val n = build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, n)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
        }
        if (controls == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            release()
            stopSelf()
        } else if (playing) {
            takeFocus(applicationContext)
        } else if (!interrupted) {
            // paused: keep the notification so it can be resumed, but stop holding the process in the foreground
            stopForeground(STOP_FOREGROUND_DETACH)
        }
        return START_NOT_STICKY
    }

    private fun build(): Notification {
        val platform = publish(this)
        val title = shownTitle()
        val artist = if (private) null else artist ?: site
        val art = if (private) null else artwork

        val toggle = if (playing) {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Pause", intent(ACTION_PAUSE))
        } else {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_play), "Play", intent(ACTION_PLAY))
        }.build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

        // android 13 and later draw the buttons from the session instead, these are for older phones
        val actions = if (seekable()) listOf(
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_rew), "Back 10 seconds", intent(ACTION_BACK)).build(),
            toggle,
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_ff), "Forward 10 seconds", intent(ACTION_FORWARD)).build(),
        ) else listOf(toggle)

        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(art)
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(if (private) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC)
            .setActions(*actions.toTypedArray())
            .setStyle(Notification.MediaStyle().setMediaSession(platform.sessionToken)
                .setShowActionsInCompactView(*IntArray(actions.size) { it }))
            .build()
    }

    // the action title doubles as the accessibility label for the button
    private fun intent(action: String) = PendingIntent.getService(this, action.hashCode(),
        Intent(this, MediaService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        live = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "media"
        private const val ID = 7
        private const val ACTION_PLAY = "ie.semyon.franken.PLAY"
        private const val ACTION_PAUSE = "ie.semyon.franken.PAUSE"
        private const val ACTION_BACK = "ie.semyon.franken.BACK"
        private const val ACTION_FORWARD = "ie.semyon.franken.FORWARD"
        private const val SKIP = 10.0

        var owner: Long? = null
            private set
        private var controls: MediaControls? = null
        private var platform: PlatformMedia? = null
        // a start has been asked for and the service hasn't been destroyed since
        private var live = false
        private var private = false
        private var playing = false
        private var title: String? = null
        private var artist: String? = null
        private var artwork: Bitmap? = null
        // shown when the page sets no metadata, which most plain audio and video elements don't
        private var page: String? = null
        private var site: String? = null
        // seconds, as gecko reports them. duration stays 0 until a position arrives and is infinite for live streams
        private var duration = 0.0
        private var position = 0.0
        private var rate = 1.0
        private var positionAt = 0L

        // android's say over who is heard. gecko leaves it to the app, and without it a video plays over spotify
        private var focus: AudioFocusRequest? = null
        private var focused = false
        // paused by a call or a navigation prompt rather than the user, so it starts again when that ends
        private var interrupted = false

        private val noisy = object : BroadcastReceiver() {
            // headphones came out, don't carry on through the loudspeaker
            override fun onReceive(context: Context, intent: Intent) { interrupted = false; controls?.pause() }
        }

        private fun takeFocus(ctx: Context) {
            if (focused) return
            val first = focus == null
            val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener { change ->
                    when (change) {
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            focused = true
                            if (interrupted) { interrupted = false; controls?.play() }
                        }
                        AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                            focused = false
                            interrupted = playing && change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            // before the page answers, or its next position update would ask for focus straight back
                            playing = false
                            controls?.pause()
                        }
                        // android turns the volume down by itself for a short prompt
                    }
                }.build().also { focus = it }
            focused = ctx.getSystemService(AudioManager::class.java).requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (first) ctx.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            // refused during a call
            if (!focused) controls?.pause()
        }

        private fun dropFocus(ctx: Context) {
            val request = focus ?: return
            focus = null
            focused = false
            interrupted = false
            ctx.applicationContext.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(request)
            ctx.applicationContext.unregisterReceiver(noisy)
        }

        // owner is a tab id, or ReadAloud.OWNER. a title passed here replaces what the media reported
        fun play(
            ctx: Context, tab: Long, isPrivate: Boolean, media: MediaControls, isPlaying: Boolean,
            title: String? = null, artist: String? = null, page: String? = null, site: String? = null,
        ) {
            if (owner != tab) {
                this.title = null; this.artist = null; artwork = null
                duration = 0.0
            }
            if (title != null) this.title = title
            if (artist != null) this.artist = artist
            this.page = page?.takeIf { it.isNotBlank() }
            this.site = site?.takeIf { it.isNotBlank() }
            // pin the position where it stopped, so a paused seek bar doesn't keep running
            position = now()
            positionAt = SystemClock.elapsedRealtime()
            owner = tab
            controls = media
            private = isPrivate
            playing = isPlaying
            if (isPlaying) interrupted = false else if (!interrupted) dropFocus(ctx)
            refresh(ctx)
        }

        fun metadata(ctx: Context, tab: Long, meta: GeckoMedia.Metadata) {
            if (owner != tab) return
            title = meta.title
            artist = meta.artist
            artwork = null
            refresh(ctx)
            if (private) return
            meta.artwork?.getBitmap(256)?.accept { bmp ->
                if (owner == tab && bmp != null) {
                    artwork = bmp
                    refresh(ctx)
                }
            }
        }

        fun position(ctx: Context, tab: Long, duration: Double, position: Double, rate: Double) {
            if (owner != tab) return
            this.duration = duration
            this.position = position
            this.rate = rate
            positionAt = SystemClock.elapsedRealtime()
            refresh(ctx)
        }

        // the picture in picture window was closed. main thread only
        fun pause(ctx: Context, tab: Long) {
            if (owner != tab) return
            controls?.pause()
            // a call had already paused it, so gecko won't report another pause to clear this and it would start again
            // when the call ends
            if (interrupted) {
                dropFocus(ctx)
                refresh(ctx)
            }
        }

        fun stop(ctx: Context, tab: Long) {
            if (owner != tab) return
            owner = null
            controls = null
            artwork = null
            playing = false
            dropFocus(ctx)
            if (!live) return release()
            // not stopService: if the start is still queued that crashes the app. the service sees controls are gone
            // and takes itself down
            refresh(ctx)
        }

        private fun shownTitle() = if (private) "Private tab playing" else title?.takeIf { it.isNotBlank() } ?: page ?: "Playing media"

        private fun seekable() = duration > 0 && duration.isFinite()

        // where playback is by now, gecko only reports a position when something changes
        private fun now(): Double {
            val ran = if (playing) (SystemClock.elapsedRealtime() - positionAt) / 1000.0 * rate else 0.0
            return (position + ran).coerceIn(0.0, if (seekable()) duration else Double.MAX_VALUE)
        }

        private fun skip(by: Double) {
            if (!seekable()) return
            controls?.seekTo((now() + by).coerceIn(0.0, duration))
        }

        // the lock screen and the system's media player read the session, so it's kept current even when the
        // service can't be started to redraw the notification
        private fun publish(ctx: Context): PlatformMedia {
            val p = platform ?: PlatformMedia(ctx.applicationContext, "franken").apply {
                setCallback(object : PlatformMedia.Callback() {
                    override fun onPlay() { controls?.play() }
                    override fun onPause() { controls?.pause() }
                    override fun onStop() { controls?.stop() }
                    override fun onSeekTo(pos: Long) { if (seekable()) controls?.seekTo(pos / 1000.0) }
                    override fun onRewind() = skip(-SKIP)
                    override fun onFastForward() = skip(SKIP)
                    override fun onCustomAction(action: String, extras: Bundle?) {
                        when (action) { ACTION_BACK -> skip(-SKIP); ACTION_FORWARD -> skip(SKIP) }
                    }
                })
                isActive = true
            }.also { platform = it }
            val art = if (private) null else artwork
            p.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, shownTitle())
                .apply { if (!private) (artist ?: site)?.let { putString(MediaMetadata.METADATA_KEY_ARTIST, it) } }
                .apply { if (seekable()) putLong(MediaMetadata.METADATA_KEY_DURATION, (duration * 1000).toLong()) }
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                .build())
            val basic = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
            val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
            p.setPlaybackState(PlaybackState.Builder().apply {
                if (seekable()) {
                    // the system runs the seek bar on from this position at this rate. with no previous or next track,
                    // android 13+ puts the first two custom actions either side of play
                    setActions(basic or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD)
                    setState(state, (position * 1000).toLong(), if (playing) rate.toFloat() else 0f, positionAt)
                    addCustomAction(PlaybackState.CustomAction.Builder(ACTION_BACK, "Back 10 seconds", android.R.drawable.ic_media_rew).build())
                    addCustomAction(PlaybackState.CustomAction.Builder(ACTION_FORWARD, "Forward 10 seconds", android.R.drawable.ic_media_ff).build())
                } else {
                    setActions(basic)
                    setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                }
            }.build())
            return p
        }

        private fun release() {
            platform?.release()
            platform = null
        }

        private fun refresh(ctx: Context) {
            if (controls != null) publish(ctx)
            try {
                ctx.startForegroundService(Intent(ctx, MediaService::class.java))
                live = true
            } catch (e: Exception) {
                // android 12+ refuses to start a foreground service from the background, e.g. autoplay after the screen
                // went off with no service running yet. nothing useful to do but skip the notification
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
    }
}
