package dev.infinityf4p.tiebapure.core.media

import androidx.compose.ui.geometry.Offset
import dev.infinityf4p.tiebapure.core.model.ImageContent
import dev.infinityf4p.tiebapure.core.model.ReaderMediaLoadingPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageGalleryPolicyTest {
    @Test
    fun pageAndUrlPolicyClampInputsAndKeepTrustedBoundary() {
        assertEquals(0, ImageGalleryPolicy.clampedPage(-4, 2))
        assertEquals(1, ImageGalleryPolicy.clampedPage(9, 2))
        assertEquals(0, ImageGalleryPolicy.clampedPage(9, 0))

        val image = image(
            thumbnail = "https://tb2.bdstatic.com/preview.jpg",
            original = "https://imgsrc.baidu.com/original.jpg",
        )
        assertEquals(image.thumbnailUrl, ImageGalleryPolicy.previewUrl(image))
        assertEquals(image.originalUrl, ImageGalleryPolicy.originalUrl(image))
        assertEquals(image.originalUrl, ImageGalleryPolicy.downloadableImage(image)?.originalUrl)
        assertNull(ImageGalleryPolicy.downloadableImage(image("http://example.com/a.jpg", null)))
    }

    @Test
    fun originalOnOpenIsOptInAndDoesNotRetryOrRefetchTheOnlySource() {
        val preview = "https://tb2.bdstatic.com/preview.jpg"
        val original = "https://imgsrc.baidu.com/full.jpg"
        val candidate = image(preview, original)
        val automatic = ReaderMediaLoadingPolicy.OriginalOnOpen
        for (policy in ReaderMediaLoadingPolicy.entries) {
            val expected = if (policy == automatic) original else null
            assertEquals(expected, ImageGalleryPolicy.automaticOriginalUrl(candidate, policy, OriginalImageState.Preview))
        }
        for (state in listOf(OriginalImageState.Failed(null), OriginalImageState.Loading(0f), OriginalImageState.Ready)) {
            assertNull(ImageGalleryPolicy.automaticOriginalUrl(candidate, automatic, state))
        }
        for (item in listOf(image(null, original), image(preview, null), image(preview, "https://example.org/file.png"))) {
            assertNull(ImageGalleryPolicy.automaticOriginalUrl(item, automatic, OriginalImageState.Preview))
        }
    }

    @Test
    fun sourceAndOriginalLabelsDescribeVisibleTierWithoutLeakingPath() {
        val image = image(
            thumbnail = "https://tb2.bdstatic.com/private/path/token.jpg?signature=secret",
            original = "https://imgsrc.baidu.com/private/original.jpg?signature=secret",
            width = 1080,
            height = 1920,
            size = 2_621_440,
        )

        assertEquals("预览 · 1080 × 1920 · tb2.bdstatic.com", ImageGalleryPolicy.sourceDescription(image, false))
        assertEquals("原图 · 1080 × 1920 · imgsrc.baidu.com", ImageGalleryPolicy.sourceDescription(image, true))
        assertEquals("查看原图 2.5MB", ImageGalleryPolicy.originalButtonLabel(image, true, OriginalImageState.Preview))
        assertEquals("重试原图", ImageGalleryPolicy.originalButtonLabel(image, true, OriginalImageState.Failed(null)))
        assertEquals("无原图", ImageGalleryPolicy.originalButtonLabel(image, false, OriginalImageState.Preview))
    }

    @Test
    fun zoomPolicyDisablesPagerAndUsesFittedImagePanBounds() {
        assertTrue(ImageGalleryGesturePolicy.pagerEnabled(1f))
        assertFalse(ImageGalleryGesturePolicy.pagerEnabled(1.5f))
        assertEquals(2f, ImageGalleryGesturePolicy.doubleTapScale(1f))
        assertEquals(1f, ImageGalleryGesturePolicy.doubleTapScale(2f))
        assertEquals(4f, ImageGalleryGesturePolicy.clampedScale(8f))

        val wide = ImageGalleryGesturePolicy.panBounds(
            viewportWidth = 1_000f,
            viewportHeight = 2_000f,
            imageAspectRatio = 2f,
            scale = 2f,
        )
        assertEquals(500f, wide.maximumX)
        assertEquals(0f, wide.maximumY)

        val tall = ImageGalleryGesturePolicy.panBounds(
            viewportWidth = 1_000f,
            viewportHeight = 2_000f,
            imageAspectRatio = 0.5f,
            scale = 2f,
        )
        assertEquals(500f, tall.maximumX)
        assertEquals(1_000f, tall.maximumY)
    }

    @Test
    fun zoomKeepsAnOffCenterDetailUnderTheFingersAcrossMultipleEvents() {
        val center = Offset(500f, 1_000f)
        val focus = Offset(250f, 1_500f)
        val first = ImageGalleryGesturePolicy.transformedTranslation(
            Offset.Zero, 1f, 2f, center, focus, Offset.Zero,
        )
        assertEquals(Offset(250f, -500f), first)
        val pan = Offset(16f, -30f)
        val next = ImageGalleryGesturePolicy.transformedTranslation(first, 2f, 3f, center, focus, pan)
        assertEquals(focus + pan, center + (focus - center) * 3f + next)
        assertEquals(Offset.Zero, ImageGalleryGesturePolicy.transformedTranslation(
            next, 3f, 1f, center, focus, pan,
        ))
    }

    @Test
    fun panUsesViewportUnitsAndAccessibilityZoomUsesTheViewportCenter() {
        val center = Offset(200f, 300f)
        val pan = Offset(25f, -50f)
        val translated = ImageGalleryGesturePolicy.transformedTranslation(
            Offset.Zero, 2f, 2f, center, center, pan,
        )
        assertEquals(pan, translated)
        assertEquals(pan * 2f, ImageGalleryGesturePolicy.transformedTranslation(
            translated, 2f, 4f, center, Offset.Unspecified, Offset.Zero,
        ))
    }

    private fun image(
        thumbnail: String?,
        original: String?,
        width: Int = 100,
        height: Int = 100,
        size: Long? = null,
    ) = ImageContent(
        thumbnailUrl = thumbnail,
        originalUrl = original,
        width = width,
        height = height,
        showOriginalButton = false,
        originalSizeBytes = size,
    )
}
