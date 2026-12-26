package com.ktlandrop.companion.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

data class Episode(val url: String, val title: String, val identity: String)

class VideoPlayerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "视频播放" }
        if (url.isBlank()) {
            finish()
            return
        }

        val fallback = Episode(url, title, intent.getStringExtra("identity") ?: url)
        val playlist = lastPlaylist.takeIf { it.contains(fallback) } ?: listOf(fallback)
        setContent {
            VideoPlayerScreen(
                playlist = playlist,
                startIndex = playlist.indexOf(fallback),
                onBack = { finish() },
                onToggleOrientation = {
                    requestedOrientation = if (
                        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    ) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                }
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"

        // Keep large directory listings out of the activity Intent.
        private var lastPlaylist = emptyList<Episode>()

        fun launch(context: Context, selected: Episode, episodes: List<Episode>) {
            val sorter = android.icu.text.Collator.getInstance() as android.icu.text.RuleBasedCollator
            sorter.setNumericCollation(true)
            lastPlaylist = episodes.sortedWith { a, b -> sorter.compare(a.title, b.title) }
            context.startActivity(
                Intent(context, VideoPlayerActivity::class.java).apply {
                    putExtra(EXTRA_URL, selected.url)
                    putExtra(EXTRA_TITLE, selected.title)
                    putExtra("identity", selected.identity)
                }
            )
        }
    }
}

private enum class DragMode { NONE, SEEK, BRIGHTNESS, VOLUME }

@Composable
private fun VideoPlayerScreen(
    playlist: List<Episode>,
    startIndex: Int,
    onBack: () -> Unit,
    onToggleOrientation: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }

    val history = remember { context.getSharedPreferences("playback", Context.MODE_PRIVATE) }
    var index by remember { mutableStateOf(startIndex) }
    fun storePosition(item: Int, position: Long, duration: Long) {
        val key = playlist.getOrNull(item)?.identity ?: return
        if (duration <= 0) return
        val editor = history.edit()
        if (position < 1000 || duration - position <= minOf(3000, duration / 20)) editor.remove(key)
        else editor.putLong(key, position)
        editor.apply()
    }
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            val resume = history.getLong(playlist[startIndex].identity, 0)
            setMediaItems(playlist.map { MediaItem.fromUri(it.url) }, startIndex, resume)
            if (resume > 0) android.widget.Toast.makeText(context, "从 ${formatMs(resume)} 继续播放", android.widget.Toast.LENGTH_SHORT).show()
            prepare()
            playWhenReady = true
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showControls by remember { mutableStateOf(true) }
    var baseSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLongPressBoosting by remember { mutableStateOf(false) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var containerSize by remember { mutableStateOf(IntSize(1, 1)) }
    var isUserScrubbing by remember { mutableStateOf(false) }

    fun saveCurrent() = storePosition(exoPlayer.currentMediaItemIndex, exoPlayer.currentPosition, exoPlayer.duration)
    fun goTo(next: Int) {
        saveCurrent()
        exoPlayer.seekTo(next, history.getLong(playlist[next].identity, 0))
        exoPlayer.play()
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) saveCurrent()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    history.edit().remove(playlist[index].identity).apply()
                }
                index = exoPlayer.currentMediaItemIndex
                currentPosMs = exoPlayer.currentPosition
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) history.edit().remove(playlist[index].identity).apply()
                isBuffering = state == Player.STATE_BUFFERING
                if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            saveCurrent()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            if (!isUserScrubbing) {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration
            }
            delay(300L)
        }
    }

    LaunchedEffect(exoPlayer, isPlaying) {
        while (isPlaying) {
            delay(5000)
            saveCurrent()
        }
    }

    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4000L)
            showControls = false
        }
    }

    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Gesture overlay: tap, double-tap, long-press 2x speed, horizontal seek, vertical brightness/volume
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            showControls = true
                        },
                        onLongPress = {
                            isLongPressBoosting = true
                            exoPlayer.playbackParameters = PlaybackParameters(2.0f)
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (isLongPressBoosting) {
                                isLongPressBoosting = false
                                exoPlayer.playbackParameters = PlaybackParameters(baseSpeed)
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    var dragMode = DragMode.NONE
                    var dragStartPosMs = 0L
                    var pendingSeekMs = 0L
                    var startBrightness = 0.5f
                    var startVolume = 0
                    var maxVolume = 15
                    var totalDx = 0f
                    var totalDy = 0f

                    detectDragGestures(
                        onDragStart = { offset ->
                            dragMode = DragMode.NONE
                            totalDx = 0f
                            totalDy = 0f
                            dragStartPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                            pendingSeekMs = dragStartPosMs
                            startBrightness = activity?.window?.attributes?.screenBrightness
                                ?.takeIf { it >= 0f } ?: 0.5f
                            maxVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                            startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7
                        },
                        onDragEnd = {
                            if (dragMode == DragMode.SEEK) {
                                exoPlayer.seekTo(pendingSeekMs)
                                isUserScrubbing = false
                            }
                            dragMode = DragMode.NONE
                            gestureHudText = null
                        },
                        onDragCancel = {
                            isUserScrubbing = false
                            dragMode = DragMode.NONE
                            gestureHudText = null
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            totalDx += dragAmount.x
                            totalDy += dragAmount.y

                            if (dragMode == DragMode.NONE && (abs(totalDx) > 18f || abs(totalDy) > 18f)) {
                                dragMode = if (abs(totalDx) >= abs(totalDy)) {
                                    isUserScrubbing = true
                                    DragMode.SEEK
                                } else if (change.position.x < containerSize.width / 2f) {
                                    DragMode.BRIGHTNESS
                                } else {
                                    DragMode.VOLUME
                                }
                            }

                            when (dragMode) {
                                DragMode.SEEK -> {
                                    val dur = exoPlayer.duration.takeIf { it > 0L } ?: 120_000L
                                    // Full screen width swipe = ~90 seconds or 40% of video, whichever is smaller
                                    val spanMs = minOf(90_000L, maxOf(30_000L, dur / 2))
                                    val deltaMs = ((totalDx / containerSize.width.coerceAtLeast(1)) * spanMs).toLong()
                                    pendingSeekMs = (dragStartPosMs + deltaMs).coerceIn(0L, dur)
                                    currentPosMs = pendingSeekMs
                                    val sign = if (deltaMs >= 0) "+" else "-"
                                    gestureHudText = "${formatMs(pendingSeekMs)} / ${formatMs(dur)} ($sign${abs(deltaMs / 1000)}s)"
                                }
                                DragMode.BRIGHTNESS -> {
                                    val delta = -totalDy / (containerSize.height.coerceAtLeast(1) * 0.7f)
                                    val next = (startBrightness + delta).coerceIn(0.02f, 1.0f)
                                    activity?.window?.let { win ->
                                        val lp = win.attributes
                                        lp.screenBrightness = next
                                        win.attributes = lp
                                    }
                                    gestureHudText = "亮度 ${(next * 100).roundToInt()}%"
                                }
                                DragMode.VOLUME -> {
                                    val delta = -totalDy / (containerSize.height.coerceAtLeast(1) * 0.7f)
                                    val nextVol = (startVolume + delta * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                    audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                    val pct = if (maxVolume > 0) (nextVol * 100) / maxVolume else 0
                                    gestureHudText = "音量 $pct%"
                                }
                                DragMode.NONE -> Unit
                            }
                        }
                    )
                }
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // Long-press 2x speed badge
        if (isLongPressBoosting) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.FastForward, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("2.0x 倍速快进中", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Center gesture HUD (Seek / Brightness / Volume)
        gestureHudText?.let { hud ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.75f),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Text(
                    text = hud,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
        }

        // Top & bottom controls HUD
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Text(
                        text = playlist[index].title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        val idx = speeds.indexOf(baseSpeed)
                        val next = speeds[(idx + 1) % speeds.size]
                        baseSpeed = next
                        exoPlayer.playbackParameters = PlaybackParameters(next)
                    }) {
                        Text("${baseSpeed}x", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onToggleOrientation) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = "切换横竖屏", tint = Color.White)
                    }
                }

                // Bottom bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    val safeDuration = durationMs.coerceAtLeast(1L)
                    Slider(
                        value = (currentPosMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            isUserScrubbing = true
                            currentPosMs = (frac * safeDuration).toLong()
                        },
                        onValueChangeFinished = {
                            exoPlayer.seekTo(currentPosMs)
                            isUserScrubbing = false
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF60A5FA),
                            activeTrackColor = Color(0xFF60A5FA)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                if (exoPlayer.playbackState == Player.STATE_ENDED) goTo(0)
                                else if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            }) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "播放/暂停",
                                    tint = Color.White
                                )
                            }
                            Text(
                                text = "${formatMs(currentPosMs)} / ${formatMs(durationMs)}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                        if (playlist.size > 1) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = index > 0, onClick = { goTo(index - 1) }) {
                                    Text("上一集", color = if (index > 0) Color.White else Color.Gray)
                                }
                                Text("${index + 1}/${playlist.size}", color = Color.White, fontSize = 11.sp)
                                TextButton(enabled = index < playlist.lastIndex, onClick = { goTo(index + 1) }) {
                                    Text("下一集", color = if (index < playlist.lastIndex) Color.White else Color.Gray)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
