package dev.infinityf4p.tiebapure.core.media

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal sealed interface VideoPlayerState {
    data class Loading(val progress: Float? = null) : VideoPlayerState
    data class Playback(val player: ExoPlayer, val ready: Boolean = false) : VideoPlayerState
    data class Failed(val message: String, val retryable: Boolean) : VideoPlayerState
}

/**
 * Retain only the download, player and file lease across configuration changes.
 * Views, activities and their lifecycle observers remain with each composition.
 */
internal class VideoPlaybackSession(
    context: Context,
    private val sourceUrl: String?,
    private val hasWebAlternative: Boolean,
) : AutoCloseable {
    private val app = context.applicationContext
    private val downloader by lazy { SecureVideoDownloadClient(app) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val owner = OrderedVideoSessionOwner<ExoPlayer, VideoFileLease>(
        disposePlayer = ExoPlayer::release,
        disposeLease = VideoFileLease::release,
    )
    private var download: Job? = null
    private var generation = 0
    private var request: VideoPlaybackRequest? = null
    private var foreground = false
    var state by mutableStateOf<VideoPlayerState>(VideoPlayerState.Loading())
        private set

    // Auto-play belongs to a single open or retry. Going to the background
    // cancels it even if we're still downloading and no player exists yet.
    private var pendingPlay = false

    private fun playIfPending() {
        if (!foreground || !pendingPlay) return
        val player = (state as? VideoPlayerState.Playback)?.player ?: return
        pendingPlay = false
        player.play()
    }

    fun onHostStarted() {
        foreground = true
        playIfPending()
    }

    fun onHostStopped(changingConfiguration: Boolean) {
        foreground = false
        val player = (state as? VideoPlayerState.Playback)?.player
        pendingPlay = changingConfiguration && (player?.playWhenReady ?: pendingPlay)
        player?.pause()
    }

    fun start() {
        if (sourceUrl == null) {
            state = VideoPlayerState.Failed(
                if (hasWebAlternative) "此视频需在浏览器中播放" else "视频地址不可用",
                retryable = false,
            )
            return
        }
        val current = VideoPlaybackRequest(sourceUrl, generation++)
        request = current
        pendingPlay = true
        download?.cancel()
        owner.release()
        state = VideoPlayerState.Loading()
        VoicePlaybackCoordinator.shared(app).stop()
        download = scope.launch {
            try {
                val lease = downloader.download(sourceUrl) { progress ->
                    scope.launch progressUpdate@{
                        if (!acceptsVideoPlaybackUpdate(request, current)) return@progressUpdate
                        val loading = state as? VideoPlayerState.Loading ?: return@progressUpdate
                        state = VideoPlayerState.Loading(mergeVideoDownloadProgress(loading.progress, progress))
                    }
                }
                if (!acceptsVideoPlaybackUpdate(request, current)) {
                    lease.release()
                    return@launch
                }
                owner.replaceLease(lease)
                prepare(lease, current)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail(current, "视频加载失败\n请检查网络后重试")
            }
        }
    }

    private fun prepare(lease: VideoFileLease, current: VideoPlaybackRequest) {
        val player = ExoPlayer.Builder(app)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .build()
        owner.attachPlayer(player)
        state = VideoPlayerState.Playback(player)
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (!acceptsVideoPlaybackUpdate(request, current)) return
                state = VideoPlayerState.Playback(player, ready = true)
            }

            override fun onPlayerError(error: PlaybackException) {
                // Release outside Media3's callback. A retry may already be active.
                scope.launch {
                    val detail = if (hasWebAlternative) "请重试或在浏览器中打开" else "请重试"
                    fail(current, "视频播放失败\n$detail")
                }
            }
        })
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            true,
        )
        player.setHandleAudioBecomingNoisy(true)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(lease.file)))
        player.prepare()
        playIfPending()
    }

    private fun fail(current: VideoPlaybackRequest, message: String) {
        if (!acceptsVideoPlaybackUpdate(request, current)) return
        request = null
        state = VideoPlayerState.Failed(message, retryable = true)
        owner.release()
    }

    override fun close() {
        request = null
        scope.cancel()
        owner.release()
    }
}

internal data class VideoPlaybackRequest(
    val sourceUrl: String,
    val generation: Int,
)

internal fun acceptsVideoPlaybackUpdate(
    activeRequest: VideoPlaybackRequest?,
    updateRequest: VideoPlaybackRequest,
): Boolean = activeRequest == updateRequest

internal fun mergeVideoDownloadProgress(current: Float?, candidate: Float): Float? {
    if (!candidate.isFinite() || candidate <= 0f) return current
    val normalized = candidate.coerceIn(0f, 1f)
    return maxOf(current ?: 0f, normalized)
}

internal fun shouldPauseVideoForLifecycleEvent(event: Lifecycle.Event): Boolean =
    event == Lifecycle.Event.ON_STOP

internal class OrderedVideoSessionOwner<Player : Any, Lease : Any>(
    private val disposePlayer: (Player) -> Unit,
    private val disposeLease: (Lease) -> Unit,
) {
    private var player: Player? = null
    private var lease: Lease? = null

    fun replaceLease(value: Lease) {
        release()
        lease = value
    }

    fun attachPlayer(value: Player) {
        if (player === value) return
        player?.let(disposePlayer)
        player = value
    }

    fun releasePlayer(value: Player) {
        if (player !== value) return
        disposePlayer(value)
        player = null
    }

    fun release() {
        player?.let(disposePlayer)
        player = null
        lease?.let(disposeLease)
        lease = null
    }
}
