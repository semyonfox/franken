package ie.semyon.franken

import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.Log as MediaLog
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToLong

private const val MIN_CLIP_MS = 300L
private const val NUDGE_MS = 100L
private const val SMALL_SHORT_SIDE = 720

private enum class ClipMode { TRIM, SMALLER, AUDIO }

// width and height are as displayed, after the rotation flag
private data class ClipInfo(
    val duration: Long, val video: Boolean, val audio: Boolean,
    val width: Int, val height: Int, val bitrate: Int, val fps: Float,
)

private fun FileWork.clipInfo(): ClipInfo {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(context, source.location)
        fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()
        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: 0L
        if (duration <= 0L) throw ToolError("This file has no playable duration.")
        val rotate = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
        val video = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        val audio = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        val bitrate = number(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toInt() ?: 0
        val frames = if (Build.VERSION.SDK_INT >= 28) number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) else null
        val fps = frames?.let { it * 1000f / duration }?.takeIf { it in 1f..240f } ?: 30f
        val turned = rotate % 180 != 0
        return ClipInfo(duration, video, audio, if (turned) h else w, if (turned) w else h, bitrate, fps)
    } finally {
        reader.release()
    }
}

private fun ClipInfo.smallerVideoBitrate(): Int {
    val short = min(width, height).coerceAtLeast(1)
    val area = if (short >= SMALL_SHORT_SIDE) 1.0 else (short.toDouble() / SMALL_SHORT_SIDE).let { it * it }
    val target = ((if (fps >= 45f) 3_500_000 else 2_500_000) * area).toInt()
    val sourceVideo = bitrate - if (audio) 128_000 else 0
    return (if (sourceVideo > 0) min(target, (sourceVideo * .6).toInt()) else target).coerceAtLeast(300_000)
}

private fun ClipInfo.smallerAudioBitrate(): Int =
    if (video || bitrate <= 0) 64_000 else (bitrate * .65f).toInt().coerceIn(32_000, 96_000)

// a rough size before exporting, 0 when there is nothing to go on
private fun ClipInfo.estimate(mode: ClipMode, sourceBytes: Long, ms: Long): Long = when {
    mode == ClipMode.SMALLER && video -> (smallerVideoBitrate() + if (audio) 128_000 else 0).toLong() * ms / 8000
    mode == ClipMode.SMALLER -> smallerAudioBitrate().toLong() * ms / 8000
    mode == ClipMode.AUDIO -> 0
    sourceBytes > 0 -> (sourceBytes.toDouble() * ms / duration).roundToLong()
    else -> bitrate.toLong().coerceAtLeast(0) * ms / 8000
}

@OptIn(UnstableApi::class, ExperimentalApi::class)
private suspend fun FileWork.exportMedia(
    file: File,
    info: ClipInfo,
    start: Long,
    end: Long,
    mode: ClipMode,
) = withContext(Dispatchers.Main.immediate) {
    val audioOnly = mode == ClipMode.AUDIO || !info.video
    val clipping = MediaItem.ClippingConfiguration.Builder()
    if (start > 0) clipping.setStartPositionMs(start)
    if (end < info.duration) clipping.setEndPositionMs(end)
    val input = MediaItem.Builder().setUri(source.location).setClippingConfiguration(clipping.build()).build()
    val edit = EditedMediaItem.Builder(input).setRemoveVideo(audioOnly)
    val encoder = DefaultEncoderFactory.Builder(context)
    val builder = Transformer.Builder(context)
    when {
        audioOnly -> {
            // m4a players expect AAC. AAC input is copied as it is, anything else is converted
            builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
            if (mode == ClipMode.SMALLER) {
                encoder.setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(info.smallerAudioBitrate()).build())
            }
        }
        mode == ClipMode.SMALLER -> {
            builder.setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
            encoder.setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(info.smallerVideoBitrate()).build())
            if (min(info.width, info.height) > SMALL_SHORT_SIDE) {
                edit.setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(SMALL_SHORT_SIDE))))
            }
        }
        // no codec, bitrate or effect requests here: any of them forces a full re-encode. trim
        // optimisation re-encodes only up to the first keyframe after the start and copies the rest
        // in the original codec, so HEVC, HDR, rotation and sound come through untouched
        else -> builder.experimentalSetTrimOptimizationEnabled(true)
    }
    val complete = CompletableDeferred<Unit>()
    val transformer = builder
        .setEncoderFactory(encoder.build())
        // the streamable layout reserves 400 KB up front, which matters for a few seconds of sound
        .setMuxerFactory(InAppMp4Muxer.Factory().setAttemptStreamableOutputEnabled(!audioOnly))
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                // debug builds only, and only numbers: no names, paths or exception text
                if (BuildConfig.DEBUG) Log.d("Franken", "media export $mode done: ${exportResult.fileSizeBytes} bytes, " +
                    "optimisation ${exportResult.optimizationResult}, ${exportResult.width}x${exportResult.height}")
                complete.complete(Unit)
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (BuildConfig.DEBUG) Log.d("Franken", "media export $mode failed: ${exportException.errorCodeName}")
                complete.completeExceptionally(ToolError(exportMessage(exportException.errorCode, mode)))
            }
        }).build()
    val tracker = launch {
        val holder = ProgressHolder()
        while (!complete.isCompleted) {
            delay(300)
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress = holder.progress / 100f
        }
    }
    try {
        transformer.start(edit.build(), file.absolutePath)
        complete.await()
    } finally {
        tracker.cancel()
        if (!complete.isCompleted) transformer.cancel()
    }
}

@OptIn(UnstableApi::class)
private fun exportMessage(code: Int, mode: ClipMode): String = when (code) {
    ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION ->
        "File unavailable. Open it again from Files."
    ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
        "This phone can’t decode this file’s format."
    else -> if (mode == ClipMode.TRIM) "This phone couldn’t cut that clip. Try Smaller, which re-encodes it."
        else "This phone couldn’t convert that clip. Try a shorter section."
}

private fun clipTime(ms: Long): String = "%d:%02d.%d".format(ms / 60_000, ms / 1000 % 60, ms / 100 % 10)

@OptIn(UnstableApi::class)
@Composable
internal fun ColumnScope.MediaTools(work: FileWork) {
    // media3 logs data source uris, formats and full codec errors. keep that out of release logcat
    LaunchedEffect(Unit) { if (!BuildConfig.DEBUG) MediaLog.setLogLevel(MediaLog.LOG_LEVEL_OFF) }
    var metadata by remember { mutableStateOf<ClipInfo?>(null) }
    LaunchedEffect(work) { work.run("Reading media", opening = true, operation = { work.clipInfo() }) { metadata = it } }
    val info = metadata ?: return
    var mode by remember { mutableStateOf(ClipMode.TRIM) }
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(info.duration) }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }
    var movingEnd by remember { mutableStateOf(false) }
    val minimum = min(MIN_CLIP_MS, info.duration)
    val player = remember {
        ExoPlayer.Builder(work.context).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(if (info.video) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setMediaItem(MediaItem.fromUri(work.source.location))
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) player.pause() }
            override fun onPlayerError(error: PlaybackException) {
                if (BuildConfig.DEBUG) Log.d("Franken", "media preview failed: ${error.errorCodeName}")
                previewFailed = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    // the system can reclaim decoders while the app is in the background, so give them up
    // and reload on return. a failed preview gets another try then too
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.stop() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (work.busy.isEmpty() && player.playbackState == Player.STATE_IDLE) {
            previewFailed = false
            player.prepare()
            player.seekTo(position)
        }
    }
    // the end point is checked often enough that playback stops within a frame or two of it
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            if (position >= end) {
                player.pause()
                position = end
            }
            delay(30)
        }
        if (position < end) position = player.currentPosition
    }
    // exporting needs the hardware decoders, so the preview lets go of them and picks up afterwards
    LaunchedEffect(work.busy) {
        if (work.busy.isEmpty() && player.playbackState == Player.STATE_IDLE && !previewFailed) {
            player.prepare()
            player.seekTo(position)
        }
    }
    fun show(ms: Long, exact: Boolean = true) {
        player.pause()
        player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        player.seekTo(ms)
        position = ms
    }
    fun nudge(atEnd: Boolean, by: Long) {
        if (atEnd) end = (end + by).coerceIn(start + minimum, info.duration)
        else start = (start + by).coerceIn(0L, end - minimum)
        work.changed = true
        show(if (atEnd) end else start)
    }
    val length = end - start
    val trimmed = start > 0 || end < info.duration
    val modes = buildList {
        add(ClipMode.TRIM)
        add(ClipMode.SMALLER)
        if (info.video && info.audio) add(ClipMode.AUDIO)
    }
    val estimate = info.estimate(mode, work.source.size, length)
    val ready = length >= minimum && (mode != ClipMode.TRIM || trimmed)
    // a portrait clip at full width would push everything else off screen
    val previewHeight = (LocalConfiguration.current.screenHeightDp * .3f).dp.coerceIn(150.dp, 320.dp)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (info.video) {
            val ratio = if (info.width > 0 && info.height > 0) info.width.toFloat() / info.height else 16f / 9
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.heightIn(max = previewHeight).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f)
                    .clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                    AndroidView(factory = { context -> TextureView(context).also(player::setVideoTextureView) }, Modifier.fillMaxSize())
                    if (previewFailed) Text("Preview unavailable", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.MusicNote, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
            }
            if (previewFailed) FileHint("Preview unavailable on this phone.", Modifier.align(Alignment.CenterHorizontally))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ToolButton(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pause" else "Play selection",
                enabled = !previewFailed) {
                if (playing) player.pause() else {
                    if (position < start || position >= end - 50) show(start)
                    player.play()
                }
            }
            Spacer(Modifier.weight(1f))
            Text(clipTime(position), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RangeSlider(
            value = start.toFloat()..end.toFloat(),
            valueRange = 0f..info.duration.toFloat(),
            onValueChange = { range ->
                val newStart = range.start.roundToLong().coerceIn(0L, info.duration)
                val newEnd = range.endInclusive.roundToLong().coerceIn(0L, info.duration)
                if (newEnd - newStart < minimum) return@RangeSlider
                movingEnd = newStart == start && newEnd != end
                start = newStart
                end = newEnd
                work.changed = true
                // keyframes keep dragging smooth, the exact frame follows on release
                show(if (movingEnd) end else start, exact = false)
            },
            onValueChangeFinished = { show(if (movingEnd) end else start) },
            // the extra inset keeps both handles about 40dp from the screen edges, clear of the
            // back gesture, and the exclusion covers phones with a wider gesture zone
            modifier = Modifier.padding(horizontal = 18.dp).systemGestureExclusion()
                .semantics { contentDescription = "Trim start and end" },
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val needed = 96.dp + with(LocalDensity.current) { 72.sp.toDp() }
            if (maxWidth >= needed * 2 + 16.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ClipPoint("Start", start, { nudge(false, -NUDGE_MS) }, { nudge(false, NUDGE_MS) }, Modifier.weight(1f), side = true)
                    ClipPoint("End", end, { nudge(true, -NUDGE_MS) }, { nudge(true, NUDGE_MS) }, Modifier.weight(1f), side = true)
                }
            } else {
                Column {
                    ClipPoint("Start", start, { nudge(false, -NUDGE_MS) }, { nudge(false, NUDGE_MS) })
                    ClipPoint("End", end, { nudge(true, -NUDGE_MS) }, { nudge(true, NUDGE_MS) })
                }
            }
        }
        FileHint(if (trimmed) "The preview shows the exact frame at each end."
            else "Drag either end or use − and + to pick the part to keep.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modes.forEach { m ->
                FilterChip(mode == m, { mode = m }, {
                    Text(when (m) {
                        ClipMode.TRIM -> "Trim"
                        ClipMode.SMALLER -> "Smaller"
                        ClipMode.AUDIO -> "Audio only"
                    })
                })
            }
        }
        val trimSize = info.estimate(ClipMode.TRIM, work.source.size, length)
        FileHint(when (mode) {
            // trim optimisation can fall back to a full re-encode, so promise neither speed nor quality
            ClipMode.TRIM -> if (info.video) "Copies the original video and sound where it can, so the quality stays the same. " +
                "Some clips have to be re-encoded, which takes longer."
                else "Cuts the selection and saves it as M4A."
            ClipMode.SMALLER -> (if (info.video) "Re-encodes the selection at up to ${SMALL_SHORT_SIDE}p for sharing. Takes longer."
                else "Re-encodes the selection at a lower bitrate as M4A.") +
                if (estimate > 0 && trimSize > 0 && estimate > trimSize * .8) " This clip is already compact, so it won’t get much smaller." else ""
            ClipMode.AUDIO -> "Saves just the sound of the selection as M4A."
        })
    }
    // pinned so the action stays on screen however long the controls get
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FileHint(when {
                mode == ClipMode.TRIM && !trimmed -> "Pick the part to keep"
                estimate > 0 -> "${clipTime(length)} · about ${size(estimate)}"
                else -> clipTime(length)
            }, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Button(onClick = {
                player.pause()
                player.stop()
                val audioOut = mode == ClipMode.AUDIO || !info.video
                val name = when (mode) {
                    ClipMode.SMALLER -> work.source.copyName("smaller", if (audioOut) "m4a" else "mp4")
                    ClipMode.AUDIO -> work.source.copyName("audio", "m4a")
                    ClipMode.TRIM -> work.source.copyName("clip", if (audioOut) "m4a" else "mp4")
                }
                val clipStart = start
                val clipEnd = end
                val clipMode = mode
                work.create(name, if (audioOut) "audio/mp4" else "video/mp4") { output ->
                    // the copy sits in the cache until it is saved, so both have to fit
                    val need = info.estimate(clipMode, work.source.size, clipEnd - clipStart) * 2
                    if (need > 0 && work.dir.usableSpace < need + 50L * 1024 * 1024) {
                        throw ToolError("Not enough free space. This needs about ${size(need)}.")
                    }
                    work.exportMedia(output, info, clipStart, clipEnd, clipMode)
                }
            }, enabled = ready) {
                Text(when (mode) {
                    ClipMode.TRIM -> "Cut clip"
                    ClipMode.SMALLER -> "Make smaller copy"
                    ClipMode.AUDIO -> "Extract audio"
                }, maxLines = 1)
            }
        }
    }
}

// side by side puts the label above, stacked rows keep it inline so narrow phones and large
// font sizes still get full 48dp buttons
@Composable
private fun ClipPoint(label: String, ms: Long, earlier: () -> Unit, later: () -> Unit, modifier: Modifier = Modifier, side: Boolean = false) {
    val controls: @Composable RowScope.() -> Unit = {
        IconButton(onClick = earlier) { Icon(Icons.Outlined.Remove, "$label 0.1 seconds earlier") }
        Text(clipTime(ms), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        IconButton(onClick = later) { Icon(Icons.Outlined.Add, "$label 0.1 seconds later") }
    }
    if (side) Column(modifier) {
        FileHint(label)
        Row(verticalAlignment = Alignment.CenterVertically, content = controls)
    } else Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        controls()
    }
}
