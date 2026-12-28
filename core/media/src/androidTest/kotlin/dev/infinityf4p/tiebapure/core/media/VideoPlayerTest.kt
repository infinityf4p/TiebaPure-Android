package dev.infinityf4p.tiebapure.core.media

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click as tapView
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.VideoContent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private object MovieFixture {
    // Both charts are synthetic H.264 movies with a moving marker and no audio.
    fun fixture(name: String): VideoContent {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = File(instrumentation.targetContext.cacheDir, "player-test")
        OfflineMediaPolicy.registerRoot(root)
        val file = File(root, "reader-$name.mp4")
        instrumentation.context.assets.open(file.name).use { stream ->
            file.outputStream().use { stream.copyTo(it) }
        }
        val tall = name == "tall"
        return VideoContent(
            videoUrl = Uri.fromFile(file).toString(),
            coverUrl = null,
            webUrl = null,
            width = if (tall) 180 else 320,
            height = if (tall) 320 else 180,
            durationSeconds = 24,
        )
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun assertPlaybackControlsCentered() {
        withPlayer { surface, _ ->
            val play = requireNotNull(surface.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause))
            fun center(view: View): Pair<Int, Int> {
                val location = IntArray(2)
                view.getLocationInWindow(location)
                return (location[0] + view.width / 2) to (location[1] + view.height / 2)
            }
            val (x, y) = center(surface)
            val (px, py) = center(play)
            assertEquals("play horizontal center", x.toFloat(), px.toFloat(), 2f)
            assertEquals("play vertical center", y.toFloat(), py.toFloat(), 2f)
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun awaitController(ui: androidx.compose.ui.test.junit4.ComposeTestRule) {
        ui.waitUntil(5_000) {
            var visible = false
            withPlayer { surface, _ ->
                val play = surface.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)
                visible = surface.isControllerFullyVisible && play != null && play.width > 0 &&
                    play.isShown && surface.findViewById<View>(androidx.media3.ui.R.id.exo_center_controls).alpha >= 0.99f
            }
            visible
        }
    }

    fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("readerCharts") != "true") return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(150L, 3_000L)
        val directory = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val screen = instrumentation.uiAutomation.takeScreenshot() ?: return
        try {
            File(directory, "$name.png").outputStream().use {
                screen.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            screen.recycle()
        }
    }

    fun awaitReady(ui: androidx.compose.ui.test.junit4.ComposeTestRule) {
        ui.waitUntil(15_000) {
            ui.onAllNodesWithTag("video-player").fetchSemanticsNodes().isNotEmpty() &&
                ui.onAllNodesWithTag("video-preparing").fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithTag("video-player").assertIsDisplayed()
        ui.onNodeWithTag("video-failure").assertDoesNotExist()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun withPlayer(check: (PlayerView, Player) -> Unit) {
        onView(isAssignableFrom(PlayerView::class.java)).inRoot(isDialog()).check { view, error ->
            if (error != null) throw error
            val surface = view as PlayerView
            check(surface, requireNotNull(surface.player))
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class VideoPlayerTest {
    @get:Rule val ui = createComposeRule()

    @Test fun canPlayBothAspectRatiosAndDismiss() {
        val wide = MovieFixture.fixture("wide")
        val tall = MovieFixture.fixture("tall")
        val selection = mutableStateOf<VideoContent?>(wide)
        ui.setContent {
            TiebaPureTheme(darkTheme = true) {
                selection.value?.let { VideoPlayer(it, onDismiss = { selection.value = null }) }
            }
        }
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            assertEquals(10_000L, player.seekBackIncrement)
            assertEquals(10_000L, player.seekForwardIncrement)
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, surface.resizeMode)
            player.pause()
            surface.showController()
        }
        MovieFixture.assertPlaybackControlsCentered()
        MovieFixture.capture("wide")
        ui.onNodeWithContentDescription("裁剪并填满屏幕").performClick()
        MovieFixture.withPlayer { surface, _ ->
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, surface.resizeMode)
        }
        MovieFixture.capture("cropped")
        ui.onNodeWithContentDescription("显示完整画面").performClick()
        MovieFixture.withPlayer { surface, _ ->
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, surface.resizeMode)
        }
        ui.runOnIdle { selection.value = tall }
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            player.pause()
            surface.showController()
        }
        MovieFixture.awaitController(ui)
        MovieFixture.capture("tall")
        ui.onNodeWithTag("video-close").assertIsDisplayed().performClick()
        ui.onNodeWithTag("video-player").assertDoesNotExist()
    }

    @Test fun tappingThePictureHidesAndRestoresEveryOverlay() {
        val clip = MovieFixture.fixture("tall")
        ui.setContent { TiebaPureTheme { VideoPlayer(clip, onDismiss = {}) } }
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            player.pause()
            surface.showController()
        }
        MovieFixture.awaitController(ui)
        val picture = ui.onNodeWithTag("video-player")
        lateinit var surfaceView: PlayerView
        MovieFixture.withPlayer { view, _ -> surfaceView = view }
        picture.performTouchInput { click(Offset(width * 0.55f, height * 0.29f)) }
        ui.waitUntil(5_000) { ui.onAllNodesWithTag("video-close").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithTag("video-resize").assertDoesNotExist()
        // The system can temporarily take focus to teach the fullscreen
        // gesture. Inspect the original window without asking Espresso to
        // switch roots. Pre-R insets alone do not reflect immersive mode.
        @Suppress("DEPRECATION")
        fun statusBarVisible(): Boolean = ui.runOnUiThread {
            if (Build.VERSION.SDK_INT < 30) {
                surfaceView.rootView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN == 0
            } else {
                val insets = requireNotNull(ViewCompat.getRootWindowInsets(surfaceView))
                insets.isVisible(WindowInsetsCompat.Type.statusBars())
            }
        }
        ui.waitUntil(5_000) { !statusBarVisible() }
        MovieFixture.capture("hidden")
        picture.performTouchInput { click(Offset(width * 0.55f, height * 0.29f)) }
        ui.waitUntil(5_000) { ui.onAllNodesWithTag("video-close").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("video-resize").assertIsDisplayed()
        ui.waitUntil(5_000) { statusBarVisible() }
        MovieFixture.awaitController(ui)
        MovieFixture.assertPlaybackControlsCentered()
    }

    @Test fun repairedLocalVideoCanRetryWithoutLeavingThePreview() {
        val clip = MovieFixture.fixture("wide")
        val file = File(requireNotNull(Uri.parse(clip.videoUrl).path))
        file.writeText("not a video")
        ui.setContent { TiebaPureTheme { VideoPlayer(clip, onDismiss = {}) } }
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("video-retry").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("video-failure").assertIsDisplayed()
        ui.onNodeWithTag("video-close").assertIsDisplayed()
        MovieFixture.fixture("wide")
        ui.onNodeWithTag("video-retry").performClick()
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { _, player -> assertTrue(player.playWhenReady) }
    }

    @Test fun nativeTimelineAndSkipButtonsSeekWithoutRestartingPausedPlayback() {
        val clip = MovieFixture.fixture("wide")
        ui.setContent { TiebaPureTheme { VideoPlayer(clip, onDismiss = {}) } }
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            player.pause()
            player.seekTo(0L)
            surface.showController()
        }
        MovieFixture.awaitController(ui)
        fun tapControl(id: Int) = onView(withId(id)).inRoot(isDialog()).perform(tapView())
        tapControl(androidx.media3.ui.R.id.exo_ffwd_with_amount)
        MovieFixture.withPlayer { _, player -> assertEquals(10_000L, player.currentPosition) }
        tapControl(androidx.media3.ui.R.id.exo_rew_with_amount)
        MovieFixture.withPlayer { _, player -> assertEquals(0L, player.currentPosition) }
        tapControl(androidx.media3.ui.R.id.exo_progress)
        MovieFixture.withPlayer { _, player ->
            assertTrue("seek near the middle", player.currentPosition in 11_000L..13_000L)
            assertFalse(player.playWhenReady)
        }
        tapControl(androidx.media3.ui.R.id.exo_play_pause)
        MovieFixture.withPlayer { _, player -> assertTrue(player.playWhenReady) }
        MovieFixture.awaitController(ui)
        tapControl(androidx.media3.ui.R.id.exo_play_pause)
        MovieFixture.withPlayer { _, player -> assertFalse("pause playback", player.playWhenReady) }
    }

    @Test fun backgroundingWhileLoadingCancelsPendingAutoplay() {
        val video = MovieFixture.fixture("wide")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val session = ui.runOnUiThread { VideoPlaybackSession(app, video.videoUrl, false) }
        try {
            ui.runOnUiThread {
                session.onHostStarted()
                session.start()
                // Deliver the lifecycle events before the queued download runs.
                assertTrue(session.state is VideoPlayerState.Loading)
                session.onHostStopped(changingConfiguration = false)
                session.onHostStarted()
                session.onHostStopped(changingConfiguration = true)
                session.onHostStarted()
            }
            ui.waitUntil(10_000) { session.state !is VideoPlayerState.Loading }
            ui.runOnUiThread {
                val playback = session.state as VideoPlayerState.Playback
                assertFalse("a late download should not restart playback", playback.player.playWhenReady)
            }
        } finally {
            ui.runOnUiThread { session.close() }
        }
    }

    @Test fun unavailableVideoStaysDismissible() {
        val visible = mutableStateOf(true)
        ui.setContent {
            TiebaPureTheme {
                if (visible.value) {
                    VideoPlayer(VideoContent(null, null, null, 0, 0, 0), onDismiss = { visible.value = false })
                }
            }
        }
        ui.onNodeWithTag("video-failure").assertIsDisplayed()
        MovieFixture.capture("failed")
        ui.onNodeWithTag("video-close").performClick()
        ui.onNodeWithTag("video-failure").assertDoesNotExist()
    }
}

class MovieTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val selection = retain { mutableStateOf<VideoContent?>(MovieFixture.fixture("wide")) }
            TiebaPureTheme {
                selection.value?.let { VideoPlayer(it, onDismiss = { selection.value = null }) }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class MovieRotationTest {
    @get:Rule val ui = createAndroidComposeRule<MovieTestActivity>()

    @Test fun recreationKeepsPlayingButGoingToBackgroundPauses() {
        MovieFixture.awaitReady(ui)
        lateinit var original: Player
        MovieFixture.withPlayer { _, player ->
            original = player
            player.play()
        }
        val scenario = ui.activityRule.scenario
        scenario.recreate()
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { _, player ->
            assertSame(original, player)
            assertTrue("recreation should preserve playback", player.playWhenReady)
        }
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.onActivity { assertFalse(original.playWhenReady) }
        scenario.moveToState(Lifecycle.State.RESUMED)
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { _, player ->
            assertSame(original, player)
            assertFalse("returning from background should stay paused", player.playWhenReady)
        }
        ui.onNodeWithTag("video-close").performClick()
    }

    @Test fun configurationChangeKeepsTheSamePausedPlayerAndSeekPosition() {
        MovieFixture.awaitReady(ui)
        lateinit var original: Player
        MovieFixture.withPlayer { surface, player ->
            original = player
            player.pause()
            player.seekTo(8_000L)
            surface.showController()
        }
        ui.onNodeWithContentDescription("裁剪并填满屏幕").performClick()
        ui.activityRule.scenario.recreate()
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            assertSame(original, player)
            assertEquals(8_000L, player.currentPosition)
            assertFalse(player.playWhenReady)
            surface.showController()
        }
        ui.onNodeWithContentDescription("显示完整画面").performClick()
        ui.activityRule.scenario.onActivity { activity ->
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        ui.waitUntil(10_000) {
            InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.orientation ==
                Configuration.ORIENTATION_LANDSCAPE
        }
        MovieFixture.awaitReady(ui)
        MovieFixture.withPlayer { surface, player ->
            assertSame(original, player)
            assertEquals(8_000L, player.currentPosition)
            assertFalse(player.playWhenReady)
            surface.showController()
        }
        MovieFixture.assertPlaybackControlsCentered()
        val left = ui.onNodeWithTag("video-close").getUnclippedBoundsInRoot()
        val right = ui.onNodeWithTag("video-resize").getUnclippedBoundsInRoot()
        val player = ui.onNodeWithTag("video-player").getUnclippedBoundsInRoot()
        assertEquals(left.top.value, right.top.value, 1f)
        assertEquals((left.left - player.left).value, (player.right - right.right).value, 1f)
        MovieFixture.capture("landscape")
        ui.onNodeWithTag("video-close").assertIsDisplayed().performClick()
        ui.onNodeWithTag("video-player").assertDoesNotExist()
    }
}
