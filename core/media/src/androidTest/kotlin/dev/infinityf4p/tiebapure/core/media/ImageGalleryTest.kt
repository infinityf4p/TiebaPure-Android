package dev.infinityf4p.tiebapure.core.media

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.pinch
import androidx.test.filters.SdkSuppress
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.designsystem.ThreadMediaPreviewAction
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ImageContent
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageGalleryTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun threadPreviewDialogOpensTheSelectedImageAndForwardsDismissal() {
        var dismissals = 0
        composeRule.setContent {
            TiebaPureTheme {
                ThreadMediaPreviewDialog(
                    action = ThreadMediaPreviewAction.Images(listOf(image(null, null), image(null, null)), 1),
                    onDismiss = { dismissals++ },
                    onDownloadImage = { error("No download requested") },
                )
            }
        }
        composeRule.onNodeWithText("2 / 2").assertIsDisplayed()
        composeRule.onNodeWithTag("image-gallery-close").performClick()
        composeRule.runOnIdle { check(dismissals == 1) }
    }

    @Test
    fun showsPageSourceAndUnavailableOriginalWithoutNetwork() {
        composeRule.setContent {
            TiebaPureTheme(darkTheme = true) {
                ImageGallery(
                    images = listOf(image(null, null)),
                    initialPage = 9,
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("image-gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("image-gallery-source").assertIsDisplayed()
        composeRule.onNodeWithText("预览 · 320 × 640").assertIsDisplayed()
        composeRule.onNodeWithText("无原图").assertIsDisplayed()
        composeRule.onNodeWithTag("image-gallery-retry").assertIsDisplayed()
    }

    @Test
    fun saveReportsRealProgressThenSuccess() {
        val finish = CompletableDeferred<Unit>()
        composeRule.setContent {
            TiebaPureTheme(darkTheme = true) {
                ImageGallery(
                    images = listOf(image("https://tb2.bdstatic.com/preview.jpg", null)),
                    initialPage = 0,
                    onDismiss = {},
                    saveAction = { _, progress ->
                        progress(0.42f)
                        finish.await()
                        progress(1f)
                    },
                )
            }
        }

        composeRule.onNodeWithTag("image-gallery-save").assertIsEnabled().performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("42", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.runOnIdle { finish.complete(Unit) }
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithTag("image-gallery-save-success").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("图片已保存到相册").assertIsDisplayed()
    }

    @Test
    fun savedThreadCanOpenAndExportAnOfflineImageWithoutExposingItsPath() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "gallery-${UUID.randomUUID()}")
        OfflineMediaPolicy.registerRoot(root)
        try {
            val local = File(root, "offline.png")
            val bitmap = Bitmap.createBitmap(16, 32, Bitmap.Config.ARGB_8888)
            local.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val uri = Uri.fromFile(local).toString()
            val photo = image(uri, uri)
            val client = SecureImageDownloadClient(context)
            check(ImageGalleryPolicy.originalUrl(image("file:///outside/a.jpg", "file:///outside/b.jpg")) == null)
            check(!ImageGalleryPolicy.sourceDescription(photo, false).contains(root.name))
            composeRule.setContent {
                TiebaPureTheme(darkTheme = true) {
                    ImageGallery(
                        images = listOf(photo),
                        initialPage = 0,
                        onDismiss = {},
                        saveAction = { selected, _ ->
                            check(selected.originalUrl == uri)
                            client.download(uri).use { check(it.file.readBytes().contentEquals(local.readBytes())) }
                        },
                    )
                }
            }
            composeRule.onNodeWithTag("image-gallery-save").assertIsEnabled().performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("image-gallery-save-success").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("image-gallery-progress").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("image-gallery-bitmap").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("image-gallery-retry").assertDoesNotExist()
            composeRule.onNodeWithTag("image-gallery-image").assertIsDisplayed()
            check(local.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 28) // PixelCopy support for Compose dialog windows.
    fun offCenterPinchKeepsTheSameImageDetailBetweenFingers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "zoom-${UUID.randomUUID()}")
        OfflineMediaPolicy.registerRoot(root)
        try {
            val local = File(root, "striped.png")
            val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.BLUE)
            android.graphics.Canvas(bitmap).drawRect(52f, 0f, 68f, 200f, android.graphics.Paint().apply {
                color = android.graphics.Color.RED
            })
            local.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val uri = Uri.fromFile(local).toString()
            val photo = image(uri, uri).copy(width = 200, height = 200)
            composeRule.setContent {
                TiebaPureTheme(darkTheme = true) {
                    ImageGallery(images = listOf(photo), initialPage = 0, onDismiss = {})
                }
            }
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("image-gallery-progress").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("image-gallery-bitmap").fetchSemanticsNodes().isNotEmpty()
            }
            val pager = composeRule.onNodeWithTag("image-gallery-pager")
            val image = composeRule.onNodeWithTag("image-gallery-image")
            fun assertStripeAtFocus() {
                val pixels = pager.captureToImage().toPixelMap()
                val x = pixels.width / 2 - minOf(pixels.width, pixels.height) / 5
                val color = pixels[x, pixels.height / 2]
                check(color.red > 0.8f && color.blue < 0.2f) { "Red stripe moved away from pinch center: $color" }
            }
            assertStripeAtFocus()
            image.performTouchInput {
                val span = minOf(width, height).toFloat()
                val focus = center - Offset(span / 5, 0f)
                val radius = Offset(0f, span / 12)
                pinch(focus - radius, focus + radius, focus - radius * 3f, focus + radius * 3f)
            }
            fun zoomState() = image.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            check(zoomState() != "缩放 100%")
            assertStripeAtFocus()
            image.performTouchInput { doubleClick(center) }
            check(zoomState() == "缩放 100%")
            assertStripeAtFocus()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun saveFailureCanRetryAndOnlyThenReportsSuccess() {
        var attempts = 0
        composeRule.setContent {
            TiebaPureTheme(darkTheme = true) {
                ImageGallery(
                    images = listOf(image("https://tb2.bdstatic.com/preview.jpg", null)),
                    initialPage = 0,
                    onDismiss = {},
                    saveAction = { _, _ ->
                        attempts += 1
                        if (attempts == 1) throw IOException("fixture failure")
                    },
                )
            }
        }

        composeRule.onNodeWithTag("image-gallery-save").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithTag("image-gallery-save-failure").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("图片保存失败，请检查网络或存储权限后重试").assertIsDisplayed()
        composeRule.onNodeWithTag("image-gallery-save").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithTag("image-gallery-save-success").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun singleTapAndCloseButtonDismissWhilePagerStillPagesAtBaseScale() {
        var dismissCount = 0
        composeRule.setContent {
            TiebaPureTheme(darkTheme = true) {
                ImageGallery(
                    images = listOf(image(null, null), image(null, null)),
                    initialPage = 0,
                    onDismiss = { dismissCount += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("image-gallery-page-indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("image-gallery-pager").performTouchInput { swipeLeft() }
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("2 / 2").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("image-gallery-image").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.OnClick,
        )
        composeRule.waitUntil(3_000) { dismissCount == 1 }
    }

    @Test
    fun repeatedDismissRequestsFinishOnceWithTheAnimation() {
        var count = 0
        composeRule.setContent {
            TiebaPureTheme {
                ImageGallery(listOf(image(null, null)), initialPage = 0, onDismiss = { count++ })
            }
        }
        val close = composeRule.onNodeWithTag("image-gallery-close")
        close.assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        try {
            close.performClick()
            close.performClick()
            composeRule.runOnUiThread { check(count == 0) }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle { check(count == 1) }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun visibleCloseButtonDismissesOnce() {
        var dismissCount = 0
        composeRule.setContent {
            TiebaPureTheme(darkTheme = true) {
                ImageGallery(
                    images = listOf(image(null, null)),
                    initialPage = 0,
                    onDismiss = { dismissCount += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("image-gallery-close").performTouchInput { click(center) }
        composeRule.waitUntil(3_000) { dismissCount == 1 }
    }

    private fun image(thumbnail: String?, original: String?) = ImageContent(
        thumbnailUrl = thumbnail,
        originalUrl = original,
        width = 320,
        height = 640,
        showOriginalButton = false,
    )
}
