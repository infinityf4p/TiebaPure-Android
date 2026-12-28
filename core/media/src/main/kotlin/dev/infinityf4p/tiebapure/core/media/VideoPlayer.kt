package dev.infinityf4p.tiebapure.core.media

import android.content.Context
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.RetainedEffect
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.infinityf4p.tiebapure.core.model.VideoContent
import java.io.File
import okhttp3.OkHttpClient

class VideoFileLease internal constructor(
    val file: File,
    private val releaseAction: () -> Unit,
) : AutoCloseable {
    internal constructor(file: File, lease: TemporaryMediaFileLease) : this(file, lease::release)
    internal constructor(file: File) : this(file, {})

    fun release() = releaseAction()

    override fun close() = release()
}

class SecureVideoDownloadClient internal constructor(
    context: Context,
    client: OkHttpClient,
    maximumBytes: Long,
) {
    constructor(context: Context) : this(context, OkHttpClient(), MAXIMUM_VIDEO_BYTES)

    private val downloader = SecureMediaDownloader(
        directory = File(context.cacheDir, "video-playback"),
        suppliedClient = client,
        maximumBytes = maximumBytes,
        kind = RemoteMediaKind.Video,
    )

    suspend fun download(url: String, onProgress: (Float) -> Unit = {}): VideoFileLease {
        OfflineMediaPolicy.playbackFile(url, OfflineMediaKind.Video)?.let { local ->
            onProgress(1f)
            return VideoFileLease(local)
        }
        val downloaded = downloader.download(url, onProgress)
        return VideoFileLease(downloaded.lease.file, downloaded.lease)
    }

    internal companion object {
        const val MAXIMUM_VIDEO_BYTES = 200L * 1_024 * 1_024
    }
}

@Composable
fun VideoPlayer(
    video: VideoContent,
    onDismiss: () -> Unit,
) {
    val videoUrl = video.videoUrl?.takeIf {
        MediaUrlPolicy.isAllowedDownloadableVideo(it) || OfflineMediaPolicy.isCandidate(it)
    }
    val coverUrl = video.coverUrl?.takeIf { MediaUrlPolicy.isAllowed(it) || OfflineMediaPolicy.isCandidate(it) }
    val webUrl = video.webUrl?.takeIf(MediaUrlPolicy::isAllowed)
    val app = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val uriHandler = LocalUriHandler.current
    val session = retain(videoUrl, webUrl != null) {
        VideoPlaybackSession(app, videoUrl, webUrl != null)
    }
    val activity = LocalActivity.current
    DisposableEffect(lifecycleOwner, session, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when {
                event == Lifecycle.Event.ON_START -> session.onHostStarted()
                shouldPauseVideoForLifecycleEvent(event) ->
                    session.onHostStopped(changingConfiguration = activity?.isChangingConfigurations == true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    RetainedEffect(session) {
        session.start()
        onRetire { session.close() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        MediaDialogWindowEffect()
        BackHandler(onBack = onDismiss)
        when (val current = session.state) {
            is VideoPlayerState.Loading -> VideoLoading(
                coverUrl = coverUrl,
                progress = current.progress,
                onDismiss = onDismiss,
            )
            is VideoPlayerState.Failed -> VideoFailure(
                coverUrl = coverUrl,
                message = current.message,
                retryable = current.retryable,
                webUrl = webUrl,
                onRetry = session::start,
                onOpenWeb = { url ->
                    runCatching { uriHandler.openUri(url) }.onSuccess { onDismiss() }
                },
                onDismiss = onDismiss,
            )
            is VideoPlayerState.Playback -> key(current.player) {
                LocalVideoPlayer(
                    player = current.player,
                    isReady = current.ready,
                    coverUrl = coverUrl,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun VideoFailure(
    coverUrl: String?,
    message: String,
    retryable: Boolean,
    webUrl: String?,
    onRetry: () -> Unit,
    onOpenWeb: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    VideoPosterSurface(
        coverUrl = coverUrl,
        onDismiss = onDismiss,
        testTag = "video-failure",
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .widthIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.76f))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = message,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            if (retryable) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 112.dp)
                        .testTag("video-retry"),
                ) {
                    Text("重试")
                }
            }
            if (webUrl != null) {
                val modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 112.dp)
                    .testTag("video-open-web")
                if (retryable) {
                    OutlinedButton(
                        onClick = { onOpenWeb(webUrl) },
                        modifier = modifier,
                    ) {
                        Text("在浏览器中打开", textAlign = TextAlign.Center)
                    }
                } else {
                    Button(
                        onClick = { onOpenWeb(webUrl) },
                        modifier = modifier,
                    ) {
                        Text("在浏览器中打开", textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoLoading(
    coverUrl: String?,
    progress: Float?,
    onDismiss: () -> Unit,
) {
    VideoPosterSurface(
        coverUrl = coverUrl,
        onDismiss = onDismiss,
        testTag = "video-loading",
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (progress == null) {
                CircularProgressIndicator(color = Color.White)
            } else {
                CircularProgressIndicator(progress = { progress }, color = Color.White)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = progress?.let {
                    "正在下载视频 ${(it * 100).toInt().coerceIn(0, 100)}%"
                } ?: "正在下载视频",
                color = Color.White,
            )
        }
    }
}

@Composable
private fun VideoPosterSurface(
    coverUrl: String?,
    onDismiss: () -> Unit,
    testTag: String,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag(testTag),
    ) {
        VideoPoster(coverUrl = coverUrl, scrimAlpha = 0.52f)
        content()
        VideoToolbar(onDismiss)
    }
}

@Composable
private fun BoxScope.VideoToolbar(
    onDismiss: () -> Unit,
    visible: Boolean = true,
    crop: Boolean = false,
    onToggleCrop: (() -> Unit)? = null,
) {
    val side = with(LocalDensity.current) { videoSideInset().toDp() }
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(120)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(videoInsets().only(WindowInsetsSides.Top))
                .padding(horizontal = side + 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val button = Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.56f))
            IconButton(onClick = onDismiss, modifier = button.testTag("video-close"), enabled = visible) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭视频", tint = Color.White)
            }
            if (onToggleCrop != null) {
                IconButton(onClick = onToggleCrop, modifier = button.testTag("video-resize"), enabled = visible) {
                    Icon(
                        imageVector = if (crop) Icons.Outlined.FitScreen else Icons.Outlined.AspectRatio,
                        contentDescription = if (crop) "显示完整画面" else "裁剪并填满屏幕",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

// Stable insets avoid a jump when controls reappear during the bars' animation.
@Composable
@kotlin.OptIn(ExperimentalLayoutApi::class)
private fun videoInsets() = WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)

@Composable
private fun videoSideInset(): Int {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = videoInsets()
    return maxOf(safe.getLeft(density, direction), safe.getRight(density, direction))
}

@Composable
private fun VideoPoster(
    coverUrl: String?,
    scrimAlpha: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (coverUrl != null) {
            RemoteImage(
                url = coverUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
        if (scrimAlpha > 0f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrimAlpha)))
        }
    }
}

@Composable
@OptIn(markerClass = [UnstableApi::class])
private fun LocalVideoPlayer(
    player: ExoPlayer,
    coverUrl: String?,
    isReady: Boolean,
    onDismiss: () -> Unit,
) {
    val posterAlpha = animateFloatAsState(
        targetValue = if (isReady) 0f else 1f,
        animationSpec = tween(durationMillis = 160),
        label = "video-poster",
    )
    var crop by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by remember(player) { mutableStateOf(true) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val side = videoSideInset()
    val bottom = videoInsets().getBottom(LocalDensity.current)
    if (isReady && !controlsVisible) HideVideoSystemBars()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    controllerAutoShow = true
                    controllerHideOnTouch = true
                    controllerShowTimeoutMs = 3_000
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { visibility ->
                            controlsVisible = visibility == View.VISIBLE
                        },
                    )
                }
            },
            update = { view ->
                // Attach once per player. Re-showing the controls on every
                // recomposition overrides taps and resets the hide timer.
                if (view.player !== player) view.player = player
                view.keepScreenOn = playing
                view.resizeMode = if (crop) {
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                } else {
                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                // The surface stays edge-to-edge. Only the timeline and
                // buttons avoid display cutouts and system navigation.
                view.findViewById<View>(androidx.media3.ui.R.id.exo_controller)
                    ?.setPadding(side, 0, side, bottom)
                // Bottom padding protects the seek bar but also offsets the
                // center controls. Anchor them to the picture's true center.
                view.findViewById<View>(androidx.media3.ui.R.id.exo_center_controls)
                    ?.translationY = bottom / 2f
            },
            onRelease = { view ->
                view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                view.player = null
                view.keepScreenOn = false
            },
            modifier = Modifier.fillMaxSize().testTag("video-player"),
        )
        if (posterAlpha.value > 0f) {
            VideoPoster(
                coverUrl = coverUrl,
                scrimAlpha = 0.44f,
                modifier = Modifier.graphicsLayer { alpha = posterAlpha.value },
            )
        }
        if (!isReady) {
            Column(
                modifier = Modifier.align(Alignment.Center).testTag("video-preparing"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(12.dp))
                Text("正在准备播放", color = Color.White)
            }
        }
        VideoToolbar(
            onDismiss = onDismiss,
            visible = !isReady || controlsVisible,
            crop = crop,
            onToggleCrop = if (isReady) ({ crop = !crop }) else null,
        )
    }
}
