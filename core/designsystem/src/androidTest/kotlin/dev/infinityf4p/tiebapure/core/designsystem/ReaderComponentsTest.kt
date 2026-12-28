package dev.infinityf4p.tiebapure.core.designsystem

import android.graphics.Typeface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import dev.infinityf4p.tiebapure.core.model.ReaderFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReaderComponentsTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun anImportedFaceLoadsAndCanBeRemovedWhileReading() {
        val id = "a".repeat(64)
        val family = requireNotNull(ReaderFontFamily.imported(id))
        val revision = mutableLongStateOf(0)
        var current: FontFamily? = null
        try {
            rule.setContent {
                CompositionLocalProvider(LocalReaderFontRevision provides revision.longValue) {
                    val face = readerFontFamily(family)
                    SideEffect { current = face }
                    Text("阅读", fontFamily = face)
                }
            }
            rule.runOnIdle {
                assertEquals(FontFamily.Default, current)
                ReaderTypefaceRegistry.register(id, Typeface.SERIF)
                revision.longValue++
            }
            rule.runOnIdle {
                assertNotEquals(FontFamily.Default, current)
                ReaderTypefaceRegistry.unregister(id)
                revision.longValue++
            }
            rule.runOnIdle { assertEquals(FontFamily.Default, current) }
        } finally {
            ReaderTypefaceRegistry.unregister(id)
        }
    }

    @Test
    fun cardAndPageRemainDistinctAfterChangingAppearanceAndErrorsCanRetry() {
        val dark = mutableStateOf(false)
        var retries = 0
        var darkSurface = false
        rule.setContent {
            TiebaPureTheme(darkTheme = dark.value) {
                val colors = MaterialTheme.colorScheme
                SideEffect {
                    assertNotEquals(colors.background, colors.surface)
                    darkSurface = colors.surface.luminance() > colors.background.luminance() &&
                        colors.onSurface.luminance() > colors.surface.luminance()
                }
                ReaderCard {
                    ReaderStatePane(ReaderState.Error("暂时无法读取", "当前离线")) { retries++ }
                }
            }
        }
        rule.onNodeWithText("当前离线").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(false, darkSurface)
            dark.value = true
        }
        rule.onNodeWithText("重试").performClick()
        rule.runOnIdle {
            assertTrue(darkSurface)
            assertEquals(1, retries)
        }
    }

    @Test
    fun compactCountsKeepExactSpokenLabelsAndOnlyDisableThePendingLike() {
        var comments = 0
        rule.setContent {
            TiebaPureTheme {
                ReaderInteractionStats(
                    comments = 12345, likes = 35, isLiked = true, isLikeUpdating = true,
                    onCommentsClick = { comments++ }, onLikesClick = { error("请求尚未完成") },
                    commentsIcon = Icons.Outlined.ChatBubbleOutline, likesIcon = Icons.Outlined.ThumbUp,
                )
            }
        }
        rule.onNodeWithContentDescription("取消点赞，当前35个赞").assertIsNotEnabled()
        rule.onNodeWithContentDescription("评论，当前12345条评论").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, comments) }
    }
}
