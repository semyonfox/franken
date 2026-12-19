package ie.semyon.franken

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import org.mozilla.geckoview.MediaSession as GeckoMedia
import android.media.session.MediaSession as PlatformMedia

// what the notification's buttons drive: a page's media, or read aloud
interface MediaControls {
    fun play()
    fun pause()
    fun stop()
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
        } else if (!playing) {
            // paused: keep the notification so it can be resumed, but stop holding the process in the foreground
            stopForeground(STOP_FOREGROUND_DETACH)
        }
        return START_NOT_STICKY
    }

    private fun build(): Notification {
        val platform = publish(this)
        val title = shownTitle()
        val artist = if (private) null else artist
        val art = if (private) null else artwork

        val toggle = if (playing) {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Pause", intent(ACTION_PAUSE))
        } else {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_play), "Play", intent(ACTION_PLAY))
        }.build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(art)
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(if (private) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC)
            .addAction(toggle)
            .setStyle(Notification.MediaStyle().setMediaSession(platform.sessionToken).setShowActionsInCompactView(0))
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

        // owner is a tab id, or ReadAloud.OWNER. a title passed here replaces what the media reported
        fun play(ctx: Context, tab: Long, isPrivate: Boolean, media: MediaControls, isPlaying: Boolean, title: String? = null, artist: String? = null) {
            if (owner != tab) {
                this.title = null; this.artist = null; artwork = null
            }
            if (title != null) this.title = title
            if (artist != null) this.artist = artist
            owner = tab
            controls = media
            private = isPrivate
            playing = isPlaying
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

        fun stop(ctx: Context, tab: Long) {
            if (owner != tab) return
            owner = null
            controls = null
            artwork = null
            playing = false
            if (!live) return release()
            // not stopService: if the start is still queued that crashes the app. the service sees controls are gone
            // and takes itself down
            refresh(ctx)
        }

        private fun shownTitle() = if (private) "Private tab playing" else title ?: "Playing media"

        // the lock screen and the system's media player read the session, so it's kept current even when the
        // service can't be started to redraw the notification
        private fun publish(ctx: Context): PlatformMedia {
            val p = platform ?: PlatformMedia(ctx.applicationContext, "franken").apply {
                setCallback(object : PlatformMedia.Callback() {
                    override fun onPlay() { controls?.play() }
                    override fun onPause() { controls?.pause() }
                    override fun onStop() { controls?.stop() }
                })
                isActive = true
            }.also { platform = it }
            val art = if (private) null else artwork
            p.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, shownTitle())
                .apply { if (!private) artist?.let { putString(MediaMetadata.METADATA_KEY_ARTIST, it) } }
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                .build())
            p.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build())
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
